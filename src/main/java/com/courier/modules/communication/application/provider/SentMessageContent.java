package com.courier.modules.communication.application.provider;

import java.util.function.Supplier;

/**
 * Marks the messages sent inside {@link #hidden} as secret: the sent-message log (V268) records who, when, which
 * channel and whether it went, but not the subject or text. Use it around one-time codes and sign-in links, which
 * anyone reading the log could otherwise use.
 */
public final class SentMessageContent {

    private static final ThreadLocal<Boolean> HIDDEN = new ThreadLocal<>();

    private SentMessageContent() {
    }

    public static <T> T hidden(Supplier<T> send) {
        Boolean before = HIDDEN.get();
        HIDDEN.set(Boolean.TRUE);
        try {
            return send.get();
        } finally {
            if (before == null) HIDDEN.remove(); else HIDDEN.set(before);
        }
    }

    public static void hidden(Runnable send) {
        hidden(() -> {
            send.run();
            return null;
        });
    }

    /** True inside {@link #hidden}. */
    public static boolean isHidden() {
        return Boolean.TRUE.equals(HIDDEN.get());
    }
}
