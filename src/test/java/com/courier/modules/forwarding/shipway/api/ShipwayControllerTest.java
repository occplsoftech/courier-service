package com.courier.modules.forwarding.shipway.api;

import com.courier.modules.customerportal.integrations.application.CourierCredentials;
import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.forwarding.shipway.application.ShipwayReportService;
import com.courier.modules.forwarding.shipway.application.ShipwaySyncService;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipwayControllerTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final CourierCredentials credentials = mock(CourierCredentials.class);
    private final ShipwayClient client = mock(ShipwayClient.class);
    private final ShipwaySyncService sync = mock(ShipwaySyncService.class);
    private final ShipwayReportService reports = mock(ShipwayReportService.class);
    private final ShipwayController controller = new ShipwayController(credentials, client, sync,
            mock(com.courier.modules.forwarding.shipway.application.ShipwayUserCourierService.class), reports);

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void clear() {
        CompanyContext.clear();
    }

    @Test
    void carriersWithoutIntegrationSaysConnectFirst() {
        when(credentials.shipway(COMPANY)).thenReturn(ShipwayAccount.NONE);

        assertThatThrownBy(controller::carriers).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Connect Shipway in Courier Integrations first.");
    }

    @Test
    void carriersAreCachedPerCompany() {
        ShipwayAccount account = new ShipwayAccount(true, "ops", "KEY");
        when(credentials.shipway(COMPANY)).thenReturn(account);
        when(client.carriers(account)).thenReturn(List.of(new ShipwayClient.Carrier(3, "Bluedart")));

        assertThat(controller.carriers().data()).containsExactly(new ShipwayClient.Carrier(3, "Bluedart"));
        controller.carriers();

        verify(client, times(1)).carriers(account);
    }

    @Test
    void checkNowReturnsCount() {
        when(sync.checkDrs(eq(COMPANY), eq("DRS000123"), any(Instant.class))).thenReturn(4);

        assertThat(controller.check("DRS000123").data().asked()).isEqualTo(4);
    }

    @Test
    void reportDefaultsToLastSevenIndianDaysAndCapsPageSize() {
        controller.report(null, null, null, null, null, PageRequest.of(1, 1000));

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        verify(reports).report(eq(COMPANY), eq(today.minusDays(6)), eq(today), isNull(), isNull(), isNull(),
                eq((Pageable) PageRequest.of(1, 200)));
    }
}
