package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.BranchUserActivityPort.PaymentKind;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryCollection;
import com.courier.modules.shipment.domain.DeliveryCollectionRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What the delivery person collects at the door for a To-Pay / COD shipment, and how the customer paid it
 * (cash, or online through a Razorpay UPI QR).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryCollectionService {

    private static final String ENTITY = "DeliveryCollection";
    private static final int MAX_PREVIOUS_QR_IDS_LENGTH = 450;

    private static final String DELIVERY_ROLES = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "', '" + Roles.DELIVERY_PERSON + "', '"
            + Roles.DELIVERY_OPERATOR + "')";

    private final DeliveryCollectionRepository repository;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final PaymentModeService paymentModeService;
    private final CompanyPaymentGatewayResolver gatewayResolver;
    private final WalletService walletService;
    private final AuditService auditService;
    private final PaymentModeRepository paymentModeRepository;
    private final PlatformTransactionManager transactionManager;

    /**
     * What to collect, what kind of shipment it is, whether Online is on offer, and the collection recorded so far.
     *
     * @param kind       TO_PAY, COD or NONE (nothing to collect)
     * @param collection null until the delivery person has chosen how the customer pays
     */
    public record CollectionView(BigDecimal amount, String kind, boolean onlineAvailable, DeliveryCollection collection,
                                 boolean delivered) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER + DeliveryAccess.OR_BOOKING_STAFF)
    public CollectionView view(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        requireAccess(shipment, companyId);
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        BigDecimal amount = amountToCollect(shipment, mode);
        PaymentKind paymentKind = kindOf(shipment, mode);
        String kind = paymentKind == PaymentKind.TO_PAY || paymentKind == PaymentKind.COD ? paymentKind.name() : "NONE";
        return new CollectionView(amount, kind, onlineAvailable(companyId),
                repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null),
                shipment.getStatus() == ShipmentStatus.DELIVERED);
    }

    /** Online needs the company's own Razorpay keys. */
    public boolean onlineAvailable(UUID companyId) {
        return "RAZORPAY".equals(gatewayResolver.resolve(companyId).name());
    }

    /** What the delivery person collects: a COD shipment's COD amount, else To-Pay / COD freight; nothing otherwise. */
    @Transactional(readOnly = true)
    public BigDecimal amountToCollect(Shipment s, PaymentMode mode) {
        BigDecimal net = chargeRepository.findByShipmentIdWithinCompany(s.getId(), s.getCompanyId() != null
                        ? s.getCompanyId() : CompanyContext.requireCompanyId())
                .map(ShipmentCharge::getNetAmount).orElse(BigDecimal.ZERO);
        return amountToCollect(s, kindOf(s, mode), net);
    }

    /** The rule itself, for callers that already hold the net charge (the User Performance Report loads them in bulk). */
    public static BigDecimal amountToCollect(Shipment s, PaymentKind kind, BigDecimal netCharge) {
        return amountToCollect(s.getCodAmount(), kind, netCharge);
    }

    public static BigDecimal amountToCollect(BigDecimal codAmount, PaymentKind kind, BigDecimal netCharge) {
        BigDecimal net = netCharge == null ? BigDecimal.ZERO : netCharge;
        if (kind == PaymentKind.COD && codAmount != null && codAmount.signum() > 0) {
            return codAmount;
        }
        if (kind == PaymentKind.COD || kind == PaymentKind.TO_PAY) {
            return net;
        }
        return BigDecimal.ZERO;
    }

    /**
     * The receiver pays an amount that belongs to the business customer: Cash on Delivery with its COD amount, or a
     * credit (To Be Billed) booking with a collection amount. The freight of a credit booking is still billed.
     */
    public static boolean collectsForCustomer(Shipment s, PaymentMode mode) {
        return collectsForCustomer(s.getCodAmount(), mode);
    }

    private static boolean collectsForCustomer(BigDecimal codAmount, PaymentMode mode) {
        return (mode.isCashOnDelivery() || mode.isRequiresCreditAccount()) && codAmount != null && codAmount.signum() > 0;
    }

    /** How the shipment is collected at the door: a credit booking with a collection amount is collected as COD. */
    public static PaymentKind kindOf(Shipment s, PaymentMode mode) {
        return kindOf(s.getCodAmount(), mode);
    }

    public static PaymentKind kindOf(BigDecimal codAmount, PaymentMode mode) {
        PaymentKind kind = kindOf(mode);
        return kind == PaymentKind.CREDIT && collectsForCustomer(codAmount, mode) ? PaymentKind.COD : kind;
    }

    public static PaymentKind kindOf(PaymentMode mode) {
        if (mode.isRequiresCreditAccount()) return PaymentKind.CREDIT;
        if (mode.isCashOnDelivery()) return PaymentKind.COD;
        if (mode.isCollectAtDelivery()) return PaymentKind.TO_PAY;
        if (mode.isCollectAtBooking()) return PaymentKind.PAID;
        return PaymentKind.CREDIT;
    }

    // ------------------------------------------------------------------ Online: Razorpay UPI QR

    /**
     * The QR to show: the open one while it can still be paid for what is still due, else a new single-use QR.
     * What is due is always worked out here from the shipment's charges, never taken from the caller. If money was
     * already captured on an earlier QR, the new QR is for the rest. Already PAID for at least what is due now: the
     * row, untouched. PAID online but the charges rose since: back to PENDING with a QR for the difference.
     * <p>Razorpay is asked about payments before the shipment row is locked, so a slow Razorpay never holds the lock.
     * The lock is then taken and the collection re-read; if it changed meanwhile (another tap, the webhook) the whole
     * decision is made again. Creating the QR does happen under the lock: two taps (or two phones) must end up with one
     * row and one open QR, and a QR created outside the lock could be shown to the customer, paid, and then lost.
     */
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER + DeliveryAccess.OR_BOOKING_STAFF)
    public DeliveryCollection openQr(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        for (int attempt = 0; attempt < 3; attempt++) {
            DeliveryCollection done = tryOpenQr(shipmentId, companyId);
            if (done != null) {
                return done;
            }
        }
        throw new BusinessRuleException("The payment changed while the QR was being opened. Try again.");
    }

    /** One attempt of {@link #openQr}; null when the collection changed between the Razorpay check and the lock. */
    private DeliveryCollection tryOpenQr(UUID shipmentId, UUID companyId) {
        Shipment shipment = unlockedShipment(shipmentId, companyId);
        DeliveryAssignment run = requireAccess(shipment, companyId);
        BigDecimal due = dueNow(shipment, companyId);
        DeliveryCollection seen = repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null);
        Captured got = new Captured(BigDecimal.ZERO, null);
        if (seen != null) {
            if (seen.isPaid() && !shortNow(seen, shipment, due)) {
                return seen;
            }
            got = captured(seen, companyId);
            if (got == null) {
                throw new BusinessRuleException("Could not check the payment with Razorpay. Try again.");
            }
            if (due.signum() > 0 && covers(got, due)) {
                Captured g = got;
                return tx().execute(st -> {
                    Shipment s = lockedShipment(shipmentId, companyId);
                    DeliveryCollection c = repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null);
                    if (c == null || !sameRow(seen, c)) {
                        return null;
                    }
                    return settleIfCovered(c, g, dueNow(s, companyId)) ? c : null;
                });
            }
        }
        if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is not out for delivery.".formatted(shipment.getShipmentNumber()));
        }
        if (!onlineAvailable(companyId)) {
            throw new BusinessRuleException("Online payment is not set up for this company. Take cash instead.");
        }
        if (due.signum() <= 0) {
            throw new BusinessRuleException("Nothing to collect for shipment %s.".formatted(shipment.getShipmentNumber()));
        }
        Captured g = got;
        return tx().execute(st -> {
            Shipment s = lockedShipment(shipmentId, companyId);
            DeliveryCollection c = repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null);
            BigDecimal dueLocked = dueNow(s, companyId);
            if (!sameRow(seen, c) || s.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY || dueLocked.compareTo(due) != 0) {
                return null;
            }
            DeliveryCollection row = c != null ? c : newRow(s, run, dueLocked);
            Captured now = g;
            // A single-use QR that took a payment is used up: the rest needs a new one.
            boolean amountChanged = row.getAmount().compareTo(dueLocked) != 0 || row.isPaid() || now.openQrUsed();
            if (c != null && !keepsOpenQr(row, amountChanged)) {
                // About to replace the QR: a payment may have landed since Razorpay was asked, so ask again under the
                // lock (rare: only when a QR is (re)created) and never open a QR for money already paid.
                now = captured(row, companyId);
                if (now == null) {
                    throw new BusinessRuleException("Could not check the payment with Razorpay. Try again.");
                }
                if (covers(now, dueLocked)) {
                    settleIfCovered(row, now, dueLocked);
                    return row;
                }
                amountChanged = amountChanged || now.openQrUsed();
            }
            if (row.isPaid()) {
                log.warn("Shipment {}: {} paid online but {} due now; opening a QR for the rest", s.getShipmentNumber(),
                        now.total(), dueLocked);
            }
            recordCaptured(row, now);
            row.setMethod(DeliveryCollection.Method.ONLINE);
            row.setStatus(DeliveryCollection.Status.PENDING);
            row.setAmount(dueLocked);
            ensureOpenQr(row, s, dueLocked.subtract(now.total()), amountChanged, companyId);
            return repository.save(row);
        });
    }

    /**
     * The collection, refreshed from Razorpay while an Online one is pending (or paid for less than is due now). It
     * turns PAID only when Razorpay reports captured payments (on the open QR or any it replaced) adding up to what is
     * due now. Not covered and the charges changed while out for delivery: the QR is reopened for what is still due
     * (a row paid online whose charges rose goes back to PENDING with a QR for the difference). Nothing due any more:
     * the open QR is closed and any money captured is recorded. Empty when no way of paying has been chosen yet.
     * <p>The app polls this every few seconds: Razorpay is asked without any lock; the shipment row is locked (and the
     * collection re-read) only when something has to be written. If the collection changed meanwhile, nothing is
     * written and the next poll decides again.
     */
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER + DeliveryAccess.OR_BOOKING_STAFF)
    public Optional<DeliveryCollection> status(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment shipment = unlockedShipment(shipmentId, companyId);
        requireAccess(shipment, companyId);
        Optional<DeliveryCollection> found = repository.findByShipmentWithinCompany(shipmentId, companyId);
        if (found.isEmpty() || found.get().getMethod() != DeliveryCollection.Method.ONLINE) {
            return found;
        }
        if (shipment.getStatus() == ShipmentStatus.DELIVERED) {
            return found;
        }
        DeliveryCollection seen = found.get();
        BigDecimal due = dueNow(shipment, companyId);
        if (seen.isPaid() && !seen.paidShort(due)) {
            return found;
        }
        Captured got = captured(seen, companyId);
        if (got == null || decide(seen, shipment, got, due) == Step.NONE) {
            return found;
        }
        DeliveryCollection after = tx().execute(st -> {
            Shipment s = lockedShipment(shipmentId, companyId);
            DeliveryCollection c = repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null);
            if (c == null || !sameRow(seen, c)) {
                return c;
            }
            BigDecimal dueLocked = dueNow(s, companyId);
            apply(decide(c, s, got, dueLocked), c, s, got, dueLocked, companyId);
            return c;
        });
        return Optional.ofNullable(after != null ? after : seen);
    }

    /** What {@link #status} has to write, worked out without touching the row. */
    private enum Step { NONE, CLOSE_NOTHING_DUE, SETTLE, REOPEN, RECORD }

    private static Step decide(DeliveryCollection c, Shipment s, Captured got, BigDecimal due) {
        if (c.isPaid() && !shortNow(c, s, due)) {
            return Step.NONE;
        }
        if (due.signum() <= 0) {
            boolean unrecorded = !c.isPaid() && got.firstId() != null && got.total().signum() > 0;
            return c.getGatewayQrId() != null || unrecorded ? Step.CLOSE_NOTHING_DUE : Step.NONE;
        }
        if (covers(got, due)) {
            return Step.SETTLE;
        }
        if (s.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY && (c.isPaid() || got.openQrUsed()
                || c.getAmount() == null || c.getAmount().compareTo(due) != 0)) {
            return Step.REOPEN;
        }
        // Not covered and no QR to reopen (e.g. a failed attempt): still keep the money captured on the row.
        return capturedMoreThanRecorded(c, got) ? Step.RECORD : Step.NONE;
    }

    private static boolean capturedMoreThanRecorded(DeliveryCollection c, Captured got) {
        BigDecimal recorded = c.getPaidAmount() == null ? BigDecimal.ZERO : c.getPaidAmount();
        return got.firstId() != null && got.total().compareTo(recorded) > 0;
    }

    private void apply(Step step, DeliveryCollection c, Shipment s, Captured got, BigDecimal due, UUID companyId) {
        switch (step) {
            case CLOSE_NOTHING_DUE -> closeNothingDue(c, got, companyId);
            case SETTLE -> settleIfCovered(c, got, due);
            case REOPEN -> {
                // The QR is about to be replaced: a payment may have landed since Razorpay was asked (outside the
                // lock), so ask again here. Rare (a write), never on a quiet poll.
                Captured now = captured(c, companyId);
                if (now == null) {
                    log.warn("Shipment {}: Razorpay could not be asked before reopening the QR; left as it was",
                            c.getShipmentNumber());
                    return;
                }
                if (covers(now, due)) {
                    settleIfCovered(c, now, due);
                    return;
                }
                if (c.isPaid()) {
                    log.warn("Shipment {}: {} paid online but {} due now; opening a QR for the rest",
                            c.getShipmentNumber(), now.total(), due);
                }
                recordCaptured(c, now);
                c.setStatus(DeliveryCollection.Status.PENDING);
                c.setAmount(due);
                ensureOpenQr(c, s, due.subtract(now.total()), true, companyId);
                repository.save(c);
            }
            case RECORD -> {
                recordCaptured(c, got);
                repository.save(c);
                log.info("Shipment {}: {} received online so far, {} due", c.getShipmentNumber(), got.total(), due);
            }
            case NONE -> {
            }
        }
    }

    /**
     * {@code qr_code.credited}, called by the shipment payment webhook when the QR is not a booking payment. Razorpay is
     * asked for the QR's payments; the webhook body is never trusted. The payments are weighed against what is due now,
     * so a payment of the old amount does not settle a delivery whose charges rose. True when the QR belongs to a delivery.
     * <p>The webhook has no logged-in user: nothing here may go through a method-secured service (what is due is
     * worked out from the repositories, scoped to the collection's company). A payment on a QR of a shipment already
     * delivered for cash is audited ({@link AuditAction#DELIVERY_PAYMENT_AFTER_CASH}) so the office can refund one of them.
     */
    @Transactional
    public boolean settleFromWebhook(String qrId) {
        if (qrId == null || qrId.isBlank()) {
            return false;
        }
        Optional<DeliveryCollection> found = repository.findFirstByGatewayQrId(qrId);
        if (found.isEmpty()) {
            found = repository.findByPreviousQrId(qrId);
        }
        found.ifPresent(c -> CompanyContext.runAs(c.getCompanyId(), () -> {
            UUID companyId = c.getCompanyId();
            if (c.isPaid() && c.getMethod() == DeliveryCollection.Method.CASH) {
                paymentAfterCash(c, qrId, companyId);
                return;
            }
            Shipment s = shipmentRepository.findByIdWithinCompany(c.getShipmentId(), companyId).orElse(null);
            BigDecimal due = s == null ? c.getAmount() : dueIfKnown(s, companyId).orElse(c.getAmount());
            if (c.isPaid() && (s == null ? !c.paidShort(due) : !shortNow(c, s, due))) {
                return;
            }
            Captured got = captured(c, companyId);
            if (got == null) {
                return;
            }
            if (s == null) {
                if (!settleIfCovered(c, got, due) && capturedMoreThanRecorded(c, got)) {
                    recordCaptured(c, got);
                    repository.save(c);
                }
                return;
            }
            Step step = decide(c, s, got, due);
            if (step == Step.SETTLE || step == Step.CLOSE_NOTHING_DUE || step == Step.RECORD) {
                apply(step, c, s, got, due, companyId);
            }
        }));
        return found.isPresent();
    }

    /** Money captured on a QR of a collection already delivered for cash: audited and logged, never recorded as paid. */
    private void paymentAfterCash(DeliveryCollection c, String qrId, UUID companyId) {
        Captured got = captured(c, companyId);
        if (got == null || got.firstId() == null || got.total().signum() <= 0) {
            return;
        }
        log.warn("Shipment {} was delivered for cash but {} was paid online on QR {} ({}): refund one of them",
                c.getShipmentNumber(), got.total(), qrId, got.firstId());
        auditService.record(AuditAction.DELIVERY_PAYMENT_AFTER_CASH, ENTITY, c.getId(),
                Map.of("shipmentNumber", c.getShipmentNumber(), "amount", got.total().toPlainString(),
                        "paymentId", got.firstId(), "qrId", qrId));
    }

    /** One online payment whose parcel has not been delivered (the office refunds it from the Razorpay dashboard). */
    public record PaidNotDelivered(UUID shipmentId, String shipmentNumber, BigDecimal amount, Instant paidAt,
                                   String paymentId, String shipmentStatus) {
    }

    /**
     * Online payments whose shipment is not DELIVERED (any other status, RTO ones included). A company admin sees every
     * branch; anyone else only their own branch. Two bulk loads, no per-row lookups.
     */
    @Transactional(readOnly = true)
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER)
    public List<PaidNotDelivered> paidNotDelivered() {
        UUID companyId = CompanyContext.requireCompanyId();
        boolean admin = SecurityUtils.getCurrentUser()
                .map(u -> u.hasRole(Roles.COMPANY_ADMIN) || u.isSuperAdmin()).orElse(false);
        UUID branchId = admin ? null : walletService.getForBranch(null).getBranchId();
        List<DeliveryCollection> paid = repository.findPaidOnlineByBranch(companyId, branchId);
        if (paid.isEmpty()) {
            return List.of();
        }
        Map<UUID, Shipment> shipments = new LinkedHashMap<>();
        shipmentRepository.findAllByCompanyIdAndIdIn(companyId, paid.stream().map(DeliveryCollection::getShipmentId).toList())
                .forEach(s -> shipments.put(s.getId(), s));
        return paid.stream()
                .filter(c -> shipments.get(c.getShipmentId()) != null
                        && shipments.get(c.getShipmentId()).getStatus() != ShipmentStatus.DELIVERED)
                .map(c -> new PaidNotDelivered(c.getShipmentId(), c.getShipmentNumber(),
                        c.getPaidAmount() != null ? c.getPaidAmount() : c.getAmount(), c.getPaidAt(),
                        c.getGatewayPaymentId(), shipments.get(c.getShipmentId()).getStatus().name()))
                .toList();
    }

    static final String PAYMENT_NOT_RECEIVED = "Payment not received yet. Wait for the customer's payment or take cash.";
    static final String PAID_ONLINE_DELIVER_AS_ONLINE =
            "Customer already paid %s online. Deliver as Online and return any cash taken.";
    static final String PART_PAID_ONLINE = "%s already paid online. The customer must pay the remaining %s on the new QR.";

    /**
     * Records how the customer paid at deliver, inside the deliver transaction (the caller has already checked who may
     * deliver). Returns the method recorded, or null when there is nothing to collect.
     * <ul>
     *   <li>Nothing to collect: an open QR is closed and any money captured on it is recorded on the row.</li>
     *   <li>Online money is weighed against what is due now: captured payments (open QR and every QR it replaced) are
     *       re-read from Razorpay; when Razorpay cannot be asked, only a row already PAID for at least the due counts.</li>
     *   <li>Covered: ONLINE (the row is PAID; settled here if the webhook had not yet). Cash asked for is refused, so
     *       the delivery person is told to return any cash taken.</li>
     *   <li>Not covered, and money already received online (a row whose due rose, a part payment): refused with how
     *       much is still to pay on the new QR, so cash is never recorded over money paid online.</li>
     *   <li>Not covered and ONLINE asked: refused.</li>
     *   <li>Otherwise (CASH or nothing asked): the row becomes CASH / PAID for the due; an open QR is closed first.</li>
     * </ul>
     */
    @Transactional
    public DeliveryCollection.Method settleAtDelivery(Shipment s, PaymentMode mode, DeliveryCollection.Method requested) {
        UUID companyId = CompanyContext.requireCompanyId();
        BigDecimal due = amountToCollect(s, mode).setScale(2, RoundingMode.HALF_UP);
        Optional<DeliveryCollection> existing = repository.findByShipmentWithinCompany(s.getId(), companyId);
        DeliveryCollection c = existing.orElse(null);
        if (due.signum() <= 0) {
            if (c != null && !c.isPaid() && c.getGatewayQrId() != null) {
                closeNothingDue(c, captured(c, companyId), companyId);
            }
            return null;
        }
        boolean onlineRow = c != null && c.getMethod() == DeliveryCollection.Method.ONLINE;
        boolean anyQr = c != null && (c.getGatewayQrId() != null
                || (c.getPreviousQrIds() != null && !c.getPreviousQrIds().isBlank()));
        Captured got = onlineRow || anyQr ? captured(c, companyId) : null;
        boolean paidOnline = onlineRow && c.isPaid();
        if (onlineRow || anyQr) {
            boolean covered = got != null
                    ? covers(got, due)
                    : paidOnline && c.getPaidAmount() != null && c.getPaidAmount().compareTo(due) >= 0;
            if (covered) {
                if (requested == DeliveryCollection.Method.CASH) {
                    BigDecimal paid = got != null ? got.total() : c.getPaidAmount();
                    log.warn("Deliver of shipment {} for cash refused: {} already paid online, {} due",
                            s.getShipmentNumber(), paid, due);
                    throw new BusinessRuleException(PAID_ONLINE_DELIVER_AS_ONLINE.formatted(rupees(paid)));
                }
                if (!c.isPaid() || c.getMethod() != DeliveryCollection.Method.ONLINE || c.paidShort(due)) {
                    c.setMethod(DeliveryCollection.Method.ONLINE);
                    c.setStatus(DeliveryCollection.Status.PENDING);
                    settleIfCovered(c, got, due);
                } else if (c.getAmount() == null || c.getAmount().compareTo(due) != 0) {
                    c.setAmount(due);
                    repository.save(c);
                }
                return DeliveryCollection.Method.ONLINE;
            }
            boolean recordedOnline = onlineRow && c.getPaidAmount() != null && c.getPaidAmount().signum() > 0;
            BigDecimal paidSoFar = got != null ? got.total() : (recordedOnline ? c.getPaidAmount() : BigDecimal.ZERO);
            if (paidSoFar.signum() > 0) {
                log.warn("Deliver of shipment {} refused: {} received online, {} due", s.getShipmentNumber(),
                        paidSoFar, due);
                throw new BusinessRuleException(PART_PAID_ONLINE.formatted(rupees(paidSoFar),
                        rupees(due.subtract(paidSoFar))));
            }
        }
        if (requested == DeliveryCollection.Method.ONLINE) {
            throw new BusinessRuleException(PAYMENT_NOT_RECEIVED);
        }
        if (c == null) {
            DeliveryAssignment run = assignmentRepository.findByShipmentIdWithinCompany(s.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("DeliveryAssignment", s.getId()));
            c = newRow(s, run, due);
        }
        if (c.getGatewayQrId() != null) {
            if (got == null) {
                log.warn("Shipment {} delivered for cash while Razorpay could not be asked about QR {}",
                        s.getShipmentNumber(), c.getGatewayQrId());
            }
            closeOpenQr(c, companyId);
        }
        c.setMethod(DeliveryCollection.Method.CASH);
        c.setStatus(DeliveryCollection.Status.PAID);
        c.setAmount(due);
        c.setPaidAmount(due);
        c.setPaidAt(Instant.now());
        c.setGatewayPaymentId(null);
        repository.save(c);
        return DeliveryCollection.Method.CASH;
    }

    /**
     * A delivery taken back (owner, 2026-12-19): cash recorded at that delivery is due again, so the next delivery
     * collects it. Money received online (Razorpay) stays received: the next delivery finds it paid.
     */
    @Transactional
    public void undoCashAtDelivery(Shipment s) {
        UUID companyId = CompanyContext.requireCompanyId();
        repository.findByShipmentWithinCompany(s.getId(), companyId)
                .filter(c -> c.getMethod() == DeliveryCollection.Method.CASH && c.isPaid())
                .ifPresent(c -> {
                    c.setStatus(DeliveryCollection.Status.PENDING);
                    c.setPaidAmount(null);
                    c.setPaidAt(null);
                    repository.save(c);
                    log.info("Cash collected at delivery for shipment {} is due again (delivery undone)", s.getShipmentNumber());
                });
    }

    /** Paid online for less than is due now, on a shipment not yet delivered (a delivered one is left alone). */
    private static boolean shortNow(DeliveryCollection c, Shipment s, BigDecimal due) {
        return s.getStatus() != ShipmentStatus.DELIVERED && c.paidShort(due);
    }

    /**
     * Keeps on the row the money Razorpay has captured so far, never lowering what is already recorded, also while it
     * is PENDING (a part payment, or a row paid online whose charges rose): the "paid online, not delivered" list shows
     * it for a refund.
     */
    private static void recordCaptured(DeliveryCollection c, Captured got) {
        if (got.firstId() == null || got.total().signum() <= 0) {
            return;
        }
        if (c.getPaidAmount() == null || got.total().compareTo(c.getPaidAmount()) > 0) {
            c.setPaidAmount(got.total());
        }
        if (c.getGatewayPaymentId() == null) {
            c.setGatewayPaymentId(got.firstId());
        }
        if (c.getPaidAt() == null) {
            c.setPaidAt(Instant.now());
        }
    }

    /** The same rule as {@link #ensureOpenQr}: the open QR is kept (no new QR) while it can still be paid. */
    private static boolean keepsOpenQr(DeliveryCollection c, boolean amountChanged) {
        return !amountChanged && c.getGatewayQrId() != null && c.getQrCloseBy() != null
                && c.getQrCloseBy().isAfter(Instant.now().plusSeconds(60));
    }

    static String rupees(BigDecimal amount) {
        return "₹" + (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static boolean covers(Captured got, BigDecimal due) {
        return got.firstId() != null && got.total().compareTo(due) >= 0;
    }

    /** Nothing is due any more: the open QR is closed, and any money captured is recorded on the row. */
    private void closeNothingDue(DeliveryCollection c, Captured got, UUID companyId) {
        if (c.getGatewayQrId() != null) {
            closeOpenQr(c, companyId);
        }
        if (!c.isPaid() && got != null && got.firstId() != null && got.total().signum() > 0) {
            log.warn("Shipment {}: nothing is due but {} was paid online ({})", c.getShipmentNumber(), got.total(),
                    got.firstId());
            c.setAmount(BigDecimal.ZERO.setScale(2));
            markPaid(c, got.total(), got.firstId());
            return;
        }
        repository.save(c);
    }

    /** Closes the open QR at Razorpay (best effort) and keeps its id, so a payment on it is still found. */
    private void closeOpenQr(DeliveryCollection c, UUID companyId) {
        try {
            gatewayResolver.resolve(companyId).closeQr(c.getGatewayQrId());
        } catch (BusinessRuleException e) {
            log.warn("Could not close Razorpay QR {} of shipment {}: {}", c.getGatewayQrId(),
                    c.getShipmentNumber(), e.getMessage());
        }
        c.setPreviousQrIds(appendId(c.getPreviousQrIds(), c.getGatewayQrId()));
        c.setGatewayQrId(null);
        c.setQrImageUrl(null);
        c.setQrCloseBy(null);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    /** The same row, unchanged since it was read before the lock (both absent counts as unchanged). */
    private static boolean sameRow(DeliveryCollection seen, DeliveryCollection now) {
        if (seen == null || now == null) {
            return seen == now;
        }
        return Objects.equals(seen.getId(), now.getId()) && Objects.equals(seen.getVersion(), now.getVersion())
                && seen.getStatus() == now.getStatus() && seen.getMethod() == now.getMethod()
                && Objects.equals(seen.getGatewayQrId(), now.getGatewayQrId())
                && Objects.equals(seen.getPreviousQrIds(), now.getPreviousQrIds());
    }

    private Shipment unlockedShipment(UUID shipmentId, UUID companyId) {
        return shipmentRepository.findByIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
    }

    private Shipment lockedShipment(UUID shipmentId, UUID companyId) {
        return shipmentRepository.findByIdWithinCompanyForUpdate(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
    }

    /**
     * What is due now. The payment mode is read from its repository, scoped to the company, never through the
     * method-secured {@link PaymentModeService}: the Razorpay webhook calls this with no logged-in user.
     */
    private BigDecimal dueNow(Shipment shipment, UUID companyId) {
        return dueIfKnown(shipment, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("PaymentMode", shipment.getPaymentModeId()));
    }

    private Optional<BigDecimal> dueIfKnown(Shipment shipment, UUID companyId) {
        if (shipment.getPaymentModeId() == null) {
            return Optional.empty();
        }
        return paymentModeRepository.findByIdWithinCompany(shipment.getPaymentModeId(), companyId)
                .map(mode -> amountToCollect(shipment, mode).setScale(2, RoundingMode.HALF_UP));
    }

    private DeliveryCollection newRow(Shipment shipment, DeliveryAssignment run, BigDecimal amount) {
        DeliveryCollection c = new DeliveryCollection();
        c.setShipmentId(shipment.getId());
        c.setShipmentNumber(shipment.getShipmentNumber());
        c.setBranchId(run.getDeliveryBranchId() != null ? run.getDeliveryBranchId() : shipment.getDeliveryBranchId());
        c.setDeliveryUserId(run.getDeliveryUserId());
        c.setAmount(amount);
        c.setMethod(DeliveryCollection.Method.ONLINE);
        c.setStatus(DeliveryCollection.Status.PENDING);
        return c;
    }

    /** Keeps the open QR while it can still be paid for {@code amount}; else closes it and opens a new one. */
    private void ensureOpenQr(DeliveryCollection c, Shipment shipment, BigDecimal qrAmount, boolean amountChanged,
                             UUID companyId) {
        BigDecimal amount = qrAmount.setScale(2, RoundingMode.HALF_UP);
        Instant now = Instant.now();
        if (keepsOpenQr(c, amountChanged)) {
            return;
        }
        PaymentGatewayPort gateway = gatewayResolver.resolve(companyId);
        if (c.getGatewayQrId() != null) {
            try {
                gateway.closeQr(c.getGatewayQrId());
            } catch (BusinessRuleException e) {
                log.warn("Could not close Razorpay QR {} of shipment {}: {}", c.getGatewayQrId(),
                        c.getShipmentNumber(), e.getMessage());
            }
            c.setPreviousQrIds(appendId(c.getPreviousQrIds(), c.getGatewayQrId()));
        }
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("company", companyId.toString());
        notes.put("deliveryCollection", c.getId().toString());
        notes.put("shipmentNumber", shipment.getShipmentNumber());
        PaymentGatewayPort.GatewayQr qr = gateway.createQr(amount, "Shipment " + shipment.getShipmentNumber(),
                "Courier payment at delivery for shipment " + shipment.getShipmentNumber(),
                now.plus(ShipmentPaymentService.QR_LIFETIME), notes);
        c.setGatewayQrId(qr.qrId());
        c.setQrImageUrl(qr.imageUrl());
        c.setQrCloseBy(qr.closeBy());
        log.info("Razorpay QR {} opened for delivery of shipment {} ({})", qr.qrId(), c.getShipmentNumber(), amount);
    }

    private static String appendId(String ids, String id) {
        List<String> all = new ArrayList<>();
        if (ids != null && !ids.isBlank()) {
            all.addAll(List.of(ids.split(",")));
        }
        all.add(id);
        String joined = String.join(",", all);
        while (joined.length() > MAX_PREVIOUS_QR_IDS_LENGTH && all.size() > 1) {
            all.remove(0);
            joined = String.join(",", all);
        }
        return joined;
    }

    /** Captured money found at Razorpay for this collection, and the first payment id. */
    private record Captured(BigDecimal total, String firstId, boolean openQrUsed) {
        Captured(BigDecimal total, String firstId) {
            this(total, firstId, false);
        }

    }

    /**
     * Asks Razorpay for the payments of the open QR and every QR it replaced, counting each captured payment once.
     * Null when Razorpay could not be asked (the collection is left as it was).
     */
    private Captured captured(DeliveryCollection c, UUID companyId) {
        Set<String> qrIds = new java.util.LinkedHashSet<>();
        if (c.getGatewayQrId() != null) {
            qrIds.add(c.getGatewayQrId());
        }
        if (c.getPreviousQrIds() != null && !c.getPreviousQrIds().isBlank()) {
            qrIds.addAll(List.of(c.getPreviousQrIds().split(",")));
        }
        if (qrIds.isEmpty()) {
            return new Captured(BigDecimal.ZERO, null);
        }
        PaymentGatewayPort gateway = gatewayResolver.resolve(companyId);
        Set<String> seen = new HashSet<>();
        BigDecimal received = BigDecimal.ZERO;
        String firstId = null;
        boolean openQrUsed = false;
        for (String qrId : qrIds) {
            List<PaymentGatewayPort.GatewayPayment> payments;
            try {
                payments = gateway.fetchQrPayments(qrId);
            } catch (BusinessRuleException e) {
                log.warn("Could not ask Razorpay about QR {} of shipment {}: {}", qrId, c.getShipmentNumber(),
                        e.getMessage());
                return null;
            }
            for (PaymentGatewayPort.GatewayPayment p : payments) {
                if (p.captured() && seen.add(p.paymentId())) {
                    openQrUsed |= qrId.equals(c.getGatewayQrId());
                    received = received.add(p.amount());
                    firstId = firstId == null ? p.paymentId() : firstId;
                }
            }
        }
        return new Captured(received, firstId, openQrUsed);
    }

    /** PAID only when captured money covers what is due now. */
    private boolean settleIfCovered(DeliveryCollection c, Captured got, BigDecimal due) {
        if (got.firstId() == null || got.total().compareTo(due) < 0) {
            return false;
        }
        c.setAmount(due);
        markPaid(c, got.total(), got.firstId());
        return true;
    }

    private void markPaid(DeliveryCollection c, BigDecimal received, String paymentId) {
        c.setStatus(DeliveryCollection.Status.PAID);
        c.setPaidAmount(received);
        c.setPaidAt(Instant.now());
        c.setGatewayPaymentId(paymentId);
        repository.save(c);
        log.info("Delivery of shipment {} paid online by Razorpay: {} ({})", c.getShipmentNumber(), received, paymentId);
        auditService.record(AuditAction.DELIVERY_PAYMENT_RECEIVED, ENTITY, c.getId(),
                Map.of("shipmentNumber", c.getShipmentNumber(), "amount", received.toPlainString(),
                        "paymentId", paymentId));
    }

    /** The shipment's own delivery person, or office staff of the delivery branch (the wallet lookup enforces the branch). */
    private DeliveryAssignment requireAccess(Shipment shipment, UUID companyId) {
        DeliveryAssignment run = assignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipment.getId()));
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isRider()) {
            if (!caller.userId().equals(run.getDeliveryUserId())) {
                throw new ResourceNotFoundException("Shipment", shipment.getId());
            }
            return run;
        }
        walletService.getForBranch(run.getDeliveryBranchId() != null ? run.getDeliveryBranchId()
                : shipment.getDeliveryBranchId());
        return run;
    }
}
