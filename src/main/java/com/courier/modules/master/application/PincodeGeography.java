package com.courier.modules.master.application;

/**
 * The Area/City/District names already on file for a pincode — read-only, no postal
 * directory call and no row created if a link is missing. Distinct from
 * {@link PincodeAreaLookupResult}, which can create master rows and is gated accordingly;
 * this is what a printed document (a consignment note's booking/delivery pincode line)
 * needs, safe for any authenticated company user to read. {@code regionalZoneName}: the pincode's pricing region
 * (V171), null when none is set. In Maharashtra a pincode's city is its taluka (V141).
 */
public record PincodeGeography(String pincodeName, String areaName, String cityName, String districtName, String stateName,
                               String regionalZoneName) {

    /** Without the regional zone: callers that print or price only need the place names. */
    public PincodeGeography(String pincodeName, String areaName, String cityName, String districtName, String stateName) {
        this(pincodeName, areaName, cityName, districtName, stateName, null);
    }
}
