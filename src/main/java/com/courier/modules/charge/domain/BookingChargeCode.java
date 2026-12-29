package com.courier.modules.charge.domain;

/**
 * The charges a booking clerk can add from the Charges Master (V192). Freight, ODA, fuel surcharge and FOV are not here:
 * the rate card and the pincode decide those.
 */
public enum BookingChargeCode {
    HANDLING("Handling Charges"),
    PICKUP("Pick up Charges"),
    DELIVERY("Delivery Charges"),
    AWB("AWB Charges"),
    GREEN_TAX("Green Tax"),
    /** On a customer's booking only when it is a reverse pickup (owner, 2026-12-29), like the packing charge below. */
    REVERSE_PICKUP("Reverse Pick Up Charges"),
    REVERSE_PACKING("Reverse Pick Up Packing Charges"),
    /** Cash on delivery: % of the amount collected or the minimum, whichever is higher. */
    COD("COD"),
    OTHER("Other Charges"),
    INSURANCE("Insurance Charges"),
    APPOINTMENT("Appointment Charges"),
    TO_PAY("To-Pay Charges"),
    /** Charged when the delivery person records the installation a portal customer asked for (V218). */
    INSTALLATION("Installation Charges"),
    /** Not a clerk charge: the customer's automatic fuel surcharge, kept as a booking line (V195). */
    FUEL("Fuel Surcharge", false);

    private final String label;
    private final boolean clerk;

    BookingChargeCode(String label) {
        this(label, true);
    }

    BookingChargeCode(String label, boolean clerk) {
        this.label = label;
        this.clerk = clerk;
    }

    public String label() {
        return label;
    }

    /** A charge the clerk ticks (a Charges Master row); false for the automatic ones kept only as booking lines. */
    public boolean clerk() {
        return clerk;
    }

    /** The Charges Master rows, in order. */
    public static java.util.List<BookingChargeCode> clerkCodes() {
        return java.util.Arrays.stream(values()).filter(BookingChargeCode::clerk).toList();
    }
}
