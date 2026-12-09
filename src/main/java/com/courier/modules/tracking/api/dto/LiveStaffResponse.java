package com.courier.modules.tracking.api.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One person on the live map: a delivery person (on duty or not) or another staff member who is In.
 * {@code lastPoint}/{@code lastSeenAt} are null off duty or before the first point of this session.
 *
 * @param kind        DELIVERY or STAFF
 * @param designation STAFF only
 * @param placeName   STAFF only: branch or hub, null for head office
 * @param inSource    APP or WEB: how the open session was started; null off duty
 * @param inLatitude  where the open session was started, when known (a pin for someone In on the website)
 */
public record LiveStaffResponse(UUID userId, String name, String mobile, UUID branchId, boolean onDuty,
                                Instant dutyStartedAt, LastPoint lastPoint, Instant lastSeenAt,
                                String currentDrsNumber, int deliveredToday, int pendingToday,
                                String kind, String designation, String placeName, String inSource,
                                BigDecimal inLatitude, BigDecimal inLongitude) {

    public static final String DELIVERY = "DELIVERY";
    public static final String STAFF = "STAFF";

    public record LastPoint(Instant at, BigDecimal latitude, BigDecimal longitude, Integer accuracyM) { }
}
