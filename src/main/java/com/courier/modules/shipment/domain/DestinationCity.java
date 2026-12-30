package com.courier.modules.shipment.domain;

/**
 * The destination's city alone, as every report shows it. A booking saves "area, city" ("Bibvewadi, Pune City"), which labels and
 * tracking need; a report shows "Pune City". An international booking saves "city, country" and is shown whole.
 */
public final class DestinationCity {

    /** The same rule in SQL, for a query whose shipments table is {@code s}. */
    public static final String SQL =
            "(CASE WHEN s.booked_via = 'INTERNATIONAL' THEN s.to_city ELSE TRIM(SUBSTRING_INDEX(s.to_city, ',', -1)) END)";

    private DestinationCity() {
    }

    /**
     * A city in the city master's spelling, "Pune City": bookings also hold it as typed or imported ("PUNE CITY", "pune city"), and a
     * report must not show one city two ways. Only capitals change, so the database still matches it when it is used as a filter.
     */
    public static String spelled(String city) {
        if (city == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(city.length());
        boolean start = true;
        for (char ch : city.toCharArray()) {
            out.append(start ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
            start = !Character.isLetter(ch) && ch != '\'' && ch != '\u2019';
        }
        return out.toString();
    }

    public static String of(Shipment shipment) {
        String saved = shipment.getToCity();
        return saved == null || shipment.isInternational() ? saved : saved.substring(saved.lastIndexOf(',') + 1).trim();
    }
}
