package com.courier.modules.partnerapplication.domain;

/** What someone applied to be. The prefix starts the reference number; all three share one counter. */
public enum PartnerApplicationKind {
    FRANCHISE("FR", "Franchise partner"),
    RIDER("RD", "Delivery partner"),
    BUSINESS_CLIENT("BC", "Business client");

    private final String prefix;
    private final String label;

    PartnerApplicationKind(String prefix, String label) {
        this.prefix = prefix;
        this.label = label;
    }

    public String prefix() {
        return prefix;
    }

    public String label() {
        return label;
    }
}
