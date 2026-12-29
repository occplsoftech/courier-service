package com.courier.modules.finance.application;

import com.courier.modules.finance.application.UserPerformance.Attribution;
import com.courier.modules.finance.application.UserPerformance.DetailRow;
import com.courier.modules.finance.application.UserPerformance.Metric;
import com.courier.modules.finance.application.UserPerformance.Reconciliation;
import com.courier.modules.finance.application.UserPerformance.Report;
import com.courier.modules.finance.application.UserPerformance.Row;
import com.courier.modules.finance.application.WalletAttribution.Bucket;
import com.courier.modules.finance.application.WalletAttribution.Share;
import com.courier.modules.finance.domain.BranchUserActivityPort;
import com.courier.modules.finance.domain.BranchUserActivityPort.Booking;
import com.courier.modules.finance.domain.BranchUserActivityPort.Delivery;
import com.courier.modules.finance.domain.BranchUserActivityPort.PaymentKind;
import com.courier.modules.finance.domain.BranchUserActivityPort.ShipmentOwners;
import com.courier.modules.finance.domain.CashHandover;
import com.courier.modules.finance.domain.CashHandoverRepository;
import com.courier.modules.finance.domain.ReferenceType;
import com.courier.modules.finance.domain.WalletTransaction;
import com.courier.modules.finance.domain.WalletTransactionCriteria;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.courier.modules.finance.application.CashHandoverServiceImpl.IST;

/**
 * See {@link UserPerformanceService}. Reads, never writes. Shipment facts come through {@link BranchUserActivityPort};
 * wallet entries through {@link WalletService#searchTransactions} (which applies its own branch scoping as well);
 * handovers from {@link CashHandoverRepository}.
 *
 * <p><b>Outstanding cash</b> counts from {@code trackingFrom} (V191): cash taken at the counter (Paid bookings paid in
 * cash, not cancelled) plus To-Pay / COD collected on delivery, plus cash a colleague handed to them (V234, approved),
 * plus money a company admin sent them by Google Pay / PhonePe / UPI (V247),
 * minus approved handovers and approved expenses (V206:
 * cash spent for the branch) (pending ones are shown as
 * awaiting approval and still count as outstanding). Opening = up to the
 * day before the window, closing = up to its last day. UPI and Razorpay counter payments go to the bank and are never
 * outstanding.
 */
@Service
public class UserPerformanceServiceImpl implements UserPerformanceService {

    /** Map key for work done without a signed-in user. */
    private static final UUID SYSTEM = new UUID(0L, 0L);
    private static final String SYSTEM_NAME = "System / customer portal";

    private final BranchUserActivityPort activity;
    private final WalletService walletService;
    private final CashHandoverRepository handovers;
    private final FinanceBranchScope scope;
    private final EntityManager entityManager;
    private final Clock clock;

    @Autowired
    public UserPerformanceServiceImpl(BranchUserActivityPort activity, WalletService walletService,
                                      CashHandoverRepository handovers, FinanceBranchScope scope,
                                      EntityManager entityManager) {
        this(activity, walletService, handovers, scope, entityManager, Clock.systemUTC());
    }

