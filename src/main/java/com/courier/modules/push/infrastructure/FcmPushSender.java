package com.courier.modules.push.infrastructure;

import com.courier.modules.push.domain.PushMessage;
import com.courier.modules.push.domain.PushSender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/**
 * Firebase Cloud Messaging HTTP v1 over the JDK HTTP client: an OAuth2 access token from the service-account key
 * (cached until a minute before it expires), then {@code POST /v1/projects/{id}/messages:send} per token.
 *
 * <p>A 404 or an {@code UNREGISTERED} error, or a 400 about the registration token, is {@link Result#INVALID_TOKEN}: the
 * caller forgets that token. Anything else is {@link Result#FAILED} and never thrown.
 */
@Slf4j
public class FcmPushSender implements PushSender {

    static final String ANDROID_CHANNEL = "drs_assigned";

    private final FcmCredentials credentials;
    private final ObjectMapper json;
    private final HttpClient http;
    private final String apiBaseUrl;

    private String accessToken;
    private Instant accessTokenExpiry = Instant.EPOCH;

    FcmPushSender(FcmCredentials credentials, ObjectMapper json, HttpClient http, String apiBaseUrl) {
        this.credentials = credentials;
        this.json = json;
        this.http = http;
        this.apiBaseUrl = apiBaseUrl.endsWith("/") ? apiBaseUrl.substring(0, apiBaseUrl.length() - 1) : apiBaseUrl;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public Result send(String token, PushMessage message) {
        try {
            String bearer = accessToken();
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(apiBaseUrl + "/v1/projects/" + credentials.projectId() + "/messages:send"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + bearer)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload(token, message))))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status / 100 == 2) {
                return Result.SENT;
            }
            String body = response.body() == null ? "" : response.body();
            if (status == 404 || body.contains("UNREGISTERED")
                    || (status == 400 && body.contains("registration token"))) {
                return Result.INVALID_TOKEN;
            }
            if (status == 401) {
                clearAccessToken();
            }
            log.warn("FCM send failed: HTTP {} {}", status, abbreviate(body));
            return Result.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.FAILED;
        } catch (Exception e) {
            log.warn("FCM send failed: {}", e.toString());
            return Result.FAILED;
        }
    }

    ObjectNode payload(String token, PushMessage message) {
        ObjectNode root = json.createObjectNode();
        ObjectNode m = root.putObject("message");
        m.put("token", token);
        m.putObject("notification").put("title", message.title()).put("body", message.body());
        ObjectNode data = m.putObject("data");
        message.data().forEach(data::put);
        ObjectNode android = m.putObject("android");
        android.put("priority", "HIGH");
        android.putObject("notification").put("channel_id", ANDROID_CHANNEL);
        m.putObject("apns").putObject("payload").putObject("aps").put("sound", "default");
        return root;
    }

    private synchronized String accessToken() throws Exception {
        Instant now = Instant.now();
        if (accessToken != null && now.isBefore(accessTokenExpiry)) {
            return accessToken;
        }
        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(credentials.assertion(now.getEpochSecond(), json), StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(credentials.tokenUri()))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("Google OAuth token request failed: HTTP " + response.statusCode() + " "
                    + abbreviate(response.body()));
        }
        JsonNode body = json.readTree(response.body());
        String token = body.path("access_token").asText(null);
        if (token == null) {
            throw new IllegalStateException("Google OAuth token response has no access_token");
        }
        long expiresIn = body.path("expires_in").asLong(3600);
        accessToken = token;
        accessTokenExpiry = now.plusSeconds(Math.max(0, expiresIn - 60));
        return token;
    }

    private synchronized void clearAccessToken() {
        accessToken = null;
        accessTokenExpiry = Instant.EPOCH;
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }
}
