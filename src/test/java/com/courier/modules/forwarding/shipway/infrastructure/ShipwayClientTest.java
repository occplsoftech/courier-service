package com.courier.modules.forwarding.shipway.infrastructure;

import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.customerportal.rates.domain.ConnectionTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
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
    void pushSendsEachShipmentToPushOrderData() {
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.username").value("ops@occpl.test"))
                .andExpect(jsonPath("$.password").value("LICENCE-SECRET-123"))
                .andExpect(jsonPath("$.order_id").value("OC1001"))
                .andExpect(jsonPath("$.carrier_id").value(3))
                .andExpect(jsonPath("$.awb").value("BD998877"))
                .andExpect(jsonPath("$.phone").value("02012345678"))
                .andExpect(jsonPath("$.shipment_type").value(1))
                .andRespond(withSuccess("{\"status\":\"Success\",\"message\":\"Order has been pushed successfully.\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andExpect(jsonPath("$.order_id").value("OC1002"))
                .andRespond(withSuccess("{\"status\":\"failed\",\"message\":\"Order already exists.\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andExpect(jsonPath("$.order_id").value("OC1003"))
                // Shipway answers some failures with a non-standard HTTP status (seen: 701).
                .andRespond(withStatus(HttpStatusCode.valueOf(701)).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":\"Failed\",\"message\":\"carrier_id not found\"}"));

        List<ShipwayClient.PushResult> results = client.push(ACCOUNT, List.of(
                order("OC1001"), order("OC1002"), order("OC1003")));

        server.verify();
        assertThat(results).extracting(ShipwayClient.PushResult::orderId).containsExactly("OC1001", "OC1002", "OC1003");
        assertThat(results).extracting(ShipwayClient.PushResult::ok).containsExactly(true, true, false);
        assertThat(results.get(2).message()).isEqualTo("carrier_id not found");
    }

    @Test
    void orderAlreadyPushedIsAccepted() {
        // Shipway's answer for an order it already has (e.g. pushed once by hand from Postman).
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":\"Failed\",\"message\":\"Order is already pushed\"}"));

        assertThat(client.push(ACCOUNT, List.of(order("706696")))).singleElement()
                .satisfies(r -> assertThat(r.ok()).isTrue());
    }

    @Test
    void pushRefusedLoginStopsWithCredentialsError() {
        // Shipway's real refusal: HTTP 401 and a misspelt "Not Aurthorized".
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\": \"Failed\", \"message\": \"Not Aurthorized\", \"status_code\": 401}"));

        assertThatThrownBy(() -> client.push(ACCOUNT, List.of(order("OC1001"), order("OC1002"))))
                .isInstanceOf(ShipwayException.class)
                .hasMessageContaining("Not Aurthorized")
                .matches(e -> ((ShipwayException) e).credentials());
    }

    @Test
    void pushUnreadableAnswerFailsOnlyThatShipment() {
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://shipway.test/api/PushOrderData"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"message\":\"Order has been pushed successfully.\"}",
                        MediaType.APPLICATION_JSON));

        List<ShipwayClient.PushResult> results = client.push(ACCOUNT, List.of(order("OC1001"), order("OC1002")));

        assertThat(results).extracting(ShipwayClient.PushResult::ok).containsExactly(false, true);
        assertThat(results.get(0).message()).contains("empty");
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

    @Test
    void trackReadsTheScansNewestFirstWithTheNewestPlace() {
        server.expect(requestTo("https://shipway.test/api/getOrderShipmentDetails"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"response\":{\"current_status\":\"In Transit\",\"current_status_code\":\"INT\","
                        + "\"carrier\":\"Trackon\",\"time\":\"2026-12-23 21:10:00\",\"awbno\":\"500\",\"tracking_url\":\"https://trackon.in/500\","
                        + "\"extra_fields\":{\"expected_delivery_date\":\"2026-12-26\"},\"scan\":["
                        + "{\"time\":\"2026-12-23 09:00:00\",\"location\":\"PUNE\",\"status_detail\":\"Booked\"},"
                        + "{\"time\":\"2026-12-23 21:10:00\",\"location\":\"\",\"status_detail\":\"In transit\"},"
                        + "{\"time\":\"2026-12-23 18:00:00\",\"location\":\"NASHIK HUB\",\"status_detail\":\"Arrived\"}]}}",
                        MediaType.APPLICATION_JSON));

        ShipwayClient.Track track = client.track(ACCOUNT, "OC1001");

        assertThat(track.scans()).extracting(ShipwayClient.Scan::status).containsExactly("In transit", "Arrived", "Booked");
        assertThat(track.location()).isEqualTo("NASHIK HUB");
        assertThat(track.expectedOn()).isEqualTo("2026-12-26");
        assertThat(track.trackingUrl()).isEqualTo("https://trackon.in/500");
    }

    @Test
    void scansWithATimeThatCannotBeReadKeepShipwaysOrder() {
        server.expect(requestTo("https://shipway.test/api/getOrderShipmentDetails"))
                .andRespond(withSuccess("{\"status\":\"Success\",\"response\":{\"current_status_code\":\"INT\",\"scan\":["
                        + "{\"time\":\"23 Dec\",\"location\":\"B\",\"status_detail\":\"two\"},"
                        + "{\"time\":\"2026-12-24 09:00:00\",\"location\":\"A\",\"status_detail\":\"one\"}]}}", MediaType.APPLICATION_JSON));

        assertThat(client.track(ACCOUNT, "OC1001").scans()).extracting(ShipwayClient.Scan::status).containsExactly("two", "one");
    }
}
