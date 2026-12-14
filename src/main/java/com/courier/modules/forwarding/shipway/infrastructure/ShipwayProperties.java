package com.courier.modules.forwarding.shipway.infrastructure;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Server settings for Shipway ({@code app.shipway.*}). The base URL is never a company field. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.shipway")
public class ShipwayProperties {

    private String baseUrl = "https://shipway.in/api";
    private int timeoutMs = 10000;
}
