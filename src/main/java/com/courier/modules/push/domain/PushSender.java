package com.courier.modules.push.domain;

/**
 * Sends one push notification to one device token. The FCM adapter is wired only when a Firebase service-account file
 * is configured ({@code push.fcm.credentials-file} / {@code FCM_CREDENTIALS_FILE}); otherwise a no-op sender is used and
 * nothing leaves the server.
 */
public interface PushSender {

    enum Result {
        /** Accepted by the push service. */
        SENT,
        /** The token is dead (app uninstalled, token rotated): stop using it. */
        INVALID_TOKEN,
        /** Anything else (network, quota, server error): keep the token, the push is lost. */
        FAILED,
        /** Push is not configured on this server. */
        DISABLED
    }

    Result send(String token, PushMessage message);

    boolean enabled();
}
