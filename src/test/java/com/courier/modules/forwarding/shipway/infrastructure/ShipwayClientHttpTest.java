package com.courier.modules.forwarding.shipway.infrastructure;

import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Over a real socket: Shipway answers every refused call with HTTP 401 and the reason in the body. */
class ShipwayClientHttpTest {

    private static final ShipwayAccount ACCOUNT = new ShipwayAccount(true, "ops@occpl.test", "LICENCE-SECRET-123");
    private HttpServer server;
    private volatile String answer;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/PushOrderData", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ShipwayClient client() {
        ShipwayProperties props = new ShipwayProperties();
        props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api");
        props.setTimeoutMs(5000);
        return new ShipwayClient(RestClient.builder(), props);
    }

    private static ShipwayClient.PushOrder order() {
        return new ShipwayClient.PushOrder("706696", 63, "1737738525", "HDFC", "BANK LTD", "ops@occpl.test", "9370321219",
                "Parcel", "OCCPL COURIER");
    }

    @Test
    @DisplayName("a 401 refusal's body reaches us: low balance is shown, and is not a bad login")
    void lowBalanceIsShownNotBadLogin() {
        answer = "{\"status\":\"Failed\",\"message\":\"Not Authorized\","
                + "\"details\":\"Your shipway balance is low. Please recharge to resume services\"}";

        List<ShipwayClient.PushResult> r = client().push(ACCOUNT, List.of(order()));

        assertThat(r).singleElement().satisfies(p -> {
            assertThat(p.ok()).isFalse();
            assertThat(p.message()).isEqualTo("Your shipway balance is low. Please recharge to resume services");
        });
    }

    @Test
    @DisplayName("a 401 with only 'Not Authorized' is still a bad login")
    void badLoginStillStopsTheRun() {
        answer = "{\"status\":\"Failed\",\"message\":\"Not Authorized\"}";

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> client().push(ACCOUNT, List.of(order())))
                .isInstanceOfSatisfying(ShipwayException.class, e -> assertThat(e.credentials()).isTrue());
    }
}
