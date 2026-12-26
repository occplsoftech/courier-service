package com.courier.modules.master.application;

import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PincodeDemandLogTest {

    private final UUID user = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();
    private final EntityManager em = mock(EntityManager.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final PincodeDemandLog log = new PincodeDemandLog(em, tx);

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private AuthenticatedUser caller(String role, String token) {
        return new AuthenticatedUser(user, UUID.randomUUID(), "x@test", Set.of(role), token);
    }

    @Test
    void aCustomerIsTheAskerWhoeverTypedIt() {
        assertThat(PincodeDemandLog.asker(caller(Roles.OPERATOR, "jti"), customer))
                .isEqualTo(new PincodeDemandLog.Asker("STAFF", "C" + customer, user));
        assertThat(PincodeDemandLog.asker(caller(Roles.CUSTOMER, "jti"), customer).source()).isEqualTo("PORTAL");
    }

    @Test
    void withoutACustomerItIsThePerson() {
        assertThat(PincodeDemandLog.asker(caller(Roles.OPERATOR, "jti"), null).key()).isEqualTo("U" + user);
        assertThat(PincodeDemandLog.asker(null, null)).isNull();
    }

    @Test
    void visitorsAndAccessKeysAreNotKeptAsUsers() {
        assertThat(PincodeDemandLog.asker(caller(Roles.VIEWER, PincodeDemandLog.WEBSITE_TOKEN), null))
                .isEqualTo(new PincodeDemandLog.Asker("WEBSITE", "V" + user, null));
        assertThat(PincodeDemandLog.asker(caller(Roles.OPERATOR, "partner-api"), customer))
                .isEqualTo(new PincodeDemandLog.Asker("API", "C" + customer, null));
    }

    @Test
    void aHalfTypedPincodeIsNotLoggedAndAFailureNeverReachesTheCaller() {
        CompanyContext.setCompanyId(UUID.randomUUID());
        log.missed("4110", null, null, customer, null);
        verifyNoInteractions(tx);

        when(tx.getTransaction(any())).thenThrow(new IllegalStateException("database is down"));
        assertThatCode(() -> log.missed("411001", null, null, customer, null)).doesNotThrowAnyException();
    }
}
