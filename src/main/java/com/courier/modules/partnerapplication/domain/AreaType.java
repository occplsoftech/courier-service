package com.courier.modules.partnerapplication.domain;

/** What kind of area the applicant says the office is in. It suggests a location tier; staff choose the tier. */
public enum AreaType {
    AIRPORT("Airport area", LocationTier.TIER_1),
    METRO("Metro city", LocationTier.TIER_2),
    INDUSTRIAL("Industrial belt", LocationTier.TIER_3);

    private final String label;
    private final LocationTier suggestedTier;

    AreaType(String label, LocationTier suggestedTier) {
        this.label = label;
        this.suggestedTier = suggestedTier;
    }

    public String label() {
        return label;
    }

    public LocationTier suggestedTier() {
        return suggestedTier;
    }
}
