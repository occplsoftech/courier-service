package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * How the customer pays a Paid booking at the counter: Razorpay, cash, or the company's UPI QR.
 *
 * <p>Razorpay Checkout (the booking screens' way, V200): {@link #openOrder} opens a Razorpay order for the final
 * amount, the browser shows the same Checkout popup as a wallet recharge, and {@link #confirmCheckout} (or the
 * {@code payment.captured} webhook, or {@link #status}) turns the payment PAID from Razorpay's own figures.
 *
 * <p>Razorpay: the shipment is booked with the payment PENDING and the branch wallet untouched. {@link #openQr}
 * opens a single-use Razorpay UPI QR for exactly the shipment's final amount; the booking screen shows it and asks
 * {@link #status} every few seconds, which asks Razorpay for the QR's payments, so the payment turns PAID even when
 * the webhook ({@link #settleFromWebhook}, event {@code qr_code.credited}) is not configured. Only captured payments
 * reported by Razorpay itself count, and only when they add up to the amount.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentPaymentService {

    /** How long a QR can be paid; a new one is opened after that. */
    static final Duration QR_LIFETIME = Duration.ofMinutes(30);
    private static final String ENTITY = "ShipmentPayment";

    private final ShipmentPaymentRepository repository;
    private final ShipmentRepository shipmentRepository;
    private final CompanyPaymentGatewayResolver gatewayResolver;
    private final WalletService walletService;
    private final AuditService auditService;
    private final com.courier.modules.finance.application.CashHandoverService cashHandovers;
    private final DeliveryCollectionService deliveryCollections;

    /** Refuses a Razorpay booking before anything is created when the company has no Razorpay keys. */
    public void requireRazorpayReady(UUID companyId) {
        if (!"RAZORPAY".equals(gatewayResolver.resolve(companyId).name())) {
            throw new BusinessRuleException("Razorpay is not set up for this company. Ask the company admin to add "
                    + "the Razorpay keys in Settings, or take the payment in cash or by QR.");
        }
    }

    /** Called inside the booking transaction for a Paid booking. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ShipmentPayment recordAtBooking(Shipment shipment, ShipmentPayment.Method method, String reference,
                                           BigDecimal amount) {
        return recordAtBooking(shipment, method, reference, amount, null);
    }

    /** Before anything is booked: a QR/UPI payment must name an active company admin (V235). */
    public void requireUpiReceiver(UUID adminUserId) {
        cashHandovers.requireUpiReceiver(adminUserId);
    }

    /**
     * As above; {@code receivedBy} (UPI_QR only, V235): the company admin whose QR/UPI the customer paid into. A
     * handover entry from the booking user to that admin is raised in the same transaction; the wallet is left alone.
     * The payment stays PENDING until that admin approves the entry (V236).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ShipmentPayment recordAtBooking(Shipment shipment, ShipmentPayment.Method method, String reference,
                                           BigDecimal amount, UUID receivedBy) {
        ShipmentPayment saved = record(shipment, method, reference, amount,
                method == ShipmentPayment.Method.UPI_QR ? receivedBy : null);
        if (saved.getReceivedByUserId() != null) {
            UUID bookedBy = com.courier.shared.security.SecurityUtils.getCurrentUserId()
                    .orElseThrow(() -> new BusinessRuleException("A QR/UPI booking needs the user who booked it."));
            cashHandovers.recordUpiBooking(new com.courier.modules.finance.application.CashHandoverService.UpiBookingCommand(
                    shipment.getBookingBranchId(), bookedBy, saved.getReceivedByUserId(), saved.getAmount(),
                    shipment.getShipmentNumber()));
        }
        return saved;
    }

    private ShipmentPayment record(Shipment shipment, ShipmentPayment.Method method, String reference,
                                   BigDecimal amount, UUID receivedBy) {
        ShipmentPayment p = new ShipmentPayment();
        p.setShipmentId(shipment.getId());
        p.setShipmentNumber(shipment.getShipmentNumber());
        p.setBookingBranchId(shipment.getBookingBranchId());
        p.setMethod(method);
        p.setAmount(amount.setScale(2, RoundingMode.HALF_UP));
        if (method == ShipmentPayment.Method.RAZORPAY) {
            p.setStatus(ShipmentPayment.Status.PENDING);
        } else if (receivedBy != null) {
            // QR/UPI into a company admin's account (V235): pending until that admin approves the handover (V236).
            p.setStatus(ShipmentPayment.Status.PENDING);
            String ref = reference == null ? null : reference.trim();
            p.setReference(ref == null || ref.isEmpty() ? null : ref.length() > 100 ? ref.substring(0, 100) : ref);
        } else {
            p.setStatus(ShipmentPayment.Status.PAID);
            p.setPaidAmount(p.getAmount());
            p.setPaidAt(Instant.now());
            p.setReference(cutReference(reference));
        }
        p.setReceivedByUserId(receivedBy);
        return repository.save(p);
    }

    /** The booking never debited the branch wallet: paid by Razorpay, or by QR/UPI into a company admin's account (V235). */
    @Transactional(readOnly = true)
    public boolean walletUntouched(UUID shipmentId, UUID companyId) {
        return repository.findByShipmentWithinCompany(shipmentId, companyId)
                .map(p -> p.getMethod() == ShipmentPayment.Method.RAZORPAY || p.getReceivedByUserId() != null).orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean paidByRazorpay(UUID shipmentId, UUID companyId) {
        return repository.findByShipmentWithinCompany(shipmentId, companyId)
                .map(p -> p.getMethod() == ShipmentPayment.Method.RAZORPAY).orElse(false);
    }

    /** The payment as recorded, without asking Razorpay. */
    @Transactional(readOnly = true)
    public Optional<ShipmentPayment> find(UUID shipmentId, UUID companyId) {
        return repository.findByShipmentWithinCompany(shipmentId, companyId);
    }

    /** The payment before an edit changes anything: a pending Razorpay one is checked first, so money that came in is seen. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ShipmentPayment> findForEdit(UUID shipmentId, UUID companyId) {
        Optional<ShipmentPayment> found = repository.findByShipmentWithinCompany(shipmentId, companyId);
        found.ifPresent(p -> refresh(p, companyId));
        return found;
    }

    /**
     * Brings the payment record in line with an edited shipment. {@code method} null: no longer paid at the counter, the
     * record goes. Money Razorpay already received stays as received; only the shipment's number and branch follow.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyEdit(Shipment shipment, ShipmentPayment p, ShipmentPayment.Method method, String reference, BigDecimal amount) {
        if (p.getMethod() == ShipmentPayment.Method.RAZORPAY && p.isPaid()) {
            p.setShipmentNumber(shipment.getShipmentNumber());
            p.setBookingBranchId(shipment.getBookingBranchId());
            repository.save(p);
            return;
        }
        BigDecimal due = amount.setScale(2, RoundingMode.HALF_UP);
        boolean sameDue = p.getMethod() == method && p.getAmount() != null && p.getAmount().compareTo(due) == 0;
        if (p.getMethod() == ShipmentPayment.Method.RAZORPAY && !sameDue) {
            // The QR or order was opened for the old amount.
            if (p.getGatewayQrId() != null) {
                gatewayResolver.resolve(p.getCompanyId()).closeQr(p.getGatewayQrId());
            }
            p.setGatewayQrId(null);
            p.setQrImageUrl(null);
            p.setQrCloseBy(null);
            p.setGatewayOrderId(null);
        }
        if (method == null) {
            repository.delete(p);
            return;
        }
        p.setShipmentNumber(shipment.getShipmentNumber());
        p.setBookingBranchId(shipment.getBookingBranchId());
        p.setAmount(due);
        if (method == ShipmentPayment.Method.RAZORPAY) {
            if (p.getMethod() != method) {
                p.setPaidAt(null);
            }
            p.setStatus(ShipmentPayment.Status.PENDING);
            p.setPaidAmount(null);
            p.setReference(null);
        } else if (method == ShipmentPayment.Method.UPI_QR && p.getReceivedByUserId() != null && !p.isPaid()) {
            // QR/UPI into a company admin (V235): still pending until that admin approves its handover entry (V236).
            p.setReference(cutReference(reference));
        } else {
            if (p.getPaidAt() == null) {
                p.setPaidAt(Instant.now());
            }
            p.setStatus(ShipmentPayment.Status.PAID);
            p.setPaidAmount(due);
            p.setReference(cutReference(reference));
        }
        p.setMethod(method);
        repository.save(p);
    }

    private static String cutReference(String reference) {
        String ref = reference == null ? null : reference.trim();
        return ref == null || ref.isEmpty() ? null : ref.length() > 100 ? ref.substring(0, 100) : ref;
    }

    /** The shipment's payment, refreshed from Razorpay while pending. Empty for a booking with no record. */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public Optional<ShipmentPayment> status(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Optional<ShipmentPayment> found = repository.findByShipmentWithinCompany(shipmentId, companyId);
        found.ifPresent(p -> {
            requireBranchAccess(p);
            refresh(p, companyId);
        });
        return found;
    }

    /**
     * The QR to show: the open one while it can still be paid, else a new single-use QR for the shipment's amount.
     */
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')" + OpsMenuAccess.BOOK)
    public ShipmentPayment openQr(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        ShipmentPayment p = repository.findByShipmentWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new BusinessRuleException("This shipment was not booked for a Razorpay payment."));
        requireBranchAccess(p);
        if (p.getMethod() != ShipmentPayment.Method.RAZORPAY) {
            throw new BusinessRuleException("Shipment %s was paid by %s.".formatted(p.getShipmentNumber(),
                    p.getMethod() == ShipmentPayment.Method.CASH ? "cash" : "UPI QR"));
        }
        refresh(p, companyId);
        if (p.isPaid()) {
            return p;
        }
        Shipment shipment = shipmentRepository.findById(shipmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        if (shipment.getStatus() != null && "CANCELLED".equals(shipment.getStatus().name())) {
            throw new BusinessRuleException("Shipment %s is cancelled.".formatted(p.getShipmentNumber()));
        }
        Instant now = Instant.now();
        if (p.getGatewayQrId() != null && p.getQrCloseBy() != null && p.getQrCloseBy().isAfter(now.plusSeconds(60))) {
            return p;
        }
        PaymentGatewayPort gateway = gatewayResolver.resolve(companyId);
        if (p.getGatewayQrId() != null) {
            gateway.closeQr(p.getGatewayQrId());
        }
        PaymentGatewayPort.GatewayQr qr = gateway.createQr(p.getAmount(), "Shipment " + p.getShipmentNumber(),
                "Courier freight for shipment " + p.getShipmentNumber(), now.plus(QR_LIFETIME),
                Map.of("company", companyId.toString(), "shipmentPayment", p.getId().toString(),
                        "shipmentNumber", p.getShipmentNumber()));
        p.setGatewayQrId(qr.qrId());
        p.setQrImageUrl(qr.imageUrl());
        p.setQrCloseBy(qr.closeBy());
        log.info("Razorpay QR {} opened for shipment {} ({})", qr.qrId(), p.getShipmentNumber(), p.getAmount());
        return repository.save(p);
    }

    /** What the browser needs to open Razorpay Checkout for a shipment's payment. */
    public record CheckoutOrder(String orderId, long amountMinor, String currency, String publicKey,
                                String shipmentNumber, ShipmentPayment payment) {
    }

    /**
     * The Razorpay order to pay through Razorpay Checkout (the wallet recharge popup: UPI QR, UPI apps, cards,
     * netbanking). Opened once for the shipment's amount and reused while unpaid, so a payment made to an earlier
     * attempt is still found. Already paid: {@code orderId} is null and {@code payment} says PAID.
     */
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')" + OpsMenuAccess.BOOK)
    public CheckoutOrder openOrder(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        ShipmentPayment p = requireRazorpayPayment(shipmentId, companyId);
        refresh(p, companyId);
        PaymentGatewayPort gateway = gatewayResolver.resolve(companyId);
        if (p.isPaid()) {
            return new CheckoutOrder(null, 0, "INR", null, p.getShipmentNumber(), p);
        }
        requireNotCancelled(shipmentId, p);
        if (p.getGatewayOrderId() == null) {
            PaymentGatewayPort.GatewayOrder order = gateway.createOrder(p.getAmount(), "INR", p.getShipmentNumber(),
                    Map.of("company", companyId.toString(), "shipmentPaymentId", p.getId().toString(),
                            "shipmentNumber", p.getShipmentNumber()));
            p.setGatewayOrderId(order.orderId());
            repository.save(p);
            log.info("Razorpay order {} opened for shipment {} ({})", order.orderId(), p.getShipmentNumber(), p.getAmount());
            return new CheckoutOrder(order.orderId(), order.amountMinor(), order.currency(), order.publicKey(),
                    p.getShipmentNumber(), p);
        }
        return new CheckoutOrder(p.getGatewayOrderId(), toMinor(p.getAmount()), "INR", gateway.publicKey(),
                p.getShipmentNumber(), p);
    }

    /**
     * What Razorpay Checkout handed the browser: the signature is checked, then Razorpay itself is asked for the
     * payment, and the payment turns PAID only for a captured payment of this order covering the amount.
     */
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')" + OpsMenuAccess.BOOK)
    public ShipmentPayment confirmCheckout(UUID shipmentId, String orderId, String paymentId, String signature) {
        UUID companyId = CompanyContext.requireCompanyId();
        ShipmentPayment p = requireRazorpayPayment(shipmentId, companyId);
        if (p.isPaid()) {
            return p;
        }
        if (p.getGatewayOrderId() == null || !p.getGatewayOrderId().equals(orderId)) {
            throw new BusinessRuleException("This Razorpay payment is not for shipment %s.".formatted(p.getShipmentNumber()));
        }
        PaymentGatewayPort gateway = gatewayResolver.resolve(companyId);
        gateway.verifyPayment(new PaymentGatewayPort.PaymentConfirmation(orderId, paymentId, signature));
        PaymentGatewayPort.GatewayPayment paid = gateway.fetchPayment(paymentId);
        if (!orderId.equals(paid.orderId())) {
            throw new BusinessRuleException("This Razorpay payment is not for shipment %s.".formatted(p.getShipmentNumber()));
        }
        if (paid.captured() && paid.amount().compareTo(p.getAmount()) >= 0) {
            markPaid(p, paid.amount(), paid.paymentId());
        }
        return p;
    }

    /** {@code payment.captured} on a shipment's order: re-checks the order with Razorpay itself before marking PAID. */
    @org.springframework.context.event.EventListener
    @Transactional
    public void on(com.courier.modules.finance.application.payment.RazorpayOrderPaid event) {
        repository.findFirstByGatewayOrderId(event.orderId()).ifPresentOrElse(
                p -> CompanyContext.runAs(p.getCompanyId(), () -> refresh(p, p.getCompanyId())),
                () -> log.debug("Razorpay order {} is not a shipment payment; ignored", event.orderId()));
    }

    /** {@code qr_code.credited}: re-checks the QR's payments with Razorpay itself before marking PAID. */
    @org.springframework.context.event.EventListener
    @Transactional
    public void on(com.courier.modules.finance.application.payment.RazorpayQrCredited event) {
        settleFromWebhook(event.qrId());
    }

    @Transactional
    public void settleFromWebhook(String qrId) {
        repository.findFirstByGatewayQrId(qrId).ifPresentOrElse(
                p -> CompanyContext.runAs(p.getCompanyId(), () -> refresh(p, p.getCompanyId())),
                () -> {
                    if (!deliveryCollections.settleFromWebhook(qrId)) {
                        log.debug("Razorpay QR {} is not a shipment payment or a delivery collection; ignored", qrId);
                    }
                });
    }

    /** Payments for the list: PENDING ones are those still to follow up. A branch user sees their branch only. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Page<ShipmentPayment> search(ShipmentPayment.Status status, UUID branchId, Pageable pageable) {
        UUID companyId = CompanyContext.requireCompanyId();
        UUID scoped = isAdmin() && branchId == null ? null : walletService.getForBranch(branchId).getBranchId();
        return repository.search(companyId, status, scoped, pageable);
    }

    /** When the shipment is cancelled while its Razorpay payment is pending, the QR is closed. */
    @Transactional
    public void onShipmentCancelled(UUID shipmentId, UUID companyId) {
        repository.findByShipmentWithinCompany(shipmentId, companyId)
                .filter(p -> !p.isPaid() && p.getGatewayQrId() != null)
                .ifPresent(p -> {
                    gatewayResolver.resolve(companyId).closeQr(p.getGatewayQrId());
                    p.setQrCloseBy(Instant.now());
                    repository.save(p);
                });
    }

    // ------------------------------------------------------------------ internals

    private void refresh(ShipmentPayment p, UUID companyId) {
        if (p.isPaid() || p.getMethod() != ShipmentPayment.Method.RAZORPAY) {
            return;
        }
        if (p.getGatewayOrderId() != null && refreshOrder(p, companyId)) {
            return;
        }
        if (p.getGatewayQrId() == null) {
            return;
        }
        List<PaymentGatewayPort.GatewayPayment> payments;
        try {
            payments = gatewayResolver.resolve(companyId).fetchQrPayments(p.getGatewayQrId());
        } catch (BusinessRuleException e) {
            log.warn("Could not ask Razorpay about QR {} of shipment {}: {}", p.getGatewayQrId(),
                    p.getShipmentNumber(), e.getMessage());
            return;
        }
        List<PaymentGatewayPort.GatewayPayment> captured = payments.stream()
                .filter(PaymentGatewayPort.GatewayPayment::captured).toList();
        BigDecimal received = captured.stream().map(PaymentGatewayPort.GatewayPayment::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (captured.isEmpty() || received.compareTo(p.getAmount()) < 0) {
            return;
        }
        markPaid(p, received, captured.get(0).paymentId());
    }

    /** The order's captured payments, as Razorpay reports them. True once the payment is PAID. */
    private boolean refreshOrder(ShipmentPayment p, UUID companyId) {
        PaymentGatewayPort gateway = gatewayResolver.resolve(companyId);
        try {
            BigDecimal received = BigDecimal.ZERO;
            String firstId = null;
            for (PaymentGatewayPort.OrderPayment op : gateway.fetchOrderPayments(p.getGatewayOrderId())) {
                if (!op.captured()) {
                    continue;
                }
                PaymentGatewayPort.GatewayPayment paid = gateway.fetchPayment(op.paymentId());
                if (paid.captured() && p.getGatewayOrderId().equals(paid.orderId())) {
                    received = received.add(paid.amount());
                    firstId = firstId == null ? paid.paymentId() : firstId;
                }
            }
            if (firstId == null || received.compareTo(p.getAmount()) < 0) {
                return false;
            }
            markPaid(p, received, firstId);
            return true;
        } catch (BusinessRuleException e) {
            log.warn("Could not ask Razorpay about order {} of shipment {}: {}", p.getGatewayOrderId(),
                    p.getShipmentNumber(), e.getMessage());
            return false;
        }
    }

    private void markPaid(ShipmentPayment p, BigDecimal received, String paymentId) {
        p.setStatus(ShipmentPayment.Status.PAID);
        p.setPaidAmount(received);
        p.setPaidAt(Instant.now());
        p.setGatewayPaymentId(paymentId);
        p.setReference(paymentId);
        repository.save(p);
        log.info("Shipment {} paid by Razorpay: {} ({})", p.getShipmentNumber(), received, p.getGatewayPaymentId());
        auditService.record(AuditAction.SHIPMENT_PAYMENT_RECEIVED, ENTITY, p.getId(),
                Map.of("shipmentNumber", p.getShipmentNumber(), "amount", received.toPlainString(),
                        "paymentId", p.getGatewayPaymentId()));
    }

    private ShipmentPayment requireRazorpayPayment(UUID shipmentId, UUID companyId) {
        ShipmentPayment p = repository.findByShipmentWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new BusinessRuleException("This shipment was not booked for a Razorpay payment."));
        requireBranchAccess(p);
        if (p.getMethod() != ShipmentPayment.Method.RAZORPAY) {
            throw new BusinessRuleException("Shipment %s was paid by %s.".formatted(p.getShipmentNumber(),
                    p.getMethod() == ShipmentPayment.Method.CASH ? "cash" : "UPI QR"));
        }
        return p;
    }

    private void requireNotCancelled(UUID shipmentId, ShipmentPayment p) {
        Shipment shipment = shipmentRepository.findById(shipmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        if (shipment.getStatus() != null && "CANCELLED".equals(shipment.getStatus().name())) {
            throw new BusinessRuleException("Shipment %s is cancelled.".formatted(p.getShipmentNumber()));
        }
    }

    private static long toMinor(BigDecimal amount) {
        return amount.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** A branch user may only see their own branch's payments (the wallet lookup enforces that). */
    private void requireBranchAccess(ShipmentPayment p) {
        walletService.getForBranch(p.getBookingBranchId());
    }

    private static boolean isAdmin() {
        return com.courier.shared.security.SecurityUtils.getCurrentUser()
                .map(u -> u.hasRole(com.courier.shared.security.Roles.COMPANY_ADMIN) || u.isSuperAdmin())
                .orElse(false);
    }
}
