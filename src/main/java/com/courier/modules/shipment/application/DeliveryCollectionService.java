package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.BranchUserActivityPort.PaymentKind;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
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
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /**
     * What to collect, what kind of shipment it is, whether Online is on offer, and the collection recorded so far.
     *
     * @param kind       TO_PAY, COD or NONE (nothing to collect)
     * @param collection null until the delivery person has chosen how the customer pays
     */
    public record CollectionView(BigDecimal amount, String kind, boolean onlineAvailable, DeliveryCollection collection) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER)
    public CollectionView view(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        requireAccess(shipment, companyId);
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        BigDecimal amount = amountToCollect(shipment, mode);
        PaymentKind paymentKind = kindOf(mode);
        String kind = paymentKind == PaymentKind.TO_PAY || paymentKind == PaymentKind.COD ? paymentKind.name() : "NONE";
        return new CollectionView(amount, kind, onlineAvailable(companyId),
                repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null));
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
        return amountToCollect(s, kindOf(mode), net);
    }

    /** The rule itself, for callers that already hold the net charge (the User Performance Report loads them in bulk). */
    public static BigDecimal amountToCollect(Shipment s, PaymentKind kind, BigDecimal netCharge) {
        BigDecimal net = netCharge == null ? BigDecimal.ZERO : netCharge;
        if (kind == PaymentKind.COD && s.getCodAmount() != null && s.getCodAmount().signum() > 0) {
            return s.getCodAmount();
        }
        if (kind == PaymentKind.COD || kind == PaymentKind.TO_PAY) {
            return net;
        }
        return BigDecimal.ZERO;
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
     * already captured on an earlier QR, the new QR is for the rest. Already PAID: the row, untouched.
     * The shipment row is locked so two taps (or two phones) end up with one row and one open QR.
     */
    @Transactional
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER)
    public DeliveryCollection openQr(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment shipment = lockedShipment(shipmentId, companyId);
        DeliveryAssignment run = requireAccess(shipment, companyId);
        BigDecimal due = dueNow(shipment);
        Optional<DeliveryCollection> existing = repository.findByShipmentWithinCompany(shipmentId, companyId);
        BigDecimal captured = BigDecimal.ZERO;
        if (existing.isPresent()) {
            DeliveryCollection c = existing.get();
            if (c.isPaid()) {
                return c;
            }
            Captured got = captured(c, companyId);
            if (got == null) {
                throw new BusinessRuleException("Could not check the payment with Razorpay. Try again.");
            }
            if (due.signum() > 0 && settleIfCovered(c, got, due)) {
                return c;
            }
            captured = got.total();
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
        DeliveryCollection c = existing.orElseGet(() -> newRow(shipment, run, due));
        boolean amountChanged = c.getAmount().compareTo(due) != 0;
        c.setMethod(DeliveryCollection.Method.ONLINE);
        c.setStatus(DeliveryCollection.Status.PENDING);
        c.setAmount(due);
        ensureOpenQr(c, shipment, due.subtract(captured), amountChanged, companyId);
        return repository.save(c);
    }

    /**
     * The collection, refreshed from Razorpay while an Online one is pending. It turns PAID only when Razorpay reports
     * captured payments (on the open QR or any it replaced) adding up to what is due now. Unpaid and the charges
     * changed: the QR is reopened for what is still due. Empty when no way of paying has been chosen yet.
     */
    @Transactional
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER)
    public Optional<DeliveryCollection> status(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment shipment = lockedShipment(shipmentId, companyId);
        requireAccess(shipment, companyId);
        Optional<DeliveryCollection> found = repository.findByShipmentWithinCompany(shipmentId, companyId);
        found.ifPresent(c -> {
            if (c.isPaid() || c.getMethod() != DeliveryCollection.Method.ONLINE) {
                return;
            }
            BigDecimal due = dueNow(shipment);
            if (due.signum() <= 0) {
                due = c.getAmount();
            }
            Captured got = captured(c, companyId);
            if (got == null || settleIfCovered(c, got, due)) {
                return;
            }
            if (shipment.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY && due.compareTo(c.getAmount()) != 0) {
                c.setAmount(due);
                ensureOpenQr(c, shipment, due.subtract(got.total()), true, companyId);
                repository.save(c);
            }
        });
        return found;
    }

    /**
     * {@code qr_code.credited}, called by the shipment payment webhook when the QR is not a booking payment. Razorpay is
     * asked for the QR's payments; the webhook body is never trusted. The payments are weighed against what is due now,
     * so a payment of the old amount does not settle a delivery whose charges rose. True when the QR belongs to a delivery.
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
            if (c.isPaid()) {
                return;
            }
            BigDecimal due = shipmentRepository.findByIdWithinCompany(c.getShipmentId(), c.getCompanyId())
                    .map(this::dueNow).filter(d -> d.signum() > 0).orElse(c.getAmount());
            Captured got = captured(c, c.getCompanyId());
            if (got != null) {
                settleIfCovered(c, got, due);
            }
        }));
        return found.isPresent();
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

    /**
     * Records how the customer paid at deliver, inside the deliver transaction (the caller has already checked who may
     * deliver). Returns the method recorded, or null when there is nothing to collect.
     * <ul>
     *   <li>Online money is weighed against what is due now: captured payments (open QR and every QR it replaced) are
     *       re-read from Razorpay; when Razorpay cannot be asked, only a row already PAID for at least the due counts.</li>
     *   <li>Covered: ONLINE, whatever was requested (the row is PAID; settled here if the webhook had not yet).</li>
     *   <li>Not covered, and ONLINE asked, or money already received online (a PAID row whose due rose, a part
     *       payment): refused, so cash is never recorded over money paid online.</li>
     *   <li>Otherwise (CASH or nothing asked): the row becomes CASH / PAID for the due; an open QR is closed first.</li>
     * </ul>
     */
    @Transactional
    public DeliveryCollection.Method settleAtDelivery(Shipment s, PaymentMode mode, DeliveryCollection.Method requested) {
        UUID companyId = CompanyContext.requireCompanyId();
        BigDecimal due = amountToCollect(s, mode).setScale(2, RoundingMode.HALF_UP);
        if (due.signum() <= 0) {
            return null;
        }
        Optional<DeliveryCollection> existing = repository.findByShipmentWithinCompany(s.getId(), companyId);
        DeliveryCollection c = existing.orElse(null);
        boolean onlineRow = c != null && c.getMethod() == DeliveryCollection.Method.ONLINE;
        boolean anyQr = c != null && (c.getGatewayQrId() != null
                || (c.getPreviousQrIds() != null && !c.getPreviousQrIds().isBlank()));
        Captured got = onlineRow || anyQr ? captured(c, companyId) : null;
        boolean paidOnline = onlineRow && c.isPaid();
        if (onlineRow || anyQr) {
            boolean covered = got != null
                    ? got.firstId() != null && got.total().compareTo(due) >= 0
                    : paidOnline && c.getPaidAmount() != null && c.getPaidAmount().compareTo(due) >= 0;
            if (covered) {
                if (!c.isPaid() || c.getMethod() != DeliveryCollection.Method.ONLINE) {
                    c.setMethod(DeliveryCollection.Method.ONLINE);
                    c.setStatus(DeliveryCollection.Status.PENDING);
                    settleIfCovered(c, got, due);
                } else if (c.getAmount() == null || c.getAmount().compareTo(due) != 0) {
                    c.setAmount(due);
                    repository.save(c);
                }
                return DeliveryCollection.Method.ONLINE;
            }
            boolean moneyOnline = paidOnline || (got != null && got.total().signum() > 0);
            if (moneyOnline) {
                log.warn("Deliver of shipment {} refused: {} received online, {} due", s.getShipmentNumber(),
                        got != null ? got.total() : c.getPaidAmount(), due);
                throw new BusinessRuleException(PAYMENT_NOT_RECEIVED);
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
            try {
                gatewayResolver.resolve(companyId).closeQr(c.getGatewayQrId());
            } catch (BusinessRuleException e) {
                log.warn("Could not close Razorpay QR {} of shipment {}: {}", c.getGatewayQrId(),
                        s.getShipmentNumber(), e.getMessage());
            }
            c.setPreviousQrIds(appendId(c.getPreviousQrIds(), c.getGatewayQrId()));
            c.setGatewayQrId(null);
            c.setQrImageUrl(null);
            c.setQrCloseBy(null);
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

    private Shipment lockedShipment(UUID shipmentId, UUID companyId) {
        return shipmentRepository.findByIdWithinCompanyForUpdate(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
    }

    private BigDecimal dueNow(Shipment shipment) {
        return amountToCollect(shipment, paymentModeService.getById(shipment.getPaymentModeId()))
                .setScale(2, RoundingMode.HALF_UP);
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
        if (!amountChanged && c.getGatewayQrId() != null && c.getQrCloseBy() != null
                && c.getQrCloseBy().isAfter(now.plusSeconds(60))) {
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
    private record Captured(BigDecimal total, String firstId) {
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
                    received = received.add(p.amount());
                    firstId = firstId == null ? p.paymentId() : firstId;
                }
            }
        }
        return new Captured(received, firstId);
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
