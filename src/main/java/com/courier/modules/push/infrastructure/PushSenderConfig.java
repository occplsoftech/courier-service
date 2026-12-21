package com.courier.modules.push.infrastructure;

import com.courier.modules.push.domain.PushSender;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Push is on only when {@code push.fcm.credentials-file} (env {@code FCM_CREDENTIALS_FILE}) names a readable Firebase
 * service-account JSON. Missing, unreadable or broken → {@link NoOpPushSender}, logged once at startup; the server
 * starts either way.
 */
@Slf4j
@Configuration
public class PushSenderConfig {

    @Bean
    public PushSender pushSender(@Value("${push.fcm.credentials-file:}") String credentialsFile,
                                 @Value("${push.fcm.api-base-url:https://fcm.googleapis.com}") String apiBaseUrl,
                                 ObjectMapper objectMapper) {
        return create(credentialsFile, apiBaseUrl, objectMapper,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    static PushSender create(String credentialsFile, String apiBaseUrl, ObjectMapper json, HttpClient http) {
        if (credentialsFile == null || credentialsFile.isBlank()) {
            log.info("Push notifications off: push.fcm.credentials-file / FCM_CREDENTIALS_FILE is not set");
            return new NoOpPushSender();
        }
        Path file = Path.of(credentialsFile.trim());
        if (!Files.isReadable(file)) {
            log.warn("Push notifications off: {} is not a readable file", file);
            return new NoOpPushSender();
        }
        try {
            FcmCredentials credentials = FcmCredentials.load(file, json);
            log.info("Push notifications on: Firebase project {}", credentials.projectId());
            return new FcmPushSender(credentials, json, http, apiBaseUrl);
        } catch (Exception e) {
            log.error("Push notifications off: {} is not a usable Firebase service-account key ({})", file, e.toString());
            return new NoOpPushSender();
        }
    }
}
