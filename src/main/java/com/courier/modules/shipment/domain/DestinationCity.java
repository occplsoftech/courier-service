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

    public static String of(Shipment shipment) {
        String saved = shipment.getToCity();
        return saved == null || shipment.isInternational() ? saved : saved.substring(saved.lastIndexOf(',') + 1).trim();
    }
}
