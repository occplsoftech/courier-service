package com.courier.modules.tracking.api.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One delivery person on the live map. {@code lastPoint}/{@code lastSeenAt} are null off duty or before the first point of this duty. */
public record LiveStaffResponse(UUID userId, String name, String mobile, UUID branchId, boolean onDuty,
                                Instant dutyStartedAt, LastPoint lastPoint, Instant lastSeenAt,
                                String currentDrsNumber, int deliveredToday, int pendingToday) {

    public record LastPoint(Instant at, BigDecimal latitude, BigDecimal longitude, Integer accuracyM) { }
}
