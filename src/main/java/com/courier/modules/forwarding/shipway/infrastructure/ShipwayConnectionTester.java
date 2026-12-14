package com.courier.modules.forwarding.shipway.infrastructure;

import com.courier.modules.customerportal.integrations.application.CourierCatalog;
import com.courier.modules.customerportal.integrations.application.CourierCredentials;
import com.courier.modules.customerportal.integrations.application.IntegrationConnectionTester;
import com.courier.modules.customerportal.rates.domain.ConnectionTest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Courier Integrations' Test button for Shipway: checks the saved user name and licence key with Shipway. */
@Component
@RequiredArgsConstructor
public class ShipwayConnectionTester implements IntegrationConnectionTester {

    private final CourierCredentials credentials;
    private final ShipwayClient client;

    @Override
    public String code() {
        return CourierCatalog.SHIPWAY;
    }

    @Override
    public ConnectionTest testConnection(UUID companyId) {
        CourierCredentials.ShipwayAccount account = credentials.shipway(companyId);
        if (!account.enabled()) {
            return ConnectionTest.failed("Enter the Shipway user name and licence key, and switch it on.");
        }
        return client.authenticate(account);
    }
}
