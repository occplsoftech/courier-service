package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.BookedVia;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentPayment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which fields of a shipment an edit may not change and why, and what the person editing must know first. The edit screen
 * shows both, and {@code ShipmentServiceImpl.update} refuses a change to a locked field.
 */
final class ShipmentEditRules {

    static final String NUMBER = "shipmentNumber";
    static final String BRANCH = "bookingBranchId";
    static final String CLIENT = "businessCustomerId";
    static final String PAYMENT_MODE = "paymentModeId";
    static final String PAYMENT_METHOD = "paymentMethod";
    static final String COD_AMOUNT = "codAmount";
    /** Every charge that makes up the amount (rate, other charges, Charges Master lines, ODA, FOV). */
    static final String CHARGES = "charges";
    static final String FINAL_AMOUNT = "finalAmount";
    /** Anything that would change the total, typed or through weight, pincode or service. */
    static final String AMOUNT = "amount";
    static final String CROSSING = "crossing";
    static final String DELIVERY_BRANCH = "deliveryBranchId";
    static final String EWAY_BILL = "ewayBill";

    /** What is known about the shipment's money when an edit opens or is saved. */
    record Facts(boolean admin, ShipmentPayment payment, String invoiceNumber, boolean ewayBillIssued, Set<String> walletEntries) {
        boolean razorpayPaid() {
            return payment != null && payment.getMethod() == ShipmentPayment.Method.RAZORPAY && payment.isPaid();
        }
    }

    private ShipmentEditRules() {
    }

    static Map<String, String> locks(Shipment s, Facts f) {
        Map<String, String> locks = new LinkedHashMap<>();
        boolean booked = s.isEditable();
        boolean portal = s.getBookedVia() == BookedVia.PORTAL;

        String identity = !f.admin() ? "Only the company admin can change this."
                : !booked ? "Can be changed only while the shipment is BOOKED."
                : s.getForwardState() != null ? "The shipment was handed to a courier partner under these details."
                : portal ? "The customer's portal booking uses it."
                : s.getBookedVia() == BookedVia.PARTNER_API ? "The partner's own system uses it." : null;
        put(locks, NUMBER, identity);
        put(locks, BRANCH, identity);

        put(locks, CLIENT, portal ? "Booked by this customer in their portal." : null);
        put(locks, PAYMENT_MODE, portal ? "The customer chose it in their portal."
                : !booked ? "Can be changed only while the shipment is BOOKED."
                : f.razorpayPaid() ? "Already paid by Razorpay." : null);
        put(locks, PAYMENT_METHOD, f.razorpayPaid() ? "Already paid by Razorpay."
                : !booked ? "Can be changed only while the shipment is BOOKED." : null);
        put(locks, COD_AMOUNT, portal ? "The customer set it in their portal." : null);

        if (s.isForPartnerCarrier()) {
            // The money moved at booking for exactly this: another price needs another quote.
            String carrier = "Booked with %s at its price. Cancel it and book again to change this.".formatted(s.getCarrierServiceName());
            for (String field : List.of(BRANCH, CLIENT, PAYMENT_MODE, PAYMENT_METHOD, COD_AMOUNT, CHARGES, FINAL_AMOUNT)) {
                locks.put(field, carrier);
            }
        } else if (s.keepsPrice()) {
            put(locks, CHARGES, portal ? "Booked in the customer portal: the price the customer accepted is kept."
                    : "Imported from the old software: its price is kept.");
            put(locks, FINAL_AMOUNT, f.admin() ? null : "Only the company admin can change the amount of this shipment.");
        }
        if (!f.admin()) {
            String amount = f.invoiceNumber() != null
                    ? "On invoice %s: only the company admin can change the amount.".formatted(f.invoiceNumber())
                    : f.razorpayPaid() ? "Paid by Razorpay: only the company admin can change the amount." : null;
            if (amount != null) {
                for (String field : List.of(CLIENT, PAYMENT_MODE, COD_AMOUNT, CHARGES, FINAL_AMOUNT, AMOUNT)) {
                    locks.putIfAbsent(field, amount);
                }
            }
        }
        put(locks, CROSSING, booked ? null : "Can be changed only while the shipment is BOOKED.");
        put(locks, DELIVERY_BRANCH, booked ? null : "Can be changed only while the shipment is BOOKED.");
        put(locks, EWAY_BILL, f.ewayBillIssued() ? "The E-Way Bill is issued. Change or cancel it on the E-Way Bill page." : null);
        return locks;
    }

    /** What a change of the amount leaves to be corrected by hand. */
    static List<String> warnings(Shipment s, Facts f) {
        List<String> out = new ArrayList<>();
        if (f.invoiceNumber() != null) {
            out.add("This shipment is on invoice %s. Changing the client or the amount does not change the invoice: correct it by hand."
                    .formatted(f.invoiceNumber()));
        }
        if (s.getCodCollectedAt() != null) {
            out.add("The COD amount is already collected. Changing it does not move the collected money: correct it by hand.");
        }
        if (f.walletEntries().contains("TPY")) {
            out.add("The To Pay amount is already charged to the delivery branch's wallet. Changing the amount does not change that "
                    + "entry: correct it by hand.");
        }
        if (f.razorpayPaid()) {
            out.add("The customer paid %s by Razorpay. A different amount must be refunded or collected by hand."
                    .formatted(money(f.payment().getPaidAmount())));
        }
        if (s.getBookedVia() == BookedVia.PORTAL) {
            out.add("Booked in the customer portal. A different amount is not charged to or refunded from the customer's wallet: "
                    + "settle it by hand.");
        }
        if (f.walletEntries().contains("COM")) {
            out.add("Commission on this shipment is already paid. Changing the amount does not change it: correct it by hand.");
        }
        return out;
    }

    private static void put(Map<String, String> locks, String field, String reason) {
        if (reason != null) {
            locks.put(field, reason);
        }
    }

    private static String money(BigDecimal v) {
        return v == null ? "the amount" : "₹" + v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
