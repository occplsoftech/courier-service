package com.courier.modules.forwarding.shipway.application;

import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShipwayActorTest {

    @AfterEach
    void clear() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void runsWithCompanyAndRestoresContext() {
        UUID company = UUID.randomUUID();
        AuthenticatedUser before = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "staff@occpl.test", Set.of("OPERATOR"), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(before, null, before.authorities()));

        String seen = ShipwayActor.run(company, () -> {
            assertThat(CompanyContext.requireCompanyId()).isEqualTo(company);
            assertThat(SecurityUtils.requireCurrentUser().userId()).isEqualTo(ShipwayActor.SHIPWAY_USER_ID);
            assertThat(SecurityUtils.requireCurrentUser().roles()).contains("COMPANY_ADMIN");
            return SecurityUtils.requireCurrentUser().email();
        });

        assertThat(seen).isEqualTo("shipway@system");
        assertThat(SecurityUtils.requireCurrentUser().email()).isEqualTo("staff@occpl.test");
        assertThat(CompanyContext.getCompanyId()).isEmpty();
    }

    @Test
    void mayReadShipmentsLikeACompanyAdmin() throws Exception {
        // The status applier opens each shipment with ShipmentService.getById: its real check must let Shipway in.
        String rule = com.courier.modules.shipment.application.ShipmentServiceImpl.class
                .getMethod("getById", UUID.class)
                .getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value();

        Boolean allowed = ShipwayActor.run(UUID.randomUUID(), () -> {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            var root = new org.springframework.security.access.expression.SecurityExpressionRoot(auth) { };
            var ctx = new org.springframework.expression.spel.support.StandardEvaluationContext(root);
            return new org.springframework.expression.spel.standard.SpelExpressionParser()
                    .parseExpression(rule).getValue(ctx, Boolean.class);
        });

        assertThat(allowed).isTrue();
    }

    @Test
    void restoresContextWhenActionThrows() {
        UUID company = UUID.randomUUID();

        assertThatThrownBy(() -> ShipwayActor.run(company, () -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");

        assertThat(SecurityUtils.getCurrentUser()).isEmpty();
        assertThat(CompanyContext.getCompanyId()).isEmpty();
    }
}
