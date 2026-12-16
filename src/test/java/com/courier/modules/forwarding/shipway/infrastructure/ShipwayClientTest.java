package com.courier.modules.forwarding.shipway.infrastructure;

import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.customerportal.rates.domain.ConnectionTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ShipwayClientTest {

    private static final ShipwayAccount ACCOUNT = new ShipwayAccount(true, "ops@occpl.test", "LICENCE-SECRET-123");

    private MockRestServiceServer server;
    private ShipwayClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        ShipwayProperties props = new ShipwayProperties();
        props.setBaseUrl("https://shipway.test/api");
        client = new ShipwayClient(builder, props, true);
    }

    @Test
    void authenticateFailedBodyIsNotOk() {
        server.expect(requestTo("https://shipway.test/api/authenticateUser"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.username").value("ops@occpl.test"))
                .andExpect(jsonPath("$.password").value("LICENCE-SECRET-123"))
                .andRespond(withSuccess("{\"status\":\"Failed\",\"msg\":\"Invalid Email address or Password\"}", MediaType.APPLICATION_JSON));

        ConnectionTest result = client.authenticate(ACCOUNT);

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("Invalid Email address or Password");
    }

    @Test
    void authenticateSuccessIsOk() {
        server.expect(requestTo("https://shipway.test/api/authenticateUser"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"user_id\":\"49093\"}", MediaType.APPLICATION_JSON));

        assertThat(client.authenticate(ACCOUNT).ok()).isTrue();
    }

    @Test
    void pushRefusedWith401KeepsShipwaysReason() {
        // Shipway answers HTTP 401 for any failed call (its docs: "401 failed - The request is failed"), with the reason in the body.
        server.expect(requestTo("https://shipway.test/api/pushOrders"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":\"Failed\",\"message\":\"Invalid Inputs\",\"status_code\":\"401\"}"));

        assertThatThrownBy(() -> client.push(ACCOUNT, List.of(new ShipwayClient.PushOrder("OC1001", 63, "1737738525",
                "Hdfc", "Bank", "office@example.com", "9999999999", "Parcel", "OCCPL"))))
                .isInstanceOf(ShipwayException.class)
                .hasMessageContaining("Invalid Inputs");
    }

    @Test
    void trackRefusedWith401KeepsShipwaysReason() {
        server.expect(requestTo("https://shipway.test/api/getOrderShipmentDetails"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":\"Failed\",\"msg\":\"Invalid Email address or Password\"}"));

        assertThatThrownBy(() -> client.track(ACCOUNT, "OC1001"))
                .isInstanceOf(ShipwayException.class)
                .hasMessageContaining("Invalid Email address or Password")
                .matches(e -> ((ShipwayException) e).credentials());
    }

    @Test
    void pushReadsResultListWrappedInAnObject() {
        server.expect(requestTo("https://shipway.test/api/pushOrders"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"message\":[{\"order_id\":\"OC1001\",\"status\":\"Success\","
                        + "\"msg\":\"Shipment inserted successfully.\"},{\"order_id\":\"OC1002\",\"status\":\"Failed\","
                        + "\"msg\":\"Invalid carrier\"}]}", MediaType.APPLICATION_JSON));

        List<ShipwayClient.PushResult> results = client.push(ACCOUNT, List.of(order("OC1001"), order("OC1002")));

        assertThat(results).extracting(ShipwayClient.PushResult::orderId).containsExactly("OC1001", "OC1002");
        assertThat(results).extracting(ShipwayClient.PushResult::ok).containsExactly(true, false);
        assertThat(results.get(1).message()).isEqualTo("Invalid carrier");
    }

    @Test
    void pushReadsResultsKeyedByOrderId() {
        server.expect(requestTo("https://shipway.test/api/pushOrders"))
                .andRespond(withSuccess("{\"OC1001\":{\"status\":\"Success\",\"msg\":\"Shipment inserted successfully.\"},"
                        + "\"OC1002\":{\"status\":\"Failed\",\"msg\":\"Invalid AWB\"}}", MediaType.APPLICATION_JSON));

        List<ShipwayClient.PushResult> results = client.push(ACCOUNT, List.of(order("OC1001"), order("OC1002")));

        assertThat(results).extracting(ShipwayClient.PushResult::orderId).containsExactly("OC1001", "OC1002");
        assertThat(results).extracting(ShipwayClient.PushResult::ok).containsExactly(true, false);
        assertThat(results.get(1).message()).isEqualTo("Invalid AWB");
    }

    @Test
    void pushPlainSuccessMarksEveryShipmentRegistered() {
        server.expect(requestTo("https://shipway.test/api/pushOrders"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"message\":\"Orders have been pushed successfully.\"}",
                        MediaType.APPLICATION_JSON));

        List<ShipwayClient.PushResult> results = client.push(ACCOUNT, List.of(order("OC1001"), order("OC1002")));

        assertThat(results).extracting(ShipwayClient.PushResult::orderId).containsExactly("OC1001", "OC1002");
        assertThat(results).extracting(ShipwayClient.PushResult::ok).containsExactly(true, true);
    }

    @Test
    void pushUnknownAnswerShowsShipwaysWordsAndFieldNamesOnly() {
        server.expect(requestTo("https://shipway.test/api/pushOrders"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"Carrier not enabled for this account\",\"code\":7,"
                                + "\"password\":\"LICENCE-SECRET-123\"}"));

        assertThatThrownBy(() -> client.push(ACCOUNT, List.of(order("OC1001"))))
                .isInstanceOf(ShipwayException.class)
                .hasMessageContaining("Carrier not enabled for this account")
                .hasMessageContaining("error, code, password")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("LICENCE-SECRET-123"));
    }

    @Test
    void pushSendsUsernamePasswordAndOrders() {
        server.expect(requestTo("https://shipway.test/api/pushOrders"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.username").value("ops@occpl.test"))
                .andExpect(jsonPath("$.password").value("LICENCE-SECRET-123"))
                .andExpect(jsonPath("$.shipments[0].order_id").value("OC1001"))
                .andExpect(jsonPath("$.shipments[0].carrier_id").value(3))
                .andExpect(jsonPath("$.shipments[0].awb").value("BD998877"))
                .andExpect(jsonPath("$.shipments[0].phone").value("02012345678"))
                .andRespond(withSuccess("[{\"order_id\":\"OC1001\",\"status\":\"Success\",\"msg\":\"Shipment inserted successfully.\"},"
                        + "{\"order_id\":\"OC1002\",\"status\":\"Failed\",\"msg\":\"Record already exists\"},"
                        + "{\"order_id\":\"OC1003\",\"status\":\"Failed\",\"msg\":\"Invalid carrier\"}]", MediaType.APPLICATION_JSON));

        List<ShipwayClient.PushResult> results = client.push(ACCOUNT, List.of(
                order("OC1001"), order("OC1002"), order("OC1003")));

        assertThat(results).extracting(ShipwayClient.PushResult::orderId).containsExactly("OC1001", "OC1002", "OC1003");
        assertThat(results).extracting(ShipwayClient.PushResult::ok).containsExactly(true, true, false);
        assertThat(results.get(2).message()).isEqualTo("Invalid carrier");
    }

    @Test
    void trackReadsCurrentStatusCode() {
        server.expect(requestTo("https://shipway.test/api/getOrderShipmentDetails"))
                .andExpect(jsonPath("$.order_id").value("OC1001"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"response\":{\"current_status\":\"No Information Yet\","
                        + "\"current_status_code\":\"NFI\",\"carrier\":\"Bluedart\",\"from\":\"\",\"to\":\"\",\"customer_name\":\"My Customer\","
                        + "\"order_data\":\"\",\"pickup_date\":null,\"time\":null,\"awbno\":\"1122334455\"}}", MediaType.APPLICATION_JSON));

        ShipwayClient.Track track = client.track(ACCOUNT, "OC1001");

        assertThat(track.code()).isEqualTo("NFI");
        assertThat(track.text()).isEqualTo("No Information Yet");
        assertThat(track.carrier()).isEqualTo("Bluedart");
        assertThat(track.time()).isNull();
        assertThat(track.awb()).isEqualTo("1122334455");
    }

    @Test
    void trackFailedCredentialsThrowsCredentialsException() {
        server.expect(requestTo("https://shipway.test/api/getOrderShipmentDetails"))
                .andRespond(withSuccess("{\"status\":\"Failed\",\"msg\":\"Invalid Email address or Password\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.track(ACCOUNT, "OC1001"))
                .isInstanceOfSatisfying(ShipwayException.class, e -> {
                    assertThat(e.credentials()).isTrue();
                    assertThat(e.getMessage()).doesNotContain("LICENCE-SECRET-123");
                });
    }

    @Test
    void carriersReadsShipwaysRealAnswer() {
        // Shape of https://shipway.in/api/carriers as served (2026-12-15): "couriers", "courier_name", ids as strings,
        // and content type text/html.
        server.expect(requestTo("https://shipway.test/api/carriers"))
                .andRespond(withSuccess("{\"status\":\"success\",\"couriers\":[{\"id\":\"0\",\"courier_name\":\"Trackingmore\","
                        + "\"image\":\"https:\\/\\/shipway.in\\/images\\/clogo\\/trackingmore.png\"},"
                        + "{\"id\":\"1\",\"courier_name\":\"Bluedart\",\"image\":\"x\"},"
                        + "{\"id\":\"2\",\"courier_name\":\"Delhivery\",\"image\":\"x\"}]}", MediaType.TEXT_HTML));

        List<ShipwayClient.Carrier> carriers = client.carriers(ACCOUNT);

        assertThat(carriers).containsExactly(new ShipwayClient.Carrier(0, "Trackingmore"),
                new ShipwayClient.Carrier(1, "Bluedart"), new ShipwayClient.Carrier(2, "Delhivery"));
    }

    @Test
    void carriersParsesIdAndName() {
        server.expect(requestTo("https://shipway.test/api/carriers"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"message\":[{\"id\":\"3\",\"name\":\"Bluedart\"},"
                        + "{\"carrier_id\":7,\"carrier_name\":\"Delhivery\"}]}", MediaType.APPLICATION_JSON));

        List<ShipwayClient.Carrier> carriers = client.carriers(ACCOUNT);

        assertThat(carriers).containsExactly(new ShipwayClient.Carrier(3, "Bluedart"), new ShipwayClient.Carrier(7, "Delhivery"));
    }

    @Test
    void licenceKeyNeverInExceptionMessage() {
        server.expect(requestTo("https://shipway.test/api/getOrderShipmentDetails"))
                .andRespond(withSuccess("not json LICENCE-SECRET-123", MediaType.TEXT_PLAIN));

        assertThatThrownBy(() -> client.track(ACCOUNT, "OC1001"))
                .isInstanceOf(ShipwayException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("LICENCE-SECRET-123"));
    }

    private static ShipwayClient.PushOrder order(String id) {
        return new ShipwayClient.PushOrder(id, 3, "BD998877", "Ravi", "Kumar", "pune@occpl.test", "02012345678", "Parcel", "OCCPL");
    }
}
