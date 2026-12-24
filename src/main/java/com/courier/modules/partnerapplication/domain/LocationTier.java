package com.courier.modules.partnerapplication.domain;

/** The rollout tier of a franchise's location. Chosen by staff: some cities are both an airport and a metro. */
public enum LocationTier {
    TIER_1("Tier 1 - Airport"),
    TIER_2("Tier 2 - Metro"),
    TIER_3("Tier 3 - Industrial belt");

    private final String label;

    LocationTier(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
