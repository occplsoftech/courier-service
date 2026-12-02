package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.LocationPoint;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LocationService {

    int MAX_BATCH = 100;

    /** One sample as sent by the app. */
    record Sample(Instant at, BigDecimal latitude, BigDecimal longitude,
                  Integer accuracyM, BigDecimal speed, Integer battery) { }

    record IngestResult(int accepted, int dropped) { }

    /**
     * Stores a batch for the signed-in delivery person against their open duty session. Throws 409
     * ({@code NOT_ON_DUTY}) when off duty, 400 for an empty batch or more than {@link #MAX_BATCH}. Invalid
     * samples are dropped, not rejected.
     */
    IngestResult ingest(List<Sample> samples);

    /** Points recorded on the given IST calendar day, oldest first. */
    List<LocationPoint> pointsOn(UUID companyId, UUID userId, LocalDate dayIst);

    /** The most recent point ever recorded for the user, if any (within retention). */
    Optional<LocationPoint> latestPoint(UUID companyId, UUID userId);

    /** Hard-deletes points older than the retention window, in batches; returns the number deleted. */
    long purgeExpired();
}
