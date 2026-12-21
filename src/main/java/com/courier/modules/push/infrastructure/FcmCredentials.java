package com.courier.modules.push.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * The parts of a Google service-account JSON key (Firebase console → Project settings → Service accounts → Generate new
 * private key) that FCM needs: project id, client e-mail, private key and token URI. Signs the OAuth2 JWT assertion
 * itself (RS256 with the JDK), so no Google library is needed.
 */
record FcmCredentials(String projectId, String clientEmail, PrivateKey privateKey, String tokenUri) {

    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";

    static FcmCredentials load(Path file, ObjectMapper json) throws IOException, GeneralSecurityException {
        JsonNode root = json.readTree(Files.readString(file, StandardCharsets.UTF_8));
        String projectId = text(root, "project_id");
        String clientEmail = text(root, "client_email");
        String pem = text(root, "private_key");
        if (projectId == null || clientEmail == null || pem == null) {
            throw new IOException("Not a service-account key: project_id, client_email and private_key are required");
        }
        String tokenUri = text(root, "token_uri");
        return new FcmCredentials(projectId, clientEmail, parseKey(pem), tokenUri == null ? DEFAULT_TOKEN_URI : tokenUri);
    }

    /** A signed JWT asking for an FCM access token, valid one hour from {@code nowSeconds}. */
    String assertion(long nowSeconds, ObjectMapper json) throws GeneralSecurityException, IOException {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        var claims = json.createObjectNode()
                .put("iss", clientEmail).put("scope", SCOPE).put("aud", tokenUri)
                .put("iat", nowSeconds).put("exp", nowSeconds + 3600);
        String body = b64.encodeToString(json.writeValueAsBytes(claims));
        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initSign(privateKey);
        rsa.update((header + "." + body).getBytes(StandardCharsets.US_ASCII));
        return header + "." + body + "." + b64.encodeToString(rsa.sign());
    }

    private static PrivateKey parseKey(String pem) throws GeneralSecurityException {
        String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }

    private static String text(JsonNode root, String field) {
        JsonNode n = root.get(field);
        return n == null || n.isNull() || n.asText().isBlank() ? null : n.asText();
    }

    @Override
    public String toString() {
        return "FcmCredentials(projectId=%s, clientEmail=%s)".formatted(projectId, clientEmail);
    }
}
