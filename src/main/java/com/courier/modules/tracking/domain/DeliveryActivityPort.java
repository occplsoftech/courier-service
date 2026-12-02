package com.courier.modules.tracking.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the live map needs from delivery work. This module owns the interface; {@code modules/shipment} supplies the adapter. */
public interface DeliveryActivityPort {

    /** A delivery person's run for one IST day: latest run number still open (null if none), delivered and pending parcels. */
    record DayCounts(String currentDrsNumber, int delivered, int pending) { }

    /** Where a proof-of-delivery photo was captured. */
    record PodPoint(String trackingNumber, Instant capturedAt, BigDecimal latitude, BigDecimal longitude) { }

    /** Counts per user for runs assigned on the IST day (same source as {@code /me/drs}). Users with no runs are absent. */
    Map<UUID, DayCounts> countsOn(UUID companyId, Collection<UUID> userIds, LocalDate dayIst);

    /** POD capture points on the IST day for shipments assigned to the user, oldest first; captures without a location are skipped. */
    List<PodPoint> podPointsOn(UUID companyId, UUID userId, LocalDate dayIst);
}
