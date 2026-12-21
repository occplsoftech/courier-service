package com.courier.modules.push.infrastructure;

import com.courier.modules.push.domain.PushMessage;
import com.courier.modules.push.domain.PushSender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** FCM HTTP v1 against a local fake of Google's token endpoint and the FCM send endpoint. */
class FcmPushSenderTest {

    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private String base;
    private KeyPair keys;
    private final AtomicInteger tokenCalls = new AtomicInteger();
    private final List<String> assertions = new CopyOnWriteArrayList<>();
    private final List<String> sends = new CopyOnWriteArrayList<>();
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private final AtomicReference<int[]> sendStatus = new AtomicReference<>(new int[]{200});
    private final AtomicReference<String> sendBody = new AtomicReference<>("{\"name\":\"projects/p/messages/1\"}");

    @TempDir
    Path dir;

    @BeforeEach
    void start() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        keys = gen.generateKeyPair();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", ex -> {
            tokenCalls.incrementAndGet();
            String form = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            for (String kv : form.split("&")) {
                if (kv.startsWith("assertion=")) assertions.add(URLDecoder.decode(kv.substring(10), StandardCharsets.UTF_8));
            }
            reply(ex, 200, "{\"access_token\":\"ya29.test\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
        });
        server.createContext("/v1/projects/demo-project/messages:send", ex -> {
            authHeaders.add(ex.getRequestHeaders().getFirst("Authorization"));
            sends.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, sendStatus.get()[0], sendBody.get());
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    private Path credentialsFile() throws IOException {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keys.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Map<String, String> sa = Map.of("type", "service_account", "project_id", "demo-project",
                "client_email", "push@demo-project.iam.gserviceaccount.com", "private_key", pem,
                "token_uri", base + "/token");
        Path file = dir.resolve("fcm.json");
        Files.writeString(file, json.writeValueAsString(sa));
        return file;
    }

    private PushSender sender() throws IOException {
        return PushSenderConfig.create(credentialsFile().toString(), base, json, HttpClient.newHttpClient());
    }

    private static PushMessage message() {
        return new PushMessage("New DRS assigned", "DRS1 · 2 shipments", Map.of("type", "DRS_ASSIGNED", "drsNumber", "DRS1"));
    }

    @Test
    @DisplayName("a configured file turns push on; sends with a Bearer token from a signed service-account JWT")
    void sendsWithAccessToken() throws Exception {
        PushSender sender = sender();
        assertThat(sender).isInstanceOf(FcmPushSender.class);
        assertThat(sender.enabled()).isTrue();

        assertThat(sender.send("device-token-1", message())).isEqualTo(PushSender.Result.SENT);
        assertThat(sender.send("device-token-2", message())).isEqualTo(PushSender.Result.SENT);

        assertThat(tokenCalls.get()).as("access token cached").isEqualTo(1);
        assertThat(authHeaders).containsOnly("Bearer ya29.test");
        JsonNode m = json.readTree(sends.get(0)).path("message");
        assertThat(m.path("token").asText()).isEqualTo("device-token-1");
        assertThat(m.path("notification").path("title").asText()).isEqualTo("New DRS assigned");
        assertThat(m.path("notification").path("body").asText()).isEqualTo("DRS1 · 2 shipments");
        assertThat(m.path("data").path("type").asText()).isEqualTo("DRS_ASSIGNED");
        assertThat(m.path("data").path("drsNumber").asText()).isEqualTo("DRS1");
        assertThat(m.path("android").path("priority").asText()).isEqualTo("HIGH");

        String[] jwt = assertions.get(0).split("\\.");
        JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(jwt[1]));
        assertThat(claims.path("iss").asText()).isEqualTo("push@demo-project.iam.gserviceaccount.com");
        assertThat(claims.path("scope").asText()).isEqualTo("https://www.googleapis.com/auth/firebase.messaging");
        assertThat(claims.path("aud").asText()).isEqualTo(base + "/token");
        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initVerify(keys.getPublic());
        rsa.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(rsa.verify(Base64.getUrlDecoder().decode(jwt[2]))).as("JWT signed with the key").isTrue();
    }

    @Test
    @DisplayName("404 / UNREGISTERED means the token is dead")
    void unregisteredIsInvalid() throws Exception {
        PushSender sender = sender();
        sendStatus.set(new int[]{404});
        sendBody.set("{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\",\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}");

        assertThat(sender.send("old", message())).isEqualTo(PushSender.Result.INVALID_TOKEN);
    }

    @Test
    @DisplayName("a 400 about the registration token means the token is dead")
    void badTokenIsInvalid() throws Exception {
        PushSender sender = sender();
        sendStatus.set(new int[]{400});
        sendBody.set("{\"error\":{\"code\":400,\"message\":\"The registration token is not a valid FCM registration token\","
                + "\"status\":\"INVALID_ARGUMENT\"}}");

        assertThat(sender.send("junk", message())).isEqualTo(PushSender.Result.INVALID_TOKEN);
    }

    @Test
    @DisplayName("a server error is a failure, not a dead token, and is never thrown")
    void serverErrorIsFailure() throws Exception {
        PushSender sender = sender();
        sendStatus.set(new int[]{503});
        sendBody.set("{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}");

        assertThat(sender.send("tok", message())).isEqualTo(PushSender.Result.FAILED);
    }

    @Test
    @DisplayName("no file, a missing file or a broken file: push stays off and startup goes on")
    void offWhenNotConfigured() throws Exception {
        assertThat(PushSenderConfig.create("", base, json, HttpClient.newHttpClient())).isInstanceOf(NoOpPushSender.class);
        assertThat(PushSenderConfig.create(null, base, json, HttpClient.newHttpClient())).isInstanceOf(NoOpPushSender.class);
        assertThat(PushSenderConfig.create(dir.resolve("missing.json").toString(), base, json, HttpClient.newHttpClient()))
                .isInstanceOf(NoOpPushSender.class);
        Path broken = dir.resolve("broken.json");
        Files.writeString(broken, "{\"project_id\":\"x\"}");
        PushSender off = PushSenderConfig.create(broken.toString(), base, json, HttpClient.newHttpClient());
        assertThat(off).isInstanceOf(NoOpPushSender.class);
        assertThat(off.enabled()).isFalse();
        assertThat(off.send("tok", message())).isEqualTo(PushSender.Result.DISABLED);
        assertThat(tokenCalls.get()).isZero();
        assertThat(sends).isEmpty();
    }
}
