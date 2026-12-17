package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryCollectionRepository;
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
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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
    private DeliveryCollectionService service;

    @BeforeEach
    void setUp() {
        service = new DeliveryCollectionService(repository, shipmentRepository, chargeRepository, assignments,
                paymentModes, resolver, walletService);
        CompanyContext.setCompanyId(COMPANY);
        when(resolver.resolve(COMPANY)).thenReturn(gateway);
        when(gateway.name()).thenReturn("RAZORPAY");
        DeliveryAssignment run = mock(DeliveryAssignment.class);
        when(run.getDeliveryBranchId()).thenReturn(BRANCH);
        when(assignments.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(run));
        when(repository.findByShipmentWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.empty());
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
        when(shipmentRepository.findByIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(s));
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
}
