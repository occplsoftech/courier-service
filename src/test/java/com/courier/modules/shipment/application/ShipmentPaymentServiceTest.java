package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipmentPaymentServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    private final ShipmentPaymentRepository repository = mock(ShipmentPaymentRepository.class);
    private final ShipmentRepository shipmentRepository = mock(ShipmentRepository.class);
    private final CompanyPaymentGatewayResolver resolver = mock(CompanyPaymentGatewayResolver.class);
    private final PaymentGatewayPort gateway = mock(PaymentGatewayPort.class);
    private final WalletService walletService = mock(WalletService.class);
    private final AuditService auditService = mock(AuditService.class);
    private final com.courier.modules.finance.application.CashHandoverService cashHandovers = mock(com.courier.modules.finance.application.CashHandoverService.class);
    private final DeliveryCollectionService deliveryCollections = mock(DeliveryCollectionService.class);
    private ShipmentPaymentService service;

    @BeforeEach
    void setUp() {
        service = new ShipmentPaymentService(repository, shipmentRepository, resolver, walletService, auditService, cashHandovers, deliveryCollections);
        CompanyContext.setCompanyId(COMPANY);
        when(resolver.resolve(COMPANY)).thenReturn(gateway);
        when(gateway.name()).thenReturn("RAZORPAY");
        when(repository.save(any(ShipmentPayment.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private ShipmentPayment pending(String qrId, Instant closeBy) {
        ShipmentPayment p = new ShipmentPayment();
        p.setId(UUID.randomUUID());
        p.setCompanyId(COMPANY);
        p.setShipmentId(SHIPMENT);
        p.setShipmentNumber("TEST_BR-000009");
        p.setBookingBranchId(BRANCH);
        p.setMethod(ShipmentPayment.Method.RAZORPAY);
        p.setStatus(ShipmentPayment.Status.PENDING);
        p.setAmount(new BigDecimal("780.00"));
        p.setGatewayQrId(qrId);
        p.setQrImageUrl(qrId == null ? null : "https://rzp.io/i/" + qrId);
        p.setQrCloseBy(closeBy);
        return p;
    }

    private static PaymentGatewayPort.GatewayPayment payment(String id, String amount, boolean captured) {
        return new PaymentGatewayPort.GatewayPayment("RAZORPAY", id, null, new BigDecimal(amount), "INR", captured);
    }

    @Test
    @DisplayName("a pending Razorpay payment turns PAID once Razorpay reports a captured payment of the full amount")
    void paidWhenCaptured() {
        ShipmentPayment p = pending("qr_1", Instant.now().plusSeconds(600));
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(payment("pay_1", "780.00", true)));

        ShipmentPayment result = service.status(SHIPMENT).orElseThrow();

        assertThat(result.getStatus()).isEqualTo(ShipmentPayment.Status.PAID);
        assertThat(result.getGatewayPaymentId()).isEqualTo("pay_1");
        assertThat(result.getPaidAmount()).isEqualByComparingTo("780.00");
    }

    @Test
    @DisplayName("an uncaptured or short payment leaves it pending")
    void staysPendingWhenNotEnough() {
        ShipmentPayment p = pending("qr_1", Instant.now().plusSeconds(600));
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(payment("pay_1", "780.00", false),
                payment("pay_2", "100.00", true)));

        assertThat(service.status(SHIPMENT).orElseThrow().getStatus()).isEqualTo(ShipmentPayment.Status.PENDING);
    }

    @Test
    @DisplayName("the open QR is shown again; an expired one is closed and a new QR for the amount is opened")
    void opensNewQrWhenExpired() {
        ShipmentPayment open = pending("qr_open", Instant.now().plusSeconds(900));
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(open));
        Shipment shipment = mock(Shipment.class);
        when(shipment.getStatus()).thenReturn(ShipmentStatus.BOOKED);
        when(shipmentRepository.findById(SHIPMENT)).thenReturn(Optional.of(shipment));

        assertThat(service.openQr(SHIPMENT).getGatewayQrId()).isEqualTo("qr_open");
        verify(gateway, never()).createQr(any(), anyString(), anyString(), any(), anyMap());

        ShipmentPayment expired = pending("qr_old", Instant.now().minusSeconds(5));
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(expired));
        Instant closes = Instant.now().plusSeconds(1800);
        when(gateway.createQr(eq(new BigDecimal("780.00")), anyString(), anyString(), any(), anyMap()))
                .thenReturn(new PaymentGatewayPort.GatewayQr("RAZORPAY", "qr_new", "https://rzp.io/i/new", 78000, closes));

        ShipmentPayment renewed = service.openQr(SHIPMENT);

        verify(gateway).closeQr("qr_old");
        assertThat(renewed.getGatewayQrId()).isEqualTo("qr_new");
        assertThat(renewed.getQrCloseBy()).isEqualTo(closes);
    }

    @Test
    @DisplayName("a cash payment has no QR")
    void noQrForCash() {
        ShipmentPayment cash = pending(null, null);
        cash.setMethod(ShipmentPayment.Method.CASH);
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(cash));

        assertThatThrownBy(() -> service.openQr(SHIPMENT)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cash");
    }

    @Test
    @DisplayName("the webhook settles by asking Razorpay, not by trusting the webhook body")
    void webhookRechecks() {
        CompanyContext.clear();
        ShipmentPayment p = pending("qr_1", Instant.now().plusSeconds(600));
        when(repository.findFirstByGatewayQrId("qr_1")).thenReturn(Optional.of(p));
        when(gateway.fetchQrPayments("qr_1")).thenReturn(List.of(payment("pay_9", "780.00", true)));

        service.settleFromWebhook("qr_1");

        assertThat(p.getStatus()).isEqualTo(ShipmentPayment.Status.PAID);
        verify(gateway).fetchQrPayments("qr_1");
    }

    @Test
    @DisplayName("Razorpay booking refused when the company has no Razorpay keys")
    void refusedWithoutRazorpay() {
        when(gateway.name()).thenReturn("NONE");
        assertThatThrownBy(() -> service.requireRazorpayReady(COMPANY)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Razorpay is not set up");
    }

    // ------------------------------------------------------------------ Razorpay Checkout (V200)

    private void bookedShipment() {
        Shipment shipment = mock(Shipment.class);
        when(shipment.getStatus()).thenReturn(ShipmentStatus.BOOKED);
        when(shipmentRepository.findById(SHIPMENT)).thenReturn(Optional.of(shipment));
    }

    private static PaymentGatewayPort.GatewayPayment orderPayment(String id, String orderId, String amount, boolean captured) {
        return new PaymentGatewayPort.GatewayPayment("RAZORPAY", id, orderId, new BigDecimal(amount), "INR", captured);
    }

    @Test
    @DisplayName("Checkout: one Razorpay order for the amount, reused while unpaid")
    void opensOrderOnceAndReusesIt() {
        ShipmentPayment p = pending(null, null);
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));
        bookedShipment();
        when(gateway.createOrder(any(), eq("INR"), eq("TEST_BR-000009"), anyMap()))
                .thenReturn(new PaymentGatewayPort.GatewayOrder("RAZORPAY", "order_1", 78000, "INR", "rzp_test_key", "TEST_BR-000009"));
        when(gateway.publicKey()).thenReturn("rzp_test_key");

        ShipmentPaymentService.CheckoutOrder first = service.openOrder(SHIPMENT);
        assertThat(first.orderId()).isEqualTo("order_1");
        assertThat(first.amountMinor()).isEqualTo(78000);
        assertThat(first.publicKey()).isEqualTo("rzp_test_key");
        assertThat(p.getGatewayOrderId()).isEqualTo("order_1");

        ShipmentPaymentService.CheckoutOrder again = service.openOrder(SHIPMENT);
        assertThat(again.orderId()).isEqualTo("order_1");
        assertThat(again.amountMinor()).isEqualTo(78000);
        verify(gateway, org.mockito.Mockito.times(1)).createOrder(any(), anyString(), anyString(), anyMap());
    }

    @Test
    @DisplayName("Checkout confirm: signature checked, then PAID from Razorpay's own captured figure")
    void confirmMarksPaid() {
        ShipmentPayment p = pending(null, null);
        p.setGatewayOrderId("order_1");
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));
        when(gateway.fetchPayment("pay_1")).thenReturn(orderPayment("pay_1", "order_1", "780.00", true));

        ShipmentPayment result = service.confirmCheckout(SHIPMENT, "order_1", "pay_1", "sig");

        verify(gateway).verifyPayment(new PaymentGatewayPort.PaymentConfirmation("order_1", "pay_1", "sig"));
        assertThat(result.getStatus()).isEqualTo(ShipmentPayment.Status.PAID);
        assertThat(result.getReference()).isEqualTo("pay_1");
    }

    @Test
    @DisplayName("Checkout confirm: another order, or a short payment, never marks it paid")
    void confirmRefusesWrongOrderOrShortAmount() {
        ShipmentPayment p = pending(null, null);
        p.setGatewayOrderId("order_1");
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));

        assertThatThrownBy(() -> service.confirmCheckout(SHIPMENT, "order_other", "pay_1", "sig"))
                .isInstanceOf(BusinessRuleException.class);
        verify(gateway, never()).verifyPayment(any());

        when(gateway.fetchPayment("pay_2")).thenReturn(orderPayment("pay_2", "order_9", "780.00", true));
        assertThatThrownBy(() -> service.confirmCheckout(SHIPMENT, "order_1", "pay_2", "sig"))
                .isInstanceOf(BusinessRuleException.class);

        when(gateway.fetchPayment("pay_3")).thenReturn(orderPayment("pay_3", "order_1", "100.00", true));
        assertThat(service.confirmCheckout(SHIPMENT, "order_1", "pay_3", "sig").getStatus())
                .isEqualTo(ShipmentPayment.Status.PENDING);
    }

    @Test
    @DisplayName("status / webhook: a captured payment on the order turns it PAID even without the browser's confirm")
    void statusFindsOrderPayment() {
        ShipmentPayment p = pending(null, null);
        p.setGatewayOrderId("order_1");
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));
        when(gateway.fetchOrderPayments("order_1")).thenReturn(List.of(
                new PaymentGatewayPort.OrderPayment("pay_f", "failed", false, "declined"),
                new PaymentGatewayPort.OrderPayment("pay_1", "captured", true, null)));
        when(gateway.fetchPayment("pay_1")).thenReturn(orderPayment("pay_1", "order_1", "780.00", true));

        assertThat(service.status(SHIPMENT).orElseThrow().getStatus()).isEqualTo(ShipmentPayment.Status.PAID);
        verify(gateway, never()).fetchPayment("pay_f");

        ShipmentPayment q = pending(null, null);
        q.setGatewayOrderId("order_2");
        when(repository.findFirstByGatewayOrderId("order_2")).thenReturn(Optional.of(q));
        when(gateway.fetchOrderPayments("order_2")).thenReturn(List.of(
                new PaymentGatewayPort.OrderPayment("pay_2", "captured", true, null)));
        when(gateway.fetchPayment("pay_2")).thenReturn(orderPayment("pay_2", "order_2", "780.00", true));
        service.on(new com.courier.modules.finance.application.payment.RazorpayOrderPaid("order_2"));
        assertThat(q.getStatus()).isEqualTo(ShipmentPayment.Status.PAID);
    }

    @Test
    void editOfAPendingRazorpayPaymentDropsTheOldQrAndFollowsTheNewAmount() {
        ShipmentPayment p = pending("qr_1", Instant.now().plusSeconds(600));
        p.setGatewayOrderId("order_1");
        Shipment s = Shipment.builder().shipmentNumber("NEW-1").bookingBranchId(BRANCH).build();

        service.applyEdit(s, p, ShipmentPayment.Method.RAZORPAY, null, new BigDecimal("900"));
        verify(gateway).closeQr("qr_1");
        assertThat(p.getAmount()).isEqualByComparingTo("900");
        assertThat(p.getGatewayOrderId()).isNull();
        assertThat(p.getShipmentNumber()).isEqualTo("NEW-1");
        assertThat(p.getStatus()).isEqualTo(ShipmentPayment.Status.PENDING);

        service.applyEdit(s, p, ShipmentPayment.Method.UPI_QR, " UTR9 ", new BigDecimal("900"));
        assertThat(p.isPaid()).isTrue();
        assertThat(p.getReference()).isEqualTo("UTR9");

        service.applyEdit(s, p, null, null, new BigDecimal("900"));
        verify(repository).delete(p);
    }

    @Test
    void editKeepsAnAdminUpiPaymentPendingUntilTheAdminApproves() {
        ShipmentPayment p = pending(null, null);
        p.setMethod(ShipmentPayment.Method.UPI_QR);
        p.setReceivedByUserId(UUID.randomUUID());
        service.applyEdit(Shipment.builder().shipmentNumber("N").bookingBranchId(BRANCH).build(), p,
                ShipmentPayment.Method.UPI_QR, " UTR5 ", new BigDecimal("95"));
        assertThat(p.getStatus()).isEqualTo(ShipmentPayment.Status.PENDING);
        assertThat(p.getAmount()).isEqualByComparingTo("95");
        assertThat(p.getReference()).isEqualTo("UTR5");
    }

    @Test
    void editLeavesMoneyRazorpayReceivedAsItIs() {
        ShipmentPayment p = pending(null, null);
        p.setStatus(ShipmentPayment.Status.PAID);
        service.applyEdit(Shipment.builder().shipmentNumber("N").bookingBranchId(BRANCH).build(), p,
                ShipmentPayment.Method.RAZORPAY, null, new BigDecimal("1"));
        assertThat(p.getAmount()).isEqualByComparingTo("780");
        assertThat(p.isPaid()).isTrue();
    }

    @Test
    @DisplayName("QR/UPI into a company admin's account (V235): the admin is kept on the payment and a handover entry is "
            + "raised from the booking user to them; the wallet is left alone")
    void upiToAdmin() {
        UUID admin = UUID.randomUUID();
        UUID booker = UUID.randomUUID();
        com.courier.shared.security.AuthenticatedUser principal = new com.courier.shared.security.AuthenticatedUser(
                booker, COMPANY, "b@test", java.util.Set.of("BOOKING_OPERATOR"), "jti");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        try {
            Shipment shipment = mock(Shipment.class);
            when(shipment.getId()).thenReturn(SHIPMENT);
            when(shipment.getShipmentNumber()).thenReturn("TEST_BR-000021");
            when(shipment.getBookingBranchId()).thenReturn(BRANCH);

            ShipmentPayment p = service.recordAtBooking(shipment, ShipmentPayment.Method.UPI_QR, "UTR1", new BigDecimal("90"), admin);

            assertThat(p.getReceivedByUserId()).isEqualTo(admin);
            assertThat(p.getStatus()).as("pending until the admin approves the entry (V236)").isEqualTo(ShipmentPayment.Status.PENDING);
            assertThat(p.getReference()).isEqualTo("UTR1");
            org.mockito.ArgumentCaptor<com.courier.modules.finance.application.CashHandoverService.UpiBookingCommand> cmd =
                    org.mockito.ArgumentCaptor.forClass(com.courier.modules.finance.application.CashHandoverService.UpiBookingCommand.class);
            verify(cashHandovers).recordUpiBooking(cmd.capture());
            assertThat(cmd.getValue().bookingUserId()).isEqualTo(booker);
            assertThat(cmd.getValue().adminUserId()).isEqualTo(admin);
            assertThat(cmd.getValue().amount()).isEqualByComparingTo("90");
            assertThat(cmd.getValue().shipmentNumber()).isEqualTo("TEST_BR-000021");
            org.mockito.Mockito.verifyNoInteractions(walletService);

            when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(p));
            assertThat(service.walletUntouched(SHIPMENT, COMPANY)).isTrue();

            // Plain UPI QR (no admin) and cash: as before, no entry.
            service.recordAtBooking(shipment, ShipmentPayment.Method.UPI_QR, null, new BigDecimal("90"), null);
            service.recordAtBooking(shipment, ShipmentPayment.Method.CASH, null, new BigDecimal("90"), admin);
            verify(cashHandovers, org.mockito.Mockito.times(1)).recordUpiBooking(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
