package com.courier.modules.forwarding.shipway.infrastructure;

import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.customerportal.rates.domain.ConnectionTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shipway's tracking API ({@code https://shipway.in/api}). Credentials travel in every JSON body as {@code username} and
 * {@code password} (the licence key); Shipway answers failures with HTTP 200 and {@code "status":"Failed"}. Nothing here logs
 * or throws the licence key or the raw response body.
 */
@Slf4j
@Component
public class ShipwayClient {

    public record Carrier(int id, String name) {
    }

    public record PushOrder(String orderId, int carrierId, String awb, String firstName, String lastName, String email,
                            String phone, String products, String company) {
    }

    /** {@code ok}: Shipway now tracks it, including "Record already exists". */
    public record PushResult(String orderId, boolean ok, String message) {
    }

    public record Track(String code, String text, String carrier, String time, String awb) {
    }

    private static final int MAX_PUSH = 100;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient http;

    @org.springframework.beans.factory.annotation.Autowired
    public ShipwayClient(RestClient.Builder builder, ShipwayProperties props) {
        this(builder.clone().requestFactory(timeouts(props.getTimeoutMs())), props, true);
    }

    /** Uses {@code builder} as given (tests bind a mock server to it). */
    ShipwayClient(RestClient.Builder builder, ShipwayProperties props, boolean ignored) {
        String base = props.getBaseUrl().endsWith("/") ? props.getBaseUrl().substring(0, props.getBaseUrl().length() - 1) : props.getBaseUrl();
        this.http = builder.baseUrl(base).build();
    }

