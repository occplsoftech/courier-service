package com.courier.modules.shipment.domain;

/**
 * How a shipment was booked (V233): one of the booking screens, or something the system booked itself. Edit opens the
 * screen the shipment was booked on.
 */
public enum BookedVia {
    SHIPMENT_BOOKING(true),
    BUSINESS_BOOKING(true),
    MSRTC(true),
    QUICK(true),
    CASH(true),
    CREDIT(true),
    /** International export / import booking (V261), from its own screen: the airway number is the shipment number. Not
     *  editable on a domestic booking screen, and no domestic booking may claim it. */
    INTERNATIONAL(false),
    BULK(false),
    PORTAL(false),
    PARTNER_API(false),
    OLD_SOFTWARE(false);

    private final boolean screen;

    BookedVia(boolean screen) {
        this.screen = screen;
    }

    /** A booking screen (staff typed it there); false for what the system books. */
    public boolean isScreen() {
        return screen;
    }

    /** Booked at a price agreed outside the rate card (the customer's portal quote, the old software): an edit keeps it. */
    public boolean keepsPrice() {
        return this == PORTAL || this == OLD_SOFTWARE;
    }

    /**
     * The booking screen that edits {@code shipment}. {@code itemRows} and {@code lines} say whether a smaller screen
     * can show all of it; {@code crossing} whether it was booked through other branches.
     */
    public static BookedVia editScreen(Shipment shipment, int itemRows, boolean crossing, ShipmentCharge charge) {
        if (shipment.getFlowType() == FlowType.MSRTC) {
            return MSRTC;
        }
        boolean client = shipment.getBusinessCustomerId() != null;
        BookedVia via = shipment.getBookedVia();
        if (via == QUICK) {
            // Quick Booking has one parcel row and a credit client.
            return client && itemRows <= 1 ? QUICK : client ? CREDIT : CASH;
        }
        // Shipment Booking and Cash show a customer as well, so one added later does not move the shipment to another screen.
        if (via == SHIPMENT_BOOKING || via == CASH) {
            return via;
        }
        if (via == BUSINESS_BOOKING) {
            return client ? BUSINESS_BOOKING : SHIPMENT_BOOKING;
        }
        if (via == null && onlyOnShipmentBooking(shipment, crossing, charge)) {
            return client ? BUSINESS_BOOKING : SHIPMENT_BOOKING;
        }
        return client ? CREDIT : CASH;
    }

    /** Shipment Booking always sets the invoice value, and alone has these options. */
    private static boolean onlyOnShipmentBooking(Shipment s, boolean crossing, ShipmentCharge charge) {
        return s.getInvoiceValue() != null || s.isAppointmentDelivery() || s.getDeliveryType() == DeliveryType.OFFICE || crossing
                || charge != null && (positive(charge.getDoorDeliveryCharge()) || positive(charge.getAppointmentDeliveryCharge()));
    }

    private static boolean positive(java.math.BigDecimal v) {
        return v != null && v.signum() > 0;
    }
}
