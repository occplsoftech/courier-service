package com.courier.modules.tracking.application;

import com.courier.modules.tracking.application.TripMeter.Point;
import com.courier.modules.tracking.application.TripMeter.Trip;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class TripMeterTest {

    private static final Instant T0 = Instant.parse("2026-12-04T05:00:00Z");
    /** Degrees of latitude in one metre. */
    private static final double M = 1 / 111_195.0;

    private static Point p(int seconds, double metresNorth, Integer accuracy) {
        return new Point(T0.plusSeconds(seconds), 18.5 + metresNorth * M, 73.85, accuracy);
    }

    @Test
    void addsUpARide() {
        // 600 m a minute (36 km/h) for 10 minutes
        List<Point> ride = new ArrayList<>();
        for (int i = 0; i <= 10; i++) ride.add(p(i * 60, i * 600, 10));
        Trip t = TripMeter.measure(ride);
        assertThat(t.distanceM()).isCloseTo(6000, within(10));
        assertThat(t.waitingSeconds()).isZero();
    }

    @Test
    void ignoresInexactPointsAndImpossibleJumps() {
        Trip t = TripMeter.measure(List.of(p(0, 0, 10), p(60, 600, 10), p(90, 3000, 500), p(100, 9000, 10), p(120, 1200, 10)));
        assertThat(t.distanceM()).isCloseTo(1200, within(5));
    }

    @Test
    void aWrongFirstPointDoesNotHideTheWholeRide() {
        List<Point> ride = new ArrayList<>(List.of(p(0, 900_000, 10)));
        for (int i = 1; i <= 10; i++) ride.add(p(i * 60, i * 600, 10));
        assertThat(TripMeter.measure(ride).distanceM()).isCloseTo(5400, within(10));
    }

    @Test
    void standingStillIsWaitingFromFiveMinutesAndNoDistance() {
        List<Point> still = new ArrayList<>();
        for (int i = 0; i <= 10; i++) still.add(p(i * 60, i % 2 * 15, 10));
        Trip t = TripMeter.measure(still);
        assertThat(t.waitingSeconds()).isEqualTo(600);
        assertThat(t.distanceM()).isLessThan(20);
        assertThat(TripMeter.measure(still.subList(0, 5)).waitingSeconds()).isZero();
    }

    @Test
    void aLongGapIsNeitherWaitingNorARide() {
        Trip t = TripMeter.measure(List.of(p(0, 0, 10), p(60, 0, 10), p(3660, 0, 10), p(3720, 0, 10)));
        assertThat(t.waitingSeconds()).isZero();
        Trip moved = TripMeter.measure(List.of(p(0, 0, 10), p(3600, 5000, 10)));
        assertThat(moved.distanceM()).isZero();
    }

    @Test
    void nothingToMeasure() {
        assertThat(TripMeter.measure(List.of())).isEqualTo(new Trip(0, 0));
        assertThat(TripMeter.measure(List.of(p(0, 0, null)))).isEqualTo(new Trip(0, 0));
    }
}
