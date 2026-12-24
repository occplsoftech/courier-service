package com.courier.modules.forwarding.shipway.infrastructure;

import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.customerportal.rates.domain.ConnectionTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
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

    /** {@code scans} newest first; {@code location}: the newest scan that names a place. */
    public record Track(String code, String text, String carrier, String time, String awb, String location, String expectedOn,
                        String trackingUrl, List<Scan> scans) {

        public Track(String code, String text, String carrier, String time, String awb) {
            this(code, text, carrier, time, awb, null, null, null, List.of());
        }
    }

    /** One scan by the courier; {@code time} as the courier wrote it. */
    public record Scan(String time, String location, String status) {
    }

    private static final int MAX_PUSH = 100;
    private static final int MAX_SCANS = 60;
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

    /** java.net.http, not HttpURLConnection: on a 401 to a POST, HttpURLConnection hands back no body, and Shipway puts
     *  the reason for every refusal (low balance, bad login, unknown carrier) in a 401's body. */
    private static JdkClientHttpRequestFactory timeouts(int ms) {
        java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofMillis(ms)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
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
        // One call per shipment to PushOrderData: Shipway's bulk /pushOrders answers our real login with an empty body,
        // while PushOrderData always answers {"status","message"} as documented.
        List<PushResult> out = new ArrayList<>();
        for (PushOrder o : orders) {
            Map<String, Object> request = credentials(account);
            request.put("order_id", o.orderId());
            request.put("carrier_id", o.carrierId());
            request.put("awb", o.awb());
            request.put("first_name", cut(o.firstName(), 35));
            request.put("last_name", cut(o.lastName(), 35));
            request.put("email", o.email());
            request.put("phone", o.phone());
            request.put("products", cut(o.products(), 35));
            request.put("company", cut(o.company(), 35));
            request.put("shipment_type", 1);
            out.add(pushOne(o.orderId(), post("/PushOrderData", request)));
        }
        return out;
    }

    private static PushResult pushOne(String orderId, JsonNode body) {
        if (!body.isObject() || !body.has("status")) {
            return new PushResult(orderId, false, body.isMissingNode() || body.isNull() || body.asText("").isBlank()
                    ? "Shipway sent an empty answer." : "Shipway answered in an unknown shape.");
        }
        String msg = message(body, success(body) ? "Pushed to Shipway." : "the push was refused.");
        String lower = msg.toLowerCase(Locale.ROOT);
        // Shipway already has this order ("Order already exists.", "Order is already pushed"): it is tracking it.
        if (success(body) || lower.contains("already exist") || lower.contains("already pushed")) {
            return new PushResult(orderId, true, msg);
        }
        if (credentialsMessage(msg)) {
            throw new ShipwayException("Shipway: " + msg, true);
        }
        return new PushResult(orderId, false, msg);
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
        List<Scan> scans = scans(r.path("scan"));
        JsonNode extra = r.path("extra_fields");
        String location = scans.stream().map(Scan::location).filter(java.util.Objects::nonNull).findFirst()
                .orElseGet(() -> text(extra, "lastCenterName"));
        return new Track(text(r, "current_status_code"), text(r, "current_status"), text(r, "carrier"), text(r, "time"),
                text(r, "awbno"), location, text(extra, "expected_delivery_date"), text(r, "tracking_url"), scans);
    }

    /** Newest first when every time can be read; otherwise in the order Shipway sent them. */
    private static List<Scan> scans(JsonNode list) {
        List<Scan> out = new ArrayList<>();
        if (list.isArray()) {
            for (JsonNode n : list) {
                Scan s = new Scan(text(n, "time"), text(n, "location"), text(n, "status_detail", "status"));
                if (s.status() != null || s.location() != null) {
                    out.add(s);
                }
            }
        }
        if (out.stream().allMatch(s -> ShipwayTimes.parse(s.time()) != null)) {
            out.sort(java.util.Comparator.comparing((Scan s) -> ShipwayTimes.parse(s.time())).reversed());
        }
        return out.size() > MAX_SCANS ? List.copyOf(out.subList(0, MAX_SCANS)) : out;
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
            throw new ShipwayException("Shipway: " + msg, credentialsMessage(msg));
        }
    }

    private static boolean credentialsMessage(String msg) {
        String lower = msg.toLowerCase(Locale.ROOT);
        return lower.contains("password") || lower.contains("licen") || lower.contains("username")
                || lower.contains("email address") || lower.contains("unauthor") || lower.contains("not aurthor")
                || lower.contains("not author");
    }

    private static boolean success(JsonNode body) {
        return "success".equalsIgnoreCase(body.path("status").asText(""));
    }

    /** Shipway's {@code details} when it gives one (it names the real reason under a generic "Not Authorized"). */
    private static String message(JsonNode body, String fallback) {
        String details = text(body, "details");
        if (details != null && !details.isBlank()) {
            return details.trim();
        }
        String m = text(body, "msg", "message");
        return m == null ? fallback : m;
    }

    private static Map<String, Object> credentials(ShipwayAccount account) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", account.username());
        m.put("password", account.licenceKey());
        return m;
    }

    private static JsonNode firstArray(JsonNode body) {
        for (String key : List.of("couriers", "message", "carriers", "data", "response")) {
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
