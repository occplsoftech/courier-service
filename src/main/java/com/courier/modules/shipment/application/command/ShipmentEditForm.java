package com.courier.modules.shipment.application.command;

import com.courier.modules.charge.application.BookingChargeService.Picked;
import com.courier.modules.shipment.domain.ShipmentPayment;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * What an edit made on a booking screen carries on top of {@link UpdateShipmentCommand}'s own fields. With it, the
 * edit's charges are worked out as at booking: {@code otherCharges} of the command is then only what was typed as Other
 * Charges, without the Charges Master lines and the fuel surcharge.
 *
 * @param shipmentNumber     a new shipment number; blank keeps it
 * @param bookingBranchId    a new booking branch; null keeps it
 * @param businessCustomerId the credit client; null means none
 * @param codAmount          what the rider collects (Cash on Delivery only)
 * @param additionalCharges  the ticked Charges Master charges; null keeps the ones already on the shipment
 * @param finalAmount        the typed final amount; null charges the calculated amount
 * @param paymentMethod      how a Paid booking was paid; null keeps it
 * @param crossing           null keeps the route, false removes it, true sets it to {@code crossingBranchIds}
 * @param deliveryBranchId   MSRTC's delivery branch; null keeps it
 * @param freightAmount      the typed freight, in place of {@code finalAmount}: GST and the total follow it; null charges the
 *                           calculated freight. Its reason is {@code finalAmountReason}
 * @param chargeableWeight   the charged weight (kg) typed for a shipment of the old software, which came without box sizes; null
 *                           keeps it while the parcels are unchanged. Not read for any other shipment
 */
public record ShipmentEditForm(
        String shipmentNumber,
        UUID bookingBranchId,
        UUID businessCustomerId,
        BigDecimal codAmount,
        String ucode,
        boolean returnPickup,
        List<Picked> additionalCharges,
        BigDecimal finalAmount,
        String finalAmountReason,
        ShipmentPayment.Method paymentMethod,
        String paymentReference,
        Boolean crossing,
        List<UUID> crossingBranchIds,
        BigDecimal crossingCharge,
        UUID deliveryBranchId,
        BigDecimal freightAmount,
        BigDecimal chargeableWeight
) {
    /** Without a typed freight or charged weight. */
    public ShipmentEditForm(String shipmentNumber, UUID bookingBranchId, UUID businessCustomerId, BigDecimal codAmount, String ucode,
                            boolean returnPickup, List<Picked> additionalCharges, BigDecimal finalAmount, String finalAmountReason,
                            ShipmentPayment.Method paymentMethod, String paymentReference, Boolean crossing, List<UUID> crossingBranchIds,
                            BigDecimal crossingCharge, UUID deliveryBranchId) {
        this(shipmentNumber, bookingBranchId, businessCustomerId, codAmount, ucode, returnPickup, additionalCharges, finalAmount,
                finalAmountReason, paymentMethod, paymentReference, crossing, crossingBranchIds, crossingCharge, deliveryBranchId, null, null);
    }
}
