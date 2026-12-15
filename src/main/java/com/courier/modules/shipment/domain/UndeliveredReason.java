package com.courier.modules.shipment.domain;

/** Why a delivery attempt failed, as the delivery boy or branch records it. {@link #OTHER} needs a note. */
public enum UndeliveredReason {
    RECEIVER_NOT_AVAILABLE("Receiver not available", true),
    ADDRESS_INCORRECT("Address wrong or incomplete", true),
    REFUSED("Receiver refused", true),
    PREMISES_CLOSED("Premises closed", true),
    RESCHEDULE_REQUESTED("Receiver asked to deliver later"),
    COD_NOT_READY("COD amount not ready"),
    // V178, as in the previous software's Delivery Updation
    CUSTOMER_INSTRUCTION("As per the customer's instruction"),
    HOLD("On hold"),
    MISROUTE("Misrouted"),
    NO_SERVICE("No service"),
    SHIFTED("Receiver shifted", true),
    OTHER("Other");

    private final String label;
    /** Seen at the door: a rider (the app) must upload a photo at the address before recording it. */
    private final boolean needsPhoto;

    UndeliveredReason(String label) {
        this(label, false);
    }

    UndeliveredReason(String label, boolean needsPhoto) {
        this.label = label;
        this.needsPhoto = needsPhoto;
    }

    public boolean needsPhoto() {
        return needsPhoto;
    }

    public String getLabel() {
        return label;
    }
}
