package com.courier.modules.master.infrastructure;

import java.util.Locale;

/**
 * The city to show for a pincode. The city master mostly holds talukas, and in places single localities: 122016 is under the city
 * "Industrial Complex Dundahera" (it is Gurgaon), Kolhapur's own pincodes are under "Karvir", Bhopal's under "Huzur". Rates and zones
 * hang on those city records, so they stay as they are; only the name a booking saves and prints is corrected here.
 * {@code R__shipments_destination_city.sql} holds the same rule for bookings already saved: change both together.
 */
final class PincodeCityName {

    private PincodeCityName() {
    }

    static String of(String pincode, String ownName, String city, String district) {
        if (within(pincode, 122001, 122018)) {
            return "Gurgaon";
        }
        if (within(pincode, 416001, 416012)) {
            return "Kolhapur";
        }
        // "Bhopal", "Gwalior Fort": the pincode is in the district's own town, though its city record does not say so.
        String own = lower(ownName);
        String town = lower(district);
        boolean districtTown = !town.isEmpty() && (own.equals(town) || own.startsWith(town + " ")) && !lower(city).contains(town);
        return districtTown ? district.trim() : city.trim();
    }

    private static boolean within(String pincode, int from, int to) {
        if (pincode == null || !pincode.trim().matches("[1-9][0-9]{5}")) {
            return false;
        }
        int code = Integer.parseInt(pincode.trim());
        return code >= from && code <= to;
    }

    private static String lower(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
    }
}
