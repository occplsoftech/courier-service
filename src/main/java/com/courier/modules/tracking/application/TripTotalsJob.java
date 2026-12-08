package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.modules.tracking.domain.LocationPointRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Saves the distance and waiting time of delivery people on their session, because the points are purged after 30 days
 * and the report must not read them. Every half hour for sessions still open or just ended; every night for the last
 * 3 days, as a phone without internet sends its points late.
 */
@Component
@RequiredArgsConstructor
public class TripTotalsJob {

    static final Duration LATE_POINTS = Duration.ofDays(3);
    /** A session lasts at most 16 h. */
    private static final Duration LONGEST = Duration.ofHours(17);

    private final DutySessionRepository sessions;
    private final LocationPointRepository points;

    @Scheduled(fixedDelayString = "1800000", initialDelayString = "300000")
    public void recent() {
        measure(Duration.ofHours(1));
    }

    @Scheduled(cron = "0 20 2 * * *", zone = "Asia/Kolkata")
    public void lastDays() {
        measure(LATE_POINTS);
    }

    void measure(Duration endedWithin) {
        Instant endedAfter = Instant.now().minus(endedWithin);
        for (byte[] id : sessions.findIdsToMeasure(endedAfter.minus(LONGEST), endedAfter)) {
            TripMeter.Trip trip = TripMeter.measure(points.findFixes(id).stream()
                    .map(f -> new TripMeter.Point(f.getRecordedAt(), f.getLat().doubleValue(), f.getLng().doubleValue(),
                            f.getAccuracyM())).toList());
            sessions.saveTrip(id, trip.distanceM(), trip.waitingSeconds());
        }
    }
}
