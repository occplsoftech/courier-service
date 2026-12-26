package com.courier.modules.forwarding.shipway.infrastructure;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Reads the times Shipway passes on: each courier writes its own format, in Indian time. */
public final class ShipwayTimes {

    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final List<DateTimeFormatter> FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME);

    private ShipwayTimes() {
    }

    /** Null when it is empty or in a format not known here. */
    public static LocalDateTime parse(String time) {
        if (time == null || time.isBlank()) {
            return null;
        }
        String v = time.trim();
        try {
            return OffsetDateTime.parse(v).atZoneSameInstant(INDIA).toLocalDateTime();
        } catch (RuntimeException ignored) {
            // try the plain formats
        }
        for (DateTimeFormatter f : FORMATS) {
            try {
                return LocalDateTime.parse(v, f);
            } catch (RuntimeException ignored) {
                // next format
            }
        }
        return null;
    }

    /** As an ISO instant, or as sent when it cannot be read. */
    public static String iso(String time) {
        LocalDateTime t = parse(time);
        return t == null ? time : t.atZone(INDIA).toInstant().toString();
    }
}
