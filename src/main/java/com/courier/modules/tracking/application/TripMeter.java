package com.courier.modules.tracking.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Estimates how far a delivery person rode, and how long they stood still, from the points their phone sent. */
public final class TripMeter {

    static final int MAX_ACCURACY_M = 100;
    static final double MAX_SPEED_MPS = 120 / 3.6;
    static final double WAIT_RADIUS_M = 100;
    static final long WAIT_MIN_SECONDS = 300;
    /** The app sends a point at least every 4 minutes on duty; longer without one means nobody knows what happened. */
    static final long MAX_GAP_SECONDS = 900;
    /** Less than this is the position wobbling, not a move. */
    static final double MIN_STEP_M = 25;
    private static final double EARTH_M = 6_371_000;

    public record Point(Instant at, double lat, double lng, Integer accuracyM) { }

    public record Trip(int distanceM, int waitingSeconds) { }

    private TripMeter() {
    }

    /** @param points oldest first */
    public static Trip measure(List<Point> points) {
        List<Point> good = plausible(points);
        double metres = 0;
        long waiting = 0;
        Point step = null;       // where the last counted move ended
        Point anchor = null;     // where the current stop, if it is one, began
        Point last = null;
        for (Point p : good) {
            if (last == null || seconds(last, p) > MAX_GAP_SECONDS) {
                waiting += stop(anchor, last);
                step = p;
                anchor = p;
            } else {
                double moved = metres(step, p);
                if (moved >= MIN_STEP_M) {
                    metres += moved;
                    step = p;
                }
                if (metres(anchor, p) > WAIT_RADIUS_M) {
                    waiting += stop(anchor, last);
                    anchor = p;
                }
            }
            last = p;
        }
        waiting += stop(anchor, last);
        return new Trip((int) Math.round(metres), (int) waiting);
    }

    private static long stop(Point from, Point to) {
        long s = from == null || to == null ? 0 : seconds(from, to);
        return s >= WAIT_MIN_SECONDS ? s : 0;
    }

    /**
     * Drops inexact points and jumps nobody can ride. When the two points after the very first agree with each other
     * but not with it, the first was the wrong one (a phone often starts with an old position).
     */
    private static List<Point> plausible(List<Point> points) {
        List<Point> out = new ArrayList<>();
        Point jumped = null;
        for (Point p : points) {
            if (p.accuracyM() != null && p.accuracyM() > MAX_ACCURACY_M) {
                continue;
            }
            Point prev = out.isEmpty() ? null : out.get(out.size() - 1);
            if (prev == null || reachable(prev, p)) {
                out.add(p);
                jumped = null;
            } else if (out.size() == 1 && jumped != null && reachable(jumped, p)) {
                out.clear();
                out.add(jumped);
                out.add(p);
                jumped = null;
            } else {
                jumped = p;
            }
        }
        return out;
    }

    private static boolean reachable(Point a, Point b) {
        return metres(a, b) <= MAX_SPEED_MPS * Math.max(1, seconds(a, b)) + MIN_STEP_M;
    }

    private static long seconds(Point a, Point b) {
        return Duration.between(a.at(), b.at()).toSeconds();
    }

    private static double metres(Point a, Point b) {
        double dLat = Math.toRadians(b.lat() - a.lat());
        double dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat())) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
