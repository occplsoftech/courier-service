package com.courier.modules.push.domain;

import java.util.Map;

/** A notification for one device: shown by the phone (title, body) and handed to the app (data). */
public record PushMessage(String title, String body, Map<String, String> data) {

    public PushMessage {
        data = data == null ? Map.of() : Map.copyOf(data);
    }
}
