package com.courier.modules.shipment.application;

import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.api.ShipmentMapper;
import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.UserLookupPort;
import com.courier.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Owner, 2026-12-10: a branch login sees no amount of a credit (To Be Billed) shipment; the company admin sees all. */
class CreditAmountPolicyTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID TBB = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();

    private final PaymentModeRepository modes = mock(PaymentModeRepository.class);
    private final CreditAmountPolicy policy = new CreditAmountPolicy(modes);

    {
        PaymentMode tbb = new PaymentMode();
        tbb.setId(TBB);
        when(modes.findByCompanyIdAndRequiresCreditAccountTrue(COMPANY)).thenReturn(List.of(tbb));
    }

    private static void signIn(String... roles) {
        AuthenticatedUser u = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@test", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("branch and hub managers, operators and viewers: a To Be Billed shipment's amounts are hidden, others shown")
    void branchUsersDoNotSeeCreditAmounts() {
        for (String role : List.of("BRANCH_MANAGER", "HUB_MANAGER", "OPERATOR", "VIEWER")) {
            signIn(role);
            assertThat(policy.hides(TBB)).as(role).isTrue();
            assertThat(policy.hides(PAID)).as(role).isFalse();
            assertThat(policy.hides(null)).as(role).isFalse();
        }
        verify(modes, times(1)).findByCompanyIdAndRequiresCreditAccountTrue(COMPANY);   // cached, not one query per row
    }

    @Test
    @DisplayName("the company admin, the platform team and background jobs see every amount")
    void adminSeesEverything() {
        signIn("COMPANY_ADMIN");
        assertThat(policy.hides(TBB)).isFalse();
        signIn("SUPER_ADMIN");
        assertThat(policy.hides(TBB)).isFalse();
        SecurityContextHolder.clearContext();
        assertThat(policy.hides(TBB)).isFalse();
    }

    @Test
    @DisplayName("list rows, DRS rows and the charge breakup come back without amounts for a branch user")
    void mapperBlanksCreditAmounts() {
        ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), mock(SignedLinks.class));
        mapper.setCreditAmounts(policy);
        Shipment credit = new Shipment();
        credit.setPaymentModeId(TBB);
        Shipment paid = new Shipment();
        paid.setPaymentModeId(PAID);
        ShipmentCharge charge = new ShipmentCharge();
        charge.setTotalCommission(new BigDecimal("12.00"));

        signIn("BRANCH_MANAGER");
        var row = mapper.toSummary(credit, new BigDecimal("590"), charge, null, null, null, null);
        assertThat(row.netAmount()).isNull();
        assertThat(row.totalCommission()).isNull();
        assertThat(mapper.toSummary(paid, new BigDecimal("590"), charge, null, null, null, null).netAmount())
                .isEqualByComparingTo("590");
        var hidden = ShipmentMapper.hiddenCharges(UUID.randomUUID());
        assertThat(hidden.amountsHidden()).isTrue();
        assertThat(hidden.netAmount()).isNull();
        assertThat(hidden.freight()).isNull();

        ShipmentCharge typed = new ShipmentCharge();
        typed.setShipmentId(UUID.randomUUID());
        typed.setFreight(new BigDecimal("400"));
        typed.setNetAmount(new BigDecimal("590"));
        typed.setOtherCharges(new BigDecimal("15"));
        typed.setDoorDeliveryCharge(new BigDecimal("25"));
        typed.setAppointmentDeliveryCharge(new BigDecimal("35"));
        typed.setCodCharge(new BigDecimal("100"));
        var charges = new ShipmentService.ShipmentCharges(typed, null, null, List.of());
        var forBranch = mapper.toResponse(charges, TBB);
        assertThat(forBranch.amountsHidden()).isTrue();
        assertThat(forBranch.freight()).isNull();
        assertThat(forBranch.netAmount()).isNull();
        // kept so an edit saves them back unchanged (not shown on screen)
        assertThat(forBranch.otherCharges()).isEqualByComparingTo("15");
        assertThat(forBranch.doorDeliveryCharge()).isEqualByComparingTo("25");
        assertThat(forBranch.appointmentDeliveryCharge()).isEqualByComparingTo("35");
        assertThat(forBranch.codCharge()).isEqualByComparingTo("100");
        assertThat(mapper.toResponse(charges, PAID).netAmount()).isEqualByComparingTo("590");

        signIn("COMPANY_ADMIN");
        assertThat(mapper.toResponse(charges, TBB).amountsHidden()).isFalse();
        assertThat(mapper.toSummary(credit, new BigDecimal("590"), charge, null, null, null, null).netAmount())
                .isEqualByComparingTo("590");
    }
}
