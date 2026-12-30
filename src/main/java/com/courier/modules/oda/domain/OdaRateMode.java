package com.courier.modules.oda.domain;

/** How a customer's (or the company's) ODA charge is worked out. The company itself only has {@link #TABLE}. */
public enum OdaRateMode {
    /** Their own distance x weight table. */
    TABLE("Own table"),
    /** The company's rate for the service, plus or minus a percentage. */
    PERCENT("Company rate + or - %"),
    /** Exactly the company's rate: a service set apart from the customer's own "All services" rates. */
    COMPANY("Same as company"),
    /** Never charged ODA. */
    NONE("No ODA");

    private final String label;

    OdaRateMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
