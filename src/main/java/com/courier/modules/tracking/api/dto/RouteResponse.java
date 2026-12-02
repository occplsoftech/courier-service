package com.courier.modules.tracking.api.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** One delivery person's day: GPS trail, duty sessions overlapping the day, and POD capture locations. */
public record RouteResponse(List<RoutePoint> points, List<DutySessionItem> dutySessions, List<PodPointItem> podPoints) {

    public record RoutePoint(Instant at, BigDecimal latitude, BigDecimal longitude) { }

    public record DutySessionItem(Instant startedAt, Instant endedAt, String endReason) { }

    public record PodPointItem(String trackingNumber, Instant capturedAt, BigDecimal latitude, BigDecimal longitude) { }
}