    UserPerformanceServiceImpl(BranchUserActivityPort activity, WalletService walletService,
                               CashHandoverRepository handovers, FinanceBranchScope scope,
                               EntityManager entityManager, Clock clock) {
        this.activity = activity;
        this.walletService = walletService;
        this.handovers = handovers;
        this.scope = scope;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ report

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public Report report(UUID branchId, LocalDate from, LocalDate to, Attribution attribution) {
        flushOnlyAtCommit();
        Window w = window(branchId, from, to, attribution);
        Facts facts = load(w);

        Map<UUID, Acc> acc = new LinkedHashMap<>();
        for (Booking b : facts.bookings) {
            if (!w.inPeriod(b.bookingDate())) continue;
            Acc a = acc.computeIfAbsent(key(b.bookedBy()), k -> new Acc());
            a.booked++;
            if (b.cancelled()) {
                a.cancelled++;
                continue;
            }
            a.bookingValue = a.bookingValue.add(b.netAmount());
            a.bookedWeight = a.bookedWeight.add(b.chargeableWeight());
            switch (b.kind()) {
                case PAID -> a.paidCount++;
                case TO_PAY -> a.toPayCount++;
                case COD -> a.codCount++;
                case CREDIT -> a.creditCount++;
            }
            if (b.kind() == PaymentKind.PAID) {
                if (!b.counterPaid()) {
                    a.counterPending = a.counterPending.add(b.netAmount());
                } else if (isCash(b)) {
                    a.counterCash = a.counterCash.add(b.counterAmount());
                } else {
                    a.counterOnline = a.counterOnline.add(b.counterAmount());
                }
            }
        }
        for (Delivery d : facts.deliveries) {
            boolean deliveredInPeriod = d.deliveredAt() != null && w.inPeriod(day(d.deliveredAt()));
            boolean pendingInPeriod = d.deliveredAt() == null && d.assignedAt() != null && w.inPeriod(day(d.assignedAt()));
            if (!deliveredInPeriod && !pendingInPeriod) continue;
            Acc a = acc.computeIfAbsent(d.deliveryUserId(), k -> new Acc());
            a.failedAttempts += d.failedAttempts();
            if (deliveredInPeriod) {
                a.delivered++;
                if (!d.paidOnline()) {
                    a.deliveryCash = a.deliveryCash.add(d.amountToCollect());
                }
            } else {
                a.deliveryPending++;
            }
        }
        BigDecimal walletDebits = BigDecimal.ZERO;
        BigDecimal walletCredits = BigDecimal.ZERO;
        BigDecimal unattributed = BigDecimal.ZERO;
        for (Attributed e : facts.entries) {
            WalletTransaction t = e.entry();
            Share s = e.share();
            if (t.getTransactionType().isCredit()) {
                walletCredits = walletCredits.add(t.getAmount());
            } else {
                walletDebits = walletDebits.add(t.getAmount());
            }
            if (s.bucket() == Bucket.NONE) continue;
            if (s.userId() == null) {
                if (s.bucket() == Bucket.DEBIT) unattributed = unattributed.add(s.amount());
                continue;
            }
            Acc a = acc.computeIfAbsent(s.userId(), k -> new Acc());
            switch (s.bucket()) {
                case DEBIT -> a.walletDebit = a.walletDebit.add(s.amount());
                case REFUND -> a.walletRefund = a.walletRefund.add(s.amount());
                case COMMISSION -> a.commission = a.commission.add(s.amount());
                default -> { }
            }
        }
        for (CashHandover h : facts.approvedHandovers) {
            if (w.inPeriod(h.getHandoverDate())) {
                // V247: money an admin sent counts for the user who got it, never as the admin's handover.
                if (h.isCashGiven()) {
                    Acc r = acc.computeIfAbsent(h.getToUserId(), k -> new Acc());
                    r.cashGiven = r.cashGiven.add(h.getAmount());
                    continue;
                }
                // V279: a debit from petty cash counts for the user debited.
                if (h.isCashTaken()) {
                    Acc r = acc.computeIfAbsent(h.getToUserId(), k -> new Acc());
                    r.cashTaken = r.cashTaken.add(h.getAmount());
                    continue;
                }
                Acc a = acc.computeIfAbsent(h.getUserId(), k -> new Acc());
                if (h.isExpense()) a.expenses = a.expenses.add(h.getAmount());
                else a.handedOver = a.handedOver.add(h.getAmount());
            }
        }
        for (CashHandover h : facts.allHandovers) {
            if (h.isPending()) {
                Acc a = acc.computeIfAbsent(h.getUserId(), k -> new Acc());
                a.awaitingApproval = a.awaitingApproval.add(h.getAmount());
            }
        }
        applyOutstanding(w, facts, acc);

        AuthenticatedUser caller = w.caller;
        boolean team = scope.seesTeam(caller);
        if (!team) {
            Acc own = acc.getOrDefault(caller.userId(), new Acc());
            acc.clear();
            acc.put(caller.userId(), own);
        }

        Map<UUID, String> names = scope.displayNames(acc.keySet().stream().filter(k -> !SYSTEM.equals(k)).toList(), w.companyId);
        List<Row> rows = acc.entrySet().stream()
                .filter(e -> !team || e.getValue().hasAnything())
                .map(e -> toRow(e.getKey(), e.getValue(), names, w.companyId))
                .sorted(Comparator.comparing(Row::system)
                        .thenComparing(Row::cashCollected, Comparator.reverseOrder())
                        .thenComparing(Row::booked, Comparator.reverseOrder())
                        .thenComparing(Row::delivered, Comparator.reverseOrder())
                        .thenComparing(Row::userName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        Acc sum = new Acc();
        acc.values().forEach(sum::add);
        Row total = toRow(null, sum, names, w.companyId);

        BigDecimal attributedDebits = sum.walletDebit;
        Reconciliation reconciliation = team
                ? new Reconciliation(money(walletDebits), money(walletCredits), money(attributedDebits), money(unattributed))
                : null;
        return new Report(w.branchId, w.from, w.to, w.attribution, w.trackingFrom, team,
                scope.canApproveHandover(caller), rows, total, reconciliation, scope.canApproveExpense(caller));
    }

    // ------------------------------------------------------------------------------------------------ details

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<DetailRow> details(UUID branchId, LocalDate from, LocalDate to, UUID userId, Metric metric,
                                   Attribution attribution) {
        flushOnlyAtCommit();
        Window w = window(branchId, from, to, attribution);
        UUID who = scope.seesTeam(w.caller) ? userId : w.caller.userId();
        UUID key = key(who);
        SecurityUtils.denyDeliveryPerson();
        Metric m = metric == null ? Metric.BOOKINGS : metric;
        List<DetailRow> out = new ArrayList<>();
        switch (m) {
            case BOOKINGS -> bookings(w).stream()
                    .filter(b -> w.inPeriod(b.bookingDate()) && key(b.bookedBy()).equals(key))
                    .forEach(b -> out.add(new DetailRow(b.bookingDate(), b.bookedAt(), b.shipmentNumber(),
                            b.kind().name(), b.paymentMode(), b.status(), money(b.netAmount()))));
            case COUNTER -> bookings(w).stream()
                    .filter(b -> w.inPeriod(b.bookingDate()) && key(b.bookedBy()).equals(key)
                            && b.kind() == PaymentKind.PAID)
                    .forEach(b -> out.add(new DetailRow(b.bookingDate(), b.bookedAt(), b.shipmentNumber(),
                            b.counterMethod(), b.paymentMode(),
                            b.cancelled() ? "CANCELLED" : b.counterPaid() ? "PAID" : "PENDING",
                            money(b.counterPaid() ? b.counterAmount() : b.netAmount()))));
            case DELIVERIES -> deliveries(w).stream()
                    .filter(d -> d.deliveryUserId().equals(key))
                    .filter(d -> d.deliveredAt() != null ? w.inPeriod(day(d.deliveredAt()))
                            : d.assignedAt() != null && w.inPeriod(day(d.assignedAt())))
                    .forEach(d -> {
                        Instant at = d.deliveredAt() != null ? d.deliveredAt() : d.assignedAt();
                        String detail = (d.drsNumber() == null ? "" : "DRS " + d.drsNumber() + " · ")
                                + d.paymentMode() + (d.failedAttempts() > 0 ? " · " + d.failedAttempts() + " failed attempt(s)" : "");
                        out.add(new DetailRow(day(at), at, d.shipmentNumber(), d.kind().name(), detail,
                                d.deliveredAt() == null ? "PENDING" : d.paidOnline() ? "PAID_ONLINE" : "DELIVERED",
                                money(d.amountToCollect())));
                    });
            case WALLET -> walletEntries(w).forEach(e -> {
                WalletTransaction t = e.entry();
                Share s = e.share();
                boolean mine = who == null
                        ? s.userId() == null && s.bucket() == Bucket.DEBIT
                        : who.equals(s.userId()) && s.bucket() != Bucket.NONE;
                if (mine) {
                    String detail = t.getSubTransactionType().getLabel()
                            + (t.getReferenceType() == ReferenceType.SHIPMENT && t.getReferenceId() != null
                                ? " · " + t.getReferenceId() : "")
                            + (t.getRemarks() == null ? "" : " · " + t.getRemarks());
                    out.add(new DetailRow(day(t.getCreatedAt()), t.getCreatedAt(), t.getTransactionNo(),
                            t.getTransactionType().name(), detail, s.bucket().name(), money(t.getAmount())));
                }
            });
            case HANDOVERS -> handovers.findForBranchBetween(w.companyId, w.branchId, w.from, w.to).stream()
                    .filter(h -> w.inPeriod(h.getHandoverDate())
                            && (h.getUserId().equals(key) || (h.isAdminEntry() && h.getToUserId().equals(key))))
                    .forEach(h -> out.add(new DetailRow(h.getHandoverDate(), h.getSubmittedAt(), h.getId().toString(),
                            h.isExpense() ? "EXPENSE" : h.isCashGiven() ? "CASH_GIVEN" : h.isCashTaken() ? "CASH_TAKEN" : h.getMode().name(), detailOf(h, w.companyId), h.getStatus().name(),
                            money(h.getAmount()))));
        }
        out.sort(Comparator.comparing(DetailRow::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    // ------------------------------------------------------------------------------------------------ internals

    /**
     * Hibernate otherwise compares every shipment loaded so far with its stored copy before each further query, which took
     * most of the report's time. Not a read-only transaction: the wallet of a branch that has none yet is created on the way,
     * and is saved at commit.
     */
    private void flushOnlyAtCommit() {
        entityManager.setFlushMode(FlushModeType.COMMIT);
    }

    private Window window(UUID branchId, LocalDate from, LocalDate to, Attribution attribution) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        UUID branch = scope.resolveBranch(branchId, companyId, caller);
        LocalDate[] range = CashHandoverServiceImpl.range(from, to, clock);
        LocalDate trackingFrom = handovers.findTrackingFrom(TimeOrderedUuid.toBytes(companyId)).stream()
                .filter(Objects::nonNull).findFirst().map(UserPerformanceServiceImpl::toLocalDate).orElse(null);
        return new Window(companyId, caller, branch, range[0], range[1],
                attribution == null ? Attribution.WORK : attribution, trackingFrom);
    }

    /** Shipment facts of the window's own days. Cash from before them comes as totals per user: see {@link #applyOutstanding}. */
    private Facts load(Window w) {
        // Handovers since tracking began: they are few, and older pending ones still count as awaiting approval.
        LocalDate start = w.countsBefore() ? w.trackingFrom : w.from;
        List<CashHandover> all = handovers.findForBranchBetween(w.companyId, w.branchId, start, w.to);
        List<CashHandover> approved = all.stream().filter(CashHandover::isApproved).toList();
        return new Facts(bookings(w), deliveries(w), all, approved, walletEntries(w));
    }

    private List<Booking> bookings(Window w) {
        return activity.bookings(w.companyId, w.branchId, w.from, w.to);
    }

    private List<Delivery> deliveries(Window w) {
        return activity.deliveries(w.companyId, w.branchId, startOf(w.from), startOf(w.to.plusDays(1)));
    }

    private List<Attributed> walletEntries(Window w) {
        WalletTransactionCriteria criteria = new WalletTransactionCriteria(null, null, null, null, null, null, null,
                null, startOf(w.from), startOf(w.to.plusDays(1)), null, null, null);
        List<WalletTransaction> entries = walletService.searchTransactions(w.branchId, criteria, Pageable.unpaged())
                .getContent();
        Set<String> numbers = entries.stream()
                .filter(t -> t.getReferenceType() == ReferenceType.SHIPMENT && t.getReferenceId() != null)
                .map(WalletTransaction::getReferenceId).collect(Collectors.toSet());
        Map<String, ShipmentOwners> owners = activity.ownersOf(w.companyId, numbers);
        return entries.stream()
                .map(t -> new Attributed(t, WalletAttribution.of(t, w.branchId, owners, w.attribution)))
                .toList();
    }

    /** Opening and closing outstanding per user; see the class comment. */
    private void applyOutstanding(Window w, Facts facts, Map<UUID, Acc> acc) {
        LocalDate tf = w.trackingFrom;
        if (tf == null || tf.isAfter(w.to)) {
            return;
        }
        Map<UUID, BigDecimal> opening = new HashMap<>();
        Map<UUID, BigDecimal> closing = new HashMap<>();
        java.util.function.BiConsumer<UUID, Map.Entry<LocalDate, BigDecimal>> add = (user, dayAmount) -> {
            LocalDate d = dayAmount.getKey();
            if (d.isBefore(tf) || d.isAfter(w.to)) return;
            closing.merge(user, dayAmount.getValue(), BigDecimal::add);
            if (d.isBefore(w.from)) opening.merge(user, dayAmount.getValue(), BigDecimal::add);
        };
        if (w.countsBefore()) {
            java.util.function.BiConsumer<UUID, BigDecimal> before = (user, amount) -> {
                opening.merge(user, amount, BigDecimal::add);
                closing.merge(user, amount, BigDecimal::add);
            };
            activity.counterCash(w.companyId, w.branchId, tf, w.from.minusDays(1)).forEach(before);
            activity.deliveryCash(w.companyId, w.branchId, startOf(tf), startOf(w.from)).forEach(before);
        }
        for (Booking b : facts.bookings) {
            if (b.kind() == PaymentKind.PAID && !b.cancelled() && b.counterPaid() && isCash(b) && b.bookedBy() != null) {
                add.accept(b.bookedBy(), Map.entry(b.bookingDate(), b.counterAmount()));
            }
        }
        for (Delivery d : facts.deliveries) {
            // A run assigned in the window but delivered before it is already in the totals above.
            if (d.deliveredAt() != null && w.inPeriod(day(d.deliveredAt())) && !d.paidOnline()
                    && d.amountToCollect().signum() > 0) {
                add.accept(d.deliveryUserId(), Map.entry(day(d.deliveredAt()), d.amountToCollect()));
            }
        }
        // A QR/UPI cash booking paid into an admin's account (V235): the booking user owes it from the day it was booked
        // (whatever the entry's status) until that admin approves it (below).
        for (CashHandover h : facts.allHandovers) {
            if (h.getKind() == com.courier.modules.finance.domain.CashHandoverKind.UPI_BOOKING) {
                add.accept(h.getUserId(), Map.entry(h.getHandoverDate(), h.getAmount()));
            }
        }
        for (CashHandover h : facts.approvedHandovers) {
            // V247: money an admin sent adds to the user who got it (below); the admin never held it as cash.
            // V279: a debit from petty cash comes off the user debited; the admin never held it either.
            if (h.isCashTaken()) {
                add.accept(h.getToUserId(), Map.entry(h.getHandoverDate(), h.getAmount().negate()));
                continue;
            }
            if (!h.isCashGiven()) {
                add.accept(h.getUserId(), Map.entry(h.getHandoverDate(), h.getAmount().negate()));
            }
            // For a shipment whose payment was pending (V236): the cash was collected for that shipment and is counted
            // nowhere else, so collecting and handing it over nets to zero for the giver.
            if (h.getShipmentNumber() != null && h.getKind() == com.courier.modules.finance.domain.CashHandoverKind.HANDOVER) {
                add.accept(h.getUserId(), Map.entry(h.getHandoverDate(), h.getAmount()));
            }
            // Handed to a colleague (V234): the cash is now theirs to hand over. Not for a QR/UPI booking: the money is
            // already in the admin's account.
            if (h.getToUserId() != null && h.getKind() != com.courier.modules.finance.domain.CashHandoverKind.UPI_BOOKING) {
                add.accept(h.getToUserId(), Map.entry(h.getHandoverDate(), h.getAmount()));
            }
        }
        Set<UUID> users = new java.util.HashSet<>(closing.keySet());
        users.addAll(opening.keySet());
        for (UUID user : users) {
            Acc a = acc.computeIfAbsent(user, k -> new Acc());
            a.openingOutstanding = opening.getOrDefault(user, BigDecimal.ZERO);
            a.closingOutstanding = closing.getOrDefault(user, BigDecimal.ZERO);
        }
    }

    private Row toRow(UUID key, Acc a, Map<UUID, String> names, UUID companyId) {
        boolean system = SYSTEM.equals(key);
        UUID userId = key == null || system ? null : key;
        String name = key == null ? "Branch total" : system ? SYSTEM_NAME
                : names.containsKey(key) ? names.get(key) : scope.displayName(key, companyId);
        long assigned = a.delivered + a.deliveryPending;
        BigDecimal success = assigned == 0 ? null
                : BigDecimal.valueOf(a.delivered * 100L).divide(BigDecimal.valueOf(assigned), 1, RoundingMode.HALF_UP);
        BigDecimal collected = a.counterCash.add(a.deliveryCash);
        return new Row(userId, name, system, a.booked, a.cancelled, money(a.bookingValue), weight(a.bookedWeight),
                a.paidCount, a.toPayCount, a.codCount, a.creditCount,
                money(a.counterCash), money(a.counterOnline), money(a.counterPending),
                a.delivered, a.deliveryPending, a.failedAttempts, money(a.deliveryCash), success,
                money(a.walletDebit), money(a.walletRefund), money(a.walletDebit.subtract(a.walletRefund)),
                money(a.commission), money(collected), money(a.openingOutstanding), money(a.handedOver),
                money(a.closingOutstanding), money(a.awaitingApproval), money(a.expenses), money(a.cashGiven),
                money(a.cashTaken));
    }

    private String detailOf(CashHandover h, UUID companyId) {
        StringBuilder sb = new StringBuilder();
        if (h.isExpense() && h.getExpenseCategory() != null) sb.append(h.getExpenseCategory().label()).append(" · ");
        if (h.isCashGiven()) {
            sb.append("Given by ").append(scope.displayName(h.getUserId(), companyId))
                    .append(" to ").append(scope.displayName(h.getToUserId(), companyId));
        } else if (h.isCashTaken()) {
            sb.append("Debited by ").append(scope.displayName(h.getUserId(), companyId))
                    .append(" from ").append(scope.displayName(h.getToUserId(), companyId));
        } else if (h.getDecidedBy() != null) {
            sb.append(h.getStatus() == com.courier.modules.finance.domain.CashHandoverStatus.REJECTED ? "Rejected by " : "Approved by ")
                    .append(scope.displayName(h.getDecidedBy(), companyId));
        } else {
            sb.append("Awaiting approval");
        }
        if (h.getReference() != null) sb.append(" · Ref ").append(h.getReference());
        if (h.getRemarks() != null) sb.append(" · ").append(h.getRemarks());
        if (h.getDecisionRemarks() != null) sb.append(" · ").append(h.getDecisionRemarks());
        if (h.getVoidReason() != null) sb.append(" · Voided: ").append(h.getVoidReason());
        return sb.toString();
    }

    private static boolean isCash(Booking b) {
        return "CASH".equals(b.counterMethod());
    }

    private static UUID key(UUID userId) {
        return userId == null ? SYSTEM : userId;
    }

    private static LocalDate day(Instant at) {
        return LocalDate.ofInstant(at, IST);
    }

    private static Instant startOf(LocalDate day) {
        return day.atStartOfDay(IST).toInstant();
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal weight(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(3, RoundingMode.HALF_UP);
    }

    static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate d) return d;
        if (value instanceof java.sql.Date d) return d.toLocalDate();
        if (value instanceof java.util.Date d) return LocalDate.ofInstant(d.toInstant(), IST);
        return LocalDate.parse(value.toString().substring(0, 10));
    }

    private record Window(UUID companyId, AuthenticatedUser caller, UUID branchId, LocalDate from, LocalDate to,
                          Attribution attribution, LocalDate trackingFrom) {
        boolean inPeriod(LocalDate day) {
            return day != null && !day.isBefore(from) && !day.isAfter(to);
        }

        /** Whether cash was already being counted before the window's first day. */
        boolean countsBefore() {
            return trackingFrom != null && trackingFrom.isBefore(from);
        }
    }

    private record Facts(List<Booking> bookings, List<Delivery> deliveries, List<CashHandover> allHandovers,
                         List<CashHandover> approvedHandovers, List<Attributed> entries) {
    }

    private record Attributed(WalletTransaction entry, Share share) {
    }

    /** Running totals for one user. */
    private static final class Acc {
        long booked, cancelled, paidCount, toPayCount, codCount, creditCount, delivered, deliveryPending, failedAttempts;
        BigDecimal bookingValue = BigDecimal.ZERO, bookedWeight = BigDecimal.ZERO;
        BigDecimal counterCash = BigDecimal.ZERO, counterOnline = BigDecimal.ZERO, counterPending = BigDecimal.ZERO;
        BigDecimal deliveryCash = BigDecimal.ZERO;
        BigDecimal walletDebit = BigDecimal.ZERO, walletRefund = BigDecimal.ZERO, commission = BigDecimal.ZERO;
        BigDecimal handedOver = BigDecimal.ZERO, openingOutstanding = BigDecimal.ZERO, closingOutstanding = BigDecimal.ZERO;
        BigDecimal awaitingApproval = BigDecimal.ZERO, expenses = BigDecimal.ZERO, cashGiven = BigDecimal.ZERO;
        BigDecimal cashTaken = BigDecimal.ZERO;

        boolean hasAnything() {
            return booked > 0 || delivered > 0 || deliveryPending > 0
                    || walletDebit.signum() != 0 || walletRefund.signum() != 0 || commission.signum() != 0
                    || handedOver.signum() != 0 || openingOutstanding.signum() != 0 || closingOutstanding.signum() != 0
                    || awaitingApproval.signum() != 0 || expenses.signum() != 0 || cashGiven.signum() != 0
                    || cashTaken.signum() != 0;
        }

        void add(Acc o) {
            booked += o.booked; cancelled += o.cancelled; paidCount += o.paidCount; toPayCount += o.toPayCount;
            codCount += o.codCount; creditCount += o.creditCount; delivered += o.delivered;
            deliveryPending += o.deliveryPending; failedAttempts += o.failedAttempts;
            bookingValue = bookingValue.add(o.bookingValue); bookedWeight = bookedWeight.add(o.bookedWeight);
            counterCash = counterCash.add(o.counterCash); counterOnline = counterOnline.add(o.counterOnline);
            counterPending = counterPending.add(o.counterPending); deliveryCash = deliveryCash.add(o.deliveryCash);
            walletDebit = walletDebit.add(o.walletDebit); walletRefund = walletRefund.add(o.walletRefund);
            commission = commission.add(o.commission); handedOver = handedOver.add(o.handedOver);
            openingOutstanding = openingOutstanding.add(o.openingOutstanding);
            closingOutstanding = closingOutstanding.add(o.closingOutstanding);
            awaitingApproval = awaitingApproval.add(o.awaitingApproval); expenses = expenses.add(o.expenses);
            cashGiven = cashGiven.add(o.cashGiven);
            cashTaken = cashTaken.add(o.cashTaken);
        }
    }
}
