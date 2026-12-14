package com.courier.modules.customerportal.integrations.application;

import com.courier.modules.customerportal.rates.domain.ConnectionTest;

import java.util.UUID;

/** Tests a saved integration that is not a courier to book with (Shipway tracking), for Courier Integrations' Test button. */
public interface IntegrationConnectionTester {

    String code();

    ConnectionTest testConnection(UUID companyId);
}