    private static SimpleClientHttpRequestFactory timeouts(int ms) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(ms);
        factory.setReadTimeout(ms);
        return factory;
    }

    public ConnectionTest authenticate(ShipwayAccount account) {
        try {
            JsonNode body = post("/authenticateUser", credentials(account));
            if (success(body)) {
                return ConnectionTest.ok("Connected to Shipway.");
            }
            return ConnectionTest.failed("Shipway refused the details: " + message(body, "check the user name and licence key."));
        } catch (ShipwayException e) {
            return ConnectionTest.failed(e.getMessage());
        }
    }

    public List<Carrier> carriers(ShipwayAccount account) {
        JsonNode body = get("/carriers", account);
        JsonNode list = body.isArray() ? body : firstArray(body);
        List<Carrier> out = new ArrayList<>();
        if (list != null) {
            for (JsonNode n : list) {
                Integer id = intValue(n, "carrier_id", "id", "carrierId");
                String name = text(n, "courier_name", "carrier_name", "name", "carrier");
                if (id != null && name != null) {
                    out.add(new Carrier(id, name));
                }
            }
        }
        if (out.isEmpty()) {
            List<String> keys = new ArrayList<>();
            body.fieldNames().forEachRemaining(keys::add);
            log.warn("Shipway carriers list came back empty or in an unknown shape (top-level keys {})", keys);
        }
        return out;
    }

    public List<PushResult> push(ShipwayAccount account, List<PushOrder> orders) {
        if (orders.size() > MAX_PUSH) {
            throw new IllegalArgumentException("At most " + MAX_PUSH + " shipments per Shipway push.");
        }
        Map<String, Object> request = credentials(account);
        List<Map<String, Object>> shipments = new ArrayList<>();
        for (PushOrder o : orders) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("order_id", o.orderId());
            m.put("carrier_id", o.carrierId());
            m.put("awb", o.awb());
            m.put("first_name", cut(o.firstName(), 35));
            m.put("last_name", cut(o.lastName(), 35));
            m.put("email", o.email());
            m.put("phone", o.phone());
            m.put("products", cut(o.products(), 35));
            m.put("company", cut(o.company(), 35));
            m.put("shipment_type", 1);
            shipments.add(m);
        }
        request.put("shipments", shipments);
        JsonNode body = post("/pushOrders", request);
        if (body.isArray()) {
            return pushResults(body, null);
        }
        throwIfFailed(body);
        // Shipway's docs show a plain list, but its live answer is an object: read the list wherever it sits.
        JsonNode list = firstArray(body, "shipments", "result", "results", "orders");
        if (list != null) {
            return pushResults(list, null);
        }
        if (keyedByOrderId(body, orders)) {
            List<JsonNode> items = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (PushOrder o : orders) {
                if (body.has(o.orderId())) {
                    items.add(body.get(o.orderId()));
                    ids.add(o.orderId());
                }
            }
            return pushResults(JSON.valueToTree(items), ids);
        }
        if (success(body)) {
            String msg = message(body, "Pushed to Shipway.");
            return orders.stream().map(o -> new PushResult(o.orderId(), true, msg)).toList();
        }
        // Unknown: give Shipway's own words and the answer's field names (never its values, which may echo credentials).
        List<String> keys = new ArrayList<>();
        body.fieldNames().forEachRemaining(keys::add);
        String said = text(body, "msg", "message", "error", "errors", "reason", "detail");
        log.warn("Shipway answered a push in an unknown shape (fields {})", keys);
        throw new ShipwayException("Shipway answered the push in an unknown shape"
                + (said == null ? "" : ": " + cut(said, 200)) + " (fields: " + String.join(", ", keys) + ").", false);
    }

    private static List<PushResult> pushResults(JsonNode list, List<String> ids) {
        List<PushResult> out = new ArrayList<>();
        int i = 0;
        for (JsonNode n : list) {
            String msg = text(n, "msg", "message");
            boolean ok = "success".equalsIgnoreCase(text(n, "status"))
                    || (msg != null && msg.toLowerCase(Locale.ROOT).contains("already exists"));
            out.add(new PushResult(ids != null ? ids.get(i) : text(n, "order_id"), ok, msg));
            i++;
        }
        return out;
    }

    private static boolean keyedByOrderId(JsonNode body, List<PushOrder> orders) {
        return orders.stream().anyMatch(o -> body.path(o.orderId()).isObject());
    }

    public Track track(ShipwayAccount account, String orderId) {
        Map<String, Object> request = credentials(account);
        request.put("order_id", orderId);
        JsonNode body = post("/getOrderShipmentDetails", request);
        throwIfFailed(body);
        JsonNode r = body.path("response");
        if (r.isMissingNode() || !r.isObject()) {
            throw new ShipwayException("Shipway sent no tracking details for " + orderId + ".", false);
        }
        return new Track(text(r, "current_status_code"), text(r, "current_status"), text(r, "carrier"), text(r, "time"),
                text(r, "awbno"));
    }

    private JsonNode post(String path, Map<String, Object> body) {
        try {
            // Shipway answers HTTP 401 for any failed call, with the reason in the body: read it rather than throw.
            String raw = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().onStatus(HttpStatusCode::is4xxClientError, (req, res) -> { })
                    .body(String.class);
            return parse(raw);
        } catch (RestClientException e) {
            throw new ShipwayException("Shipway could not be reached (" + e.getClass().getSimpleName() + ").", false);
        }
    }

    private JsonNode get(String path, ShipwayAccount account) {
        try {
            // Shipway lists Username / Password as optional here; they are deliberately not sent, so the licence key never
            // lands in a URL (and so in proxy or server logs).
            String raw = http.get().uri(path).accept(MediaType.APPLICATION_JSON).retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (req, res) -> { }).body(String.class);
            JsonNode body = parse(raw);
            throwIfFailed(body);
            return body;
        } catch (RestClientException e) {
            throw new ShipwayException("Shipway could not be reached (" + e.getClass().getSimpleName() + ").", false);
        }
    }

    private static JsonNode parse(String raw) {
        try {
            return JSON.readTree(raw == null ? "" : raw);
        } catch (Exception e) {
            throw new ShipwayException("Shipway sent an answer that could not be read.", false);
        }
    }

    private static void throwIfFailed(JsonNode body) {
        if (body.isObject() && body.has("status") && !success(body)) {
            String msg = message(body, "the call was refused.");
            String lower = msg.toLowerCase(Locale.ROOT);
            boolean credentials = lower.contains("password") || lower.contains("licen") || lower.contains("username")
                    || lower.contains("email address") || lower.contains("unauthor");
            throw new ShipwayException("Shipway: " + msg, credentials);
        }
    }

    private static boolean success(JsonNode body) {
        return "success".equalsIgnoreCase(body.path("status").asText(""));
    }

    private static String message(JsonNode body, String fallback) {
        String m = text(body, "msg", "message");
        return m == null ? fallback : m;
    }

    private static Map<String, Object> credentials(ShipwayAccount account) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", account.username());
        m.put("password", account.licenceKey());
        return m;
    }

    private static JsonNode firstArray(JsonNode body, String... more) {
        List<String> keys = new ArrayList<>(List.of("couriers", "message", "carriers", "data", "response"));
        keys.addAll(List.of(more));
        for (String key : keys) {
            if (body.path(key).isArray()) {
                return body.path(key);
            }
        }
        return null;
    }

    private static String text(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.get(k);
            if (v != null && !v.isNull() && !v.asText().isBlank()) {
                return v.asText().trim();
            }
        }
        return null;
    }

    private static Integer intValue(JsonNode n, String... keys) {
        String t = text(n, keys);
        if (t == null) {
            return null;
        }
        try {
            return Integer.valueOf(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String cut(String v, int max) {
        if (v == null) {
            return "";
        }
        String t = v.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
