package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryCollection;
import com.courier.modules.shipment.domain.DeliveryCollectionRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliveryCollectionServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final UUID MODE = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    private final DeliveryCollectionRepository repository = mock(DeliveryCollectionRepository.class);
    private final ShipmentRepository shipmentRepository = mock(ShipmentRepository.class);
    private final ShipmentChargeRepository chargeRepository = mock(ShipmentChargeRepository.class);
    private final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    private final PaymentModeService paymentModes = mock(PaymentModeService.class);
    private final CompanyPaymentGatewayResolver resolver = mock(CompanyPaymentGatewayResolver.class);
    private final PaymentGatewayPort gateway = mock(PaymentGatewayPort.class);
    private final WalletService walletService = mock(WalletService.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AtomicReference<DeliveryCollection> stored = new AtomicReference<>();
    private DeliveryCollectionService service;

    @BeforeEach
    void setUp() {
        service = new DeliveryCollectionService(repository, shipmentRepository, chargeRepository, assignments,
                paymentModes, resolver, walletService, auditService);
        CompanyContext.setCompanyId(COMPANY);
        when(resolver.resolve(COMPANY)).thenReturn(gateway);
        when(gateway.name()).thenReturn("RAZORPAY");
        DeliveryAssignment run = mock(DeliveryAssignment.class);
        when(run.getDeliveryBranchId()).thenReturn(BRANCH);
        when(assignments.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(run));
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenAnswer(i -> Optional.ofNullable(stored.get()));
        when(repository.save(any(DeliveryCollection.class))).thenAnswer(i -> {
            stored.set(i.getArgument(0));
            return i.getArgument(0);
        });
        var principal = new com.courier.shared.security.AuthenticatedUser(
                UUID.randomUUID(), COMPANY, "m@test", java.util.Set.of("BRANCH_MANAGER"), "jti");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private void shipment(PaymentMode mode, BigDecimal cod, String net) {
        Shipment s = new Shipment();
        s.setId(SHIPMENT);
        s.setPaymentModeId(MODE);
        s.setCodAmount(cod);
        s.setShipmentNumber("SHP-1");
        s.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(s));
        when(shipmentRepository.findByIdWithinCompanyForUpdate(SHIPMENT, COMPANY)).thenReturn(Optional.of(s));
        when(paymentModes.getById(MODE)).thenReturn(mode);
        ShipmentCharge c = new ShipmentCharge();
        c.setShipmentId(SHIPMENT);
        c.setNetAmount(new BigDecimal(net));
        when(chargeRepository.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(c));
    }

    private static PaymentMode mode(boolean toPay, boolean cod, boolean paid) {
        PaymentMode m = new PaymentMode();
        m.setCollectAtDelivery(toPay);
        m.setCashOnDelivery(cod);
        m.setCollectAtBooking(paid);
        return m;
    }

    @Test
    @DisplayName("a To-Pay shipment collects its net charge")
    void toPayAmountIsNetCharge() {
        shipment(mode(true, false, false), null, "420.00");
        var view = service.view(SHIPMENT);
        assertThat(view.amount()).isEqualByComparingTo("420.00");
        assertThat(view.kind()).isEqualTo("TO_PAY");
    }

    @Test
    @DisplayName("a portal COD shipment collects its COD amount, not the freight")
    void portalCodAmountIsCodAmount() {
        shipment(mode(false, true, false), new BigDecimal("3500"), "420.00");
        var view = service.view(SHIPMENT);
        assertThat(view.amount()).isEqualByComparingTo("3500");
        assertThat(view.kind()).isEqualTo("COD");
    }

    @Test
    @DisplayName("a COD shipment with no COD amount collects its net charge")
    void codWithoutAmountIsNetCharge() {
        shipment(mode(false, true, false), null, "420.00");
        assertThat(service.view(SHIPMENT).amount()).isEqualByComparingTo("420.00");
    }

    @Test
    @DisplayName("a prepaid shipment has nothing to collect")
    void prepaidHasNothingToCollect() {
        shipment(mode(false, false, true), null, "420.00");
        var view = service.view(SHIPMENT);
        assertThat(view.amount()).isEqualByComparingTo("0");
        assertThat(view.kind()).isEqualTo("NONE");
    }

    @Test
    @DisplayName("Online is unavailable when the company has no Razorpay keys")
    void onlineUnavailableWithoutRazorpay() {
        when(gateway.name()).thenReturn("NONE");
        shipment(mode(true, false, false), null, "420.00");
        assertThat(service.view(SHIPMENT).onlineAvailable()).isFalse();
    }

    @Test
    @DisplayName("Online is available with Razorpay keys")
    void onlineAvailableWithRazorpay() {
        shipment(mode(true, false, false), null, "420.00");
        assertThat(service.view(SHIPMENT).onlineAvailable()).isTrue();
    }

    private void principal(String role, UUID userId) {
        var p = new com.courier.shared.security.AuthenticatedUser(userId, COMPANY, "u@test", java.util.Set.of(role), "jti");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private void assignedTo(UUID rider) {
        DeliveryAssignment run = mock(DeliveryAssignment.class);
        when(run.getDeliveryBranchId()).thenReturn(BRANCH);
        when(run.getDeliveryUserId()).thenReturn(rider);
        when(assignments.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(run));
    }

    @Test
    @DisplayName("the shipment's own delivery person may view it, without the branch wallet lookup")
    void ownRiderAllowed() {
        UUID rider = UUID.randomUUID();
        principal("DELIVERY_PERSON", rider);
        assignedTo(rider);
        shipment(mode(true, false, false), null, "420.00");
        assertThat(service.view(SHIPMENT).amount()).isEqualByComparingTo("420.00");
        org.mockito.Mockito.verifyNoInteractions(walletService);
    }

    @Test
    @DisplayName("another delivery person gets Shipment not found")
    void otherRiderRefused() {
        principal("DELIVERY_PERSON", UUID.randomUUID());
        assignedTo(UUID.randomUUID());
        shipment(mode(true, false, false), null, "420.00");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.view(SHIPMENT))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        org.mockito.Mockito.verifyNoInteractions(walletService);
    }

    @Test
    @DisplayName("a shipment with no delivery run is not found")
    void noAssignmentRefused() {
        shipment(mode(true, false, false), null, "420.00");
        when(assignments.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.view(SHIPMENT))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("branch staff are checked against the delivery branch, and a refusal there stops the view")
    void staffGoesThroughBranchCheck() {
        shipment(mode(true, false, false), null, "420.00");
        service.view(SHIPMENT);
        org.mockito.Mockito.verify(walletService).getForBranch(BRANCH);

        when(walletService.getForBranch(BRANCH)).thenThrow(new com.courier.shared.exception.ResourceNotFoundException("Wallet", BRANCH));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.view(SHIPMENT))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------ Razorpay QR at delivery

    private static PaymentGatewayPort.GatewayQr qr(String id, long minor) {
        return new PaymentGatewayPort.GatewayQr("RAZORPAY", id, "https://rzp.io/i/" + id, minor,
                Instant.now().plusSeconds(1800));
    }

    private static PaymentGatewayPort.GatewayPayment paid(String id, String amount, boolean captured) {
        return new PaymentGatewayPort.GatewayPayment("RAZORPAY", id, null, new BigDecimal(amount), "INR", captured);
    }

    private void createQrReturns(String amount, PaymentGatewayPort.GatewayQr qr) {
        when(gateway.createQr(eq(new BigDecimal(amount)), anyString(), anyString(), any(), anyMap())).thenReturn(qr);
    }

    private void toPayOutForDelivery(String net) {
        shipment(mode(true, false, false), null, net);
    }

    private void charges(String net) {
        ShipmentCharge c = new ShipmentCharge();
        c.setShipmentId(SHIPMENT);
        c.setNetAmount(new BigDecimal(net));
        when(chargeRepository.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(c));
    }

    @Test
    @DisplayName("opening the QR creates a single-use Razorpay QR for the amount to collect")
    void openQrCreatesSingleUseQrForAmount() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));

        DeliveryCollection c = service.openQr(SHIPMENT);

        org.mockito.ArgumentCaptor<Instant> closeBy = org.mockito.ArgumentCaptor.forClass(Instant.class);
        org.mockito.ArgumentCaptor<java.util.Map<String, String>> notes = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        verify(gateway).createQr(eq(new BigDecimal("420.00")), anyString(), anyString(), closeBy.capture(), notes.capture());
        assertThat(closeBy.getValue()).isBetween(Instant.now().plusSeconds(29 * 60), Instant.now().plusSeconds(31 * 60));
        assertThat(notes.getValue()).containsEntry("company", COMPANY.toString())
                .containsKey("deliveryCollection").containsEntry("shipmentNumber", "SHP-1");
        assertThat(c.getMethod()).isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);
        assertThat(c.getAmount()).isEqualByComparingTo("420.00");
        assertThat(c.getQrImageUrl()).isEqualTo("https://rzp.io/i/qr_1");
        assertThat(c.getGatewayQrId()).isEqualTo("qr_1");
        assertThat(c.getShipmentId()).isEqualTo(SHIPMENT);
        assertThat(c.getBranchId()).isEqualTo(BRANCH);
    }

    @Test
    @DisplayName("asking twice returns the same open QR")
    void openQrTwiceReturnsSameOpenQr() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));

        DeliveryCollection first = service.openQr(SHIPMENT);
        DeliveryCollection second = service.openQr(SHIPMENT);

        assertThat(second.getGatewayQrId()).isEqualTo("qr_1").isEqualTo(first.getGatewayQrId());
        verify(gateway, times(1)).createQr(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("Online is refused when the shipment is not out for delivery, or nothing is due, or no Razorpay keys")
    void openQrRefusals() {
        toPayOutForDelivery("420.00");
        shipmentRepository.findByIdWithinCompanyForUpdate(SHIPMENT, COMPANY).get().setStatus(ShipmentStatus.DELIVERED);
        assertThatThrownBy(() -> service.openQr(SHIPMENT)).isInstanceOf(BusinessRuleException.class);

        shipmentRepository.findByIdWithinCompanyForUpdate(SHIPMENT, COMPANY).get().setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        charges("0.00");
        assertThatThrownBy(() -> service.openQr(SHIPMENT)).isInstanceOf(BusinessRuleException.class);

        charges("420.00");
        when(gateway.name()).thenReturn("NONE");
        assertThatThrownBy(() -> service.openQr(SHIPMENT)).isInstanceOf(BusinessRuleException.class);
        verify(gateway, never()).createQr(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("captured payments covering the amount turn the collection PAID")
    void statusTurnsPaidOnCapturedFullAmount() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));

        DeliveryCollection c = service.status(SHIPMENT).orElseThrow();

        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(c.getGatewayPaymentId()).isEqualTo("pay_1");
        assertThat(c.getPaidAmount()).isEqualByComparingTo("420.00");
        assertThat(c.getPaidAt()).isNotNull();
        verify(auditService).record(eq(AuditAction.DELIVERY_PAYMENT_RECEIVED), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("an underpayment or an uncaptured payment never turns PAID")
    void underpaymentStaysPending() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);

        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "400.00", true)));
        assertThat(service.status(SHIPMENT).orElseThrow().getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);

        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_2", "420.00", false)));
        assertThat(service.status(SHIPMENT).orElseThrow().getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);
        verify(auditService, never()).record(eq(AuditAction.DELIVERY_PAYMENT_RECEIVED), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("a payment on a QR that was replaced still settles the collection")
    void paymentOnReplacedQrStillSettles() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        DeliveryCollection c = service.openQr(SHIPMENT);
        c.setQrCloseBy(Instant.now().minusSeconds(5));
        createQrReturns("420.00", qr("qr_2", 42000));

        service.openQr(SHIPMENT);
        assertThat(c.getGatewayQrId()).isEqualTo("qr_2");
        assertThat(c.getPreviousQrIds()).contains("qr_1");
        verify(gateway).closeQr("qr_1");

        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_old", "420.00", true)));
        when(gateway.fetchQrPayments("qr_2")).thenReturn(List.of());
        assertThat(service.status(SHIPMENT).orElseThrow().getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(c.getGatewayPaymentId()).isEqualTo("pay_old");
    }

    @Test
    @DisplayName("charges changed after the QR was opened: the QR is closed and reopened for the new amount")
    void amountChangedReopensQr() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        charges("450.00");
        createQrReturns("450.00", qr("qr_2", 45000));
        when(gateway.fetchQrPayments(anyString())).thenReturn(List.of());

        DeliveryCollection c = service.status(SHIPMENT).orElseThrow();

        verify(gateway).closeQr("qr_1");
        assertThat(c.getGatewayQrId()).isEqualTo("qr_2");
        assertThat(c.getAmount()).isEqualByComparingTo("450.00");
        assertThat(c.getPreviousQrIds()).contains("qr_1");
        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);
    }

    @Test
    @DisplayName("a paid collection is returned as it is: no new QR")
    void openQrOnPaidReturnsRow() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));
        service.status(SHIPMENT);

        DeliveryCollection c = service.openQr(SHIPMENT);

        assertThat(c.isPaid()).isTrue();
        verify(gateway, times(1)).createQr(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("the webhook falls through from shipment payments to a delivery QR and re-checks with Razorpay")
    void webhookSettlesDeliveryQr() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("q1", 42000));
        DeliveryCollection c = service.openQr(SHIPMENT);
        c.setCompanyId(COMPANY); // stamped by CompanyEntityListener when the row is persisted
        when(repository.findFirstByGatewayQrId("q1")).thenReturn(Optional.of(c));
        when(gateway.fetchQrPayments("q1")).thenReturn(List.of(paid("pay_1", "420.00", true)));
        com.courier.modules.shipment.domain.ShipmentPaymentRepository paymentRepo =
                mock(com.courier.modules.shipment.domain.ShipmentPaymentRepository.class);
        when(paymentRepo.findFirstByGatewayQrId("q1")).thenReturn(Optional.empty());
        var shipmentPayments = new ShipmentPaymentService(paymentRepo, shipmentRepository, resolver, walletService,
                auditService, mock(com.courier.modules.finance.application.CashHandoverService.class), service);
        CompanyContext.clear();

        shipmentPayments.settleFromWebhook("q1");

        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(service.settleFromWebhook("unknown")).isFalse();
    }

    private DeliveryCollection openedFor420ThenPaidAndChargesRoseTo450() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        DeliveryCollection c = service.openQr(SHIPMENT);
        c.setCompanyId(COMPANY); // stamped by CompanyEntityListener when the row is persisted
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));
        charges("450.00");
        createQrReturns("30.00", qr("qr_2", 3000));
        return c;
    }

    @Test
    @DisplayName("the old QR paid in full after the charges rose stays pending, and the new QR is for the difference")
    void paidOldQrAfterAmountRoseStaysPending() {
        DeliveryCollection c = openedFor420ThenPaidAndChargesRoseTo450();

        DeliveryCollection after = service.status(SHIPMENT).orElseThrow();

        assertThat(after.getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);
        assertThat(after.getAmount()).isEqualByComparingTo("450.00");
        assertThat(after.getGatewayQrId()).isEqualTo("qr_2");
        verify(gateway).createQr(eq(new BigDecimal("30.00")), anyString(), anyString(), any(), anyMap());
        assertThat(c.getPreviousQrIds()).contains("qr_1");
    }

    @Test
    @DisplayName("the top-up QR paid completes the payment at the full amount")
    void topUpQrCompletesPayment() {
        DeliveryCollection c = openedFor420ThenPaidAndChargesRoseTo450();
        service.status(SHIPMENT);
        when(gateway.fetchQrPayments("qr_2")).thenReturn(List.of(paid("pay_2", "30.00", true)));

        DeliveryCollection after = service.status(SHIPMENT).orElseThrow();

        assertThat(after.getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(after.getPaidAmount()).isEqualByComparingTo("450.00");
        assertThat(c.getGatewayPaymentId()).isIn("pay_1", "pay_2");
    }

    @Test
    @DisplayName("the webhook weighs payments against what is due now, not the amount the QR was opened for")
    void webhookSettlesAgainstCurrentDue() {
        DeliveryCollection c = openedFor420ThenPaidAndChargesRoseTo450();
        when(repository.findFirstByGatewayQrId("qr_1")).thenReturn(Optional.of(c));
        CompanyContext.clear();

        assertThat(service.settleFromWebhook("qr_1")).isTrue();

        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);
        verify(auditService, never()).record(eq(AuditAction.DELIVERY_PAYMENT_RECEIVED), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("a replaced QR id is found through previous_qr_ids with LIKE wildcards escaped")
    void likeWildcardsAreEscaped() {
        assertThat(DeliveryCollectionRepository.escapeLike("qr_AB%C!")).isEqualTo("qr!_AB!%C!!");
    }
    // ------------------------------------------------------------------ settle at deliver

    private static final String NOT_RECEIVED = "Payment not received yet. Wait for the customer's payment or take cash.";

    private Shipment currentShipment() {
        return shipmentRepository.findByIdWithinCompany(SHIPMENT, COMPANY).orElseThrow();
    }

    private PaymentMode toPay() {
        return mode(true, false, false);
    }

    @Test
    @DisplayName("nothing to collect: nothing recorded")
    void settleNothingToCollect() {
        shipment(mode(false, false, true), null, "420.00");

        assertThat(service.settleAtDelivery(currentShipment(), mode(false, false, true), null)).isNull();

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("no mode sent on a To-Pay shipment is cash: row CASH / PAID for the amount")
    void settleMissingModeIsCash() {
        toPayOutForDelivery("420.00");

        assertThat(service.settleAtDelivery(currentShipment(), toPay(), null)).isEqualTo(DeliveryCollection.Method.CASH);

        DeliveryCollection c = stored.get();
        assertThat(c.getMethod()).isEqualTo(DeliveryCollection.Method.CASH);
        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(c.getAmount()).isEqualByComparingTo("420.00");
        assertThat(c.getPaidAmount()).isEqualByComparingTo("420.00");
        assertThat(c.getPaidAt()).isNotNull();
        assertThat(c.getBranchId()).isEqualTo(BRANCH);
    }

    @Test
    @DisplayName("cash over an unpaid QR closes the QR first")
    void settleCashClosesOpenQr() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of());

        assertThat(service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.CASH))
                .isEqualTo(DeliveryCollection.Method.CASH);

        verify(gateway).closeQr("qr_1");
        DeliveryCollection c = stored.get();
        assertThat(c.getMethod()).isEqualTo(DeliveryCollection.Method.CASH);
        assertThat(c.getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(c.getGatewayQrId()).isNull();
        assertThat(c.getPreviousQrIds()).contains("qr_1");
    }

    @Test
    @DisplayName("Online asked but the QR is not paid: refused with the exact message")
    void settleOnlineRefusedWhenNotPaid() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "400.00", true)));

        assertThatThrownBy(() -> service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.ONLINE))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);
        assertThat(stored.get().getStatus()).isEqualTo(DeliveryCollection.Status.PENDING);
    }

    @Test
    @DisplayName("Online asked with no QR ever opened: refused")
    void settleOnlineRefusedWithoutRow() {
        toPayOutForDelivery("420.00");

        assertThatThrownBy(() -> service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.ONLINE))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("captured payment found at deliver time settles the row and records Online")
    void settleOnlineSettlesFromRazorpay() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));

        assertThat(service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.ONLINE))
                .isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(stored.get().getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(stored.get().getGatewayPaymentId()).isEqualTo("pay_1");
    }

    @Test
    @DisplayName("a row paid online wins over a missing or Cash mode")
    void settlePaidOnlineRowWinsOverMissingMode() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));
        service.status(SHIPMENT);

        assertThat(service.settleAtDelivery(currentShipment(), toPay(), null)).isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.CASH))
                .isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(stored.get().getMethod()).isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(stored.get().getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        verify(gateway, never()).closeQr(anyString());
        verify(auditService, times(1)).record(eq(AuditAction.DELIVERY_PAYMENT_RECEIVED), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("a paid-online row whose due later rose refuses Online, Cash and no mode alike")
    void settlePaidOnlineButDueRoseRefusesAll() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));
        service.status(SHIPMENT);
        charges("450.00");

        for (DeliveryCollection.Method requested : new DeliveryCollection.Method[]{null, DeliveryCollection.Method.CASH,
                DeliveryCollection.Method.ONLINE}) {
            assertThatThrownBy(() -> service.settleAtDelivery(currentShipment(), toPay(), requested))
                    .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);
        }
        assertThat(stored.get().getMethod()).isEqualTo(DeliveryCollection.Method.ONLINE);
    }

    @Test
    @DisplayName("money already captured online but short of the due: Cash is refused, never recorded over it")
    void settlePartlyPaidOnlineRefusesCash() {
        DeliveryCollection c = openedFor420ThenPaidAndChargesRoseTo450();
        service.status(SHIPMENT);
        when(gateway.fetchQrPayments("qr_2")).thenReturn(List.of());

        assertThatThrownBy(() -> service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.CASH))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);
        assertThat(c.getMethod()).isEqualTo(DeliveryCollection.Method.ONLINE);
    }

    @Test
    @DisplayName("Razorpay unreachable at deliver: Online refused unless the row is already paid and covers the due")
    void settleRazorpayDown() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenThrow(new BusinessRuleException("razorpay down"));

        assertThatThrownBy(() -> service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.ONLINE))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);

        DeliveryCollection c = stored.get();
        c.setStatus(DeliveryCollection.Status.PAID);
        c.setPaidAmount(new BigDecimal("420.00"));
        c.setGatewayPaymentId("pay_1");
        assertThat(service.settleAtDelivery(currentShipment(), toPay(), DeliveryCollection.Method.ONLINE))
                .isEqualTo(DeliveryCollection.Method.ONLINE);

        charges("450.00");
        assertThatThrownBy(() -> service.settleAtDelivery(currentShipment(), toPay(), null))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);
    }

    @Test
    @DisplayName("a row paid online carries to the next attempt, by any delivery person")
    void paidRowCarriesToNextAttempt() {
        toPayOutForDelivery("420.00");
        createQrReturns("420.00", qr("qr_1", 42000));
        service.openQr(SHIPMENT);
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(paid("pay_1", "420.00", true)));
        service.status(SHIPMENT);

        Shipment s = currentShipment();
        s.setStatus(ShipmentStatus.IN_SCAN);
        s.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        UUID otherRider = UUID.randomUUID();
        principal("DELIVERY_PERSON", otherRider);
        assignedTo(otherRider);

        var view = service.view(SHIPMENT);
        assertThat(view.collection().getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
        assertThat(view.collection().getMethod()).isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(com.courier.modules.shipment.api.dto.DeliveryCollectionResponse.of(view).status()).isEqualTo("PAID");
        assertThat(service.settleAtDelivery(currentShipment(), toPay(), null)).isEqualTo(DeliveryCollection.Method.ONLINE);
        assertThat(stored.get().getStatus()).isEqualTo(DeliveryCollection.Status.PAID);
    }

    private Shipment shipmentWith(UUID id, String number, ShipmentStatus status) {
        Shipment s = new Shipment();
        s.setId(id);
        s.setShipmentNumber(number);
        s.setStatus(status);
        return s;
    }

    private DeliveryCollection paidRow(UUID shipmentId, String number, DeliveryCollection.Method method) {
        DeliveryCollection c = new DeliveryCollection();
        c.setShipmentId(shipmentId);
        c.setShipmentNumber(number);
        c.setMethod(method);
        c.setStatus(DeliveryCollection.Status.PAID);
        c.setAmount(new BigDecimal("420.00"));
        c.setPaidAmount(new BigDecimal("420.00"));
        c.setPaidAt(Instant.parse("2026-12-17T10:00:00Z"));
        c.setGatewayPaymentId("pay_" + number);
        return c;
    }

    @Test
    @DisplayName("online payments whose parcel was not delivered are listed; delivered ones are not")
    void paidNotDeliveredListed() {
        UUID rto = UUID.randomUUID();
        UUID delivered = UUID.randomUUID();
        UUID inScan = UUID.randomUUID();
        when(repository.findPaidOnlineByBranch(COMPANY, null)).thenReturn(List.of(
                paidRow(rto, "SHP-RTO", DeliveryCollection.Method.ONLINE),
                paidRow(delivered, "SHP-DLV", DeliveryCollection.Method.ONLINE),
                paidRow(inScan, "SHP-SCAN", DeliveryCollection.Method.ONLINE)));
        when(shipmentRepository.findAllByCompanyIdAndIdIn(eq(COMPANY), any())).thenReturn(List.of(
                shipmentWith(rto, "SHP-RTO", ShipmentStatus.RETURNED),
                shipmentWith(delivered, "SHP-DLV", ShipmentStatus.DELIVERED),
                shipmentWith(inScan, "SHP-SCAN", ShipmentStatus.IN_SCAN)));
        principal("COMPANY_ADMIN", UUID.randomUUID());

        var rows = service.paidNotDelivered();

        assertThat(rows).extracting(DeliveryCollectionService.PaidNotDelivered::shipmentNumber)
                .containsExactlyInAnyOrder("SHP-RTO", "SHP-SCAN");
        var row = rows.stream().filter(r -> r.shipmentId().equals(rto)).findFirst().orElseThrow();
        assertThat(row.amount()).isEqualByComparingTo("420.00");
        assertThat(row.paymentId()).isEqualTo("pay_SHP-RTO");
        assertThat(row.paidAt()).isEqualTo(Instant.parse("2026-12-17T10:00:00Z"));
        assertThat(row.shipmentStatus()).isEqualTo("RETURNED");
        org.mockito.Mockito.verifyNoInteractions(walletService);
    }

    @Test
    @DisplayName("a branch user sees only their own branch; Cash rows and unpaid rows never appear")
    void paidNotDeliveredIsBranchScoped() {
        com.courier.modules.finance.domain.Wallet wallet = mock(com.courier.modules.finance.domain.Wallet.class);
        when(wallet.getBranchId()).thenReturn(BRANCH);
        when(walletService.getForBranch(null)).thenReturn(wallet);
        when(repository.findPaidOnlineByBranch(COMPANY, BRANCH)).thenReturn(List.of());

        assertThat(service.paidNotDelivered()).isEmpty();
        verify(repository).findPaidOnlineByBranch(COMPANY, BRANCH);
        verify(shipmentRepository, never()).findAllByCompanyIdAndIdIn(any(), any());
    }
}
