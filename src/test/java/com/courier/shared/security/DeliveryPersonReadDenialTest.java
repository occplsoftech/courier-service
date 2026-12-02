package com.courier.shared.security;

import com.courier.modules.company.application.BranchServiceImpl;
import com.courier.modules.company.application.UserServiceImpl;
import com.courier.modules.crossing.application.CrossingServiceImpl;
import com.courier.modules.dashboard.application.DashboardServiceImpl;
import com.courier.modules.finance.application.WalletServiceImpl;
import com.courier.modules.finance.application.WalletTopupRequestServiceImpl;
import com.courier.modules.manifest.application.CoLoaderService;
import com.courier.modules.pdp.application.PdpEarningServiceImpl;
import com.courier.modules.pdp.application.PdpRateServiceImpl;
import com.courier.modules.pdp.application.PdpStatementServiceImpl;
import com.courier.modules.pickup.application.PickupServiceImpl;
import com.courier.shared.exception.ForbiddenException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.objenesis.ObjenesisStd;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Branch- and company-wide reads refuse a delivery person before touching anything. The services are built without
 * their collaborators (every field is null), so a guard that ran after the first repository call would fail here with
 * a NullPointerException instead of a ForbiddenException: the same proof as verifyNoInteractions.
 */
class DeliveryPersonReadDenialTest {

    private static <T> T bare(Class<T> type) {
        return new ObjenesisStd().newInstance(type);
    }

    @BeforeEach
    void signIn() {
        AuthenticatedUser p = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "dp@x.test",
                Set.of(Roles.DELIVERY_PERSON), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("dashboard summary")
    void dashboard() {
        denied(() -> bare(DashboardServiceImpl.class).summary(null));
    }

    @Test
    @DisplayName("pickups: search and stats")
    void pickups() {
        PickupServiceImpl s = bare(PickupServiceImpl.class);
        denied(() -> s.search(null, null, null, null, null));
        denied(() -> s.stats(null));
    }

    @Test
    @DisplayName("crossings: search and getById")
    void crossings() {
        CrossingServiceImpl s = bare(CrossingServiceImpl.class);
        denied(() -> s.search(null, null));
        denied(() -> s.getById(UUID.randomUUID()));
    }

    @Test
    @DisplayName("pdp earnings, statements and rates")
    void pdp() {
        denied(() -> bare(PdpEarningServiceImpl.class).search(null, null, null, null, null, null));
        PdpStatementServiceImpl st = bare(PdpStatementServiceImpl.class);
        denied(() -> st.search(null, null, null));
        denied(() -> st.get(UUID.randomUUID()));
        PdpRateServiceImpl r = bare(PdpRateServiceImpl.class);
        denied(() -> r.get(UUID.randomUUID()));
        denied(() -> r.search(null, null));
    }

    @Test
    @DisplayName("branch wallet: summary, company summary, transactions, recharge attempts, top-up requests")
    void wallet() {
        WalletServiceImpl w = bare(WalletServiceImpl.class);
        denied(() -> w.summarise(null));
        denied(() -> w.companySummary());
        denied(() -> w.searchTransactions(null, null, null));
        denied(() -> w.searchRechargeAttempts(null, null, null, null, null, null, null));
        WalletTopupRequestServiceImpl t = bare(WalletTopupRequestServiceImpl.class);
        denied(() -> t.search(null, null));
        denied(() -> t.getById(UUID.randomUUID()));
    }

    @Test
    @DisplayName("GET /branch-wallet: refused before the wallet is read")
    void branchWalletGet() {
        com.courier.modules.finance.application.WalletService service =
                org.mockito.Mockito.mock(com.courier.modules.finance.application.WalletService.class);
        var controller = new com.courier.modules.finance.api.BranchWalletController(service, null, null);
        denied(() -> controller.get(null));
        org.mockito.Mockito.verifyNoInteractions(service);
    }

    @Test
    @DisplayName("users list, role counts, branches list, co-loaders list")
    void directories() {
        UserServiceImpl u = bare(UserServiceImpl.class);
        denied(() -> u.search(null, null));
        denied(() -> u.roleCounts(Set.of()));
        denied(() -> bare(BranchServiceImpl.class).search(null, null));
        denied(() -> bare(CoLoaderService.class).list(false));
    }
}
