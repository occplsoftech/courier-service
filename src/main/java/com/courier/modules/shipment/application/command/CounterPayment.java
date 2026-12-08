package com.courier.modules.shipment.application.command;

import com.courier.modules.shipment.domain.ShipmentPayment;


/**
 * How the customer paid a Paid booking at the counter.
 *
 * @param method    RAZORPAY, CASH or UPI_QR; null means CASH
 * @param reference UPI reference typed by staff (UPI_QR), optional
 */
public record CounterPayment(ShipmentPayment.Method method, String reference,
                             /** UPI_QR (V235): the company admin whose QR/UPI the customer paid into; the wallet is then
                              *  not debited and the booking user owes it until that admin approves. Null: as before. */
                             java.util.UUID receivedBy) {

    public CounterPayment(ShipmentPayment.Method method, String reference) {
        this(method, reference, null);
    }

    /** A QR/UPI payment into a company admin's account (V235). */
    public boolean upiToAdmin() {
        return method == ShipmentPayment.Method.UPI_QR && receivedBy != null;
    }

    public ShipmentPayment.Method methodOrCash() {
        return method == null ? ShipmentPayment.Method.CASH : method;
    }
}
