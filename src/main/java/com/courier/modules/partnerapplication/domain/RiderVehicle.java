package com.courier.modules.partnerapplication.domain;

/** What a delivery partner rides. A motor vehicle needs a driving licence. */
public enum RiderVehicle {
    BICYCLE("Bicycle", false),
    MOTORCYCLE("Motorcycle / scooter", true),
    ELECTRIC("Electric two-wheeler", false),
    THREE_WHEELER("Three-wheeler", true),
    VAN("Van / mini truck", true),
    NONE("No vehicle", false);

    private final String label;
    private final boolean needsLicence;

    RiderVehicle(String label, boolean needsLicence) {
        this.label = label;
        this.needsLicence = needsLicence;
    }

    public String label() {
        return label;
    }

    public boolean needsLicence() {
        return needsLicence;
    }
}
