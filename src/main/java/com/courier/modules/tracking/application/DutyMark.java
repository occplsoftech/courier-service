package com.courier.modules.tracking.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * What the phone or browser adds to an In or Out. Everything is optional.
 *
 * @param sessionId Out only: the session it ends, so an Out sent late can never end a newer one
 * @param at        Out only: when it was pressed, for one sent later without internet
 * @param source    {@code APP} or {@code WEB}
 */
public record DutyMark(UUID sessionId, Instant at, BigDecimal lat, BigDecimal lng, Integer accuracyM,
                       String address, String source) {

    public static final DutyMark NONE = new DutyMark(null, null, null, null, null, null, null);
}
