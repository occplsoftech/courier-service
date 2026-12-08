package com.courier.modules.shipment.application.command;

import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Full replacement of a shipment's editable fields, carrying the last-read {@code version}
 * for the optimistic-lock check every module's own full-replacement PUT follows.
 *
 * <p>{@code bookingBranchId} is absent: it is immutable once booked, the same treatment
 * {@code Rate}'s route or {@code Customer}'s code gets — see {@link
 * com.courier.modules.shipment.domain.Shipment}.
 */
public record UpdateShipmentCommand(
        Long expectedVersion,
        String pickupPincode,
        String deliveryPincode,
        String senderName,
        String senderAddress,
        String senderContact,
        String receiverName,
        String receiverAddress,
        String receiverContact,
        UUID serviceTypeId,
        UUID packageTypeId,
        UUID paymentModeId,
        ShipmentType shipmentType,
        LocalDate bookingDate,
        BigDecimal declaredValue,
        Integer numberOfPackages,
        String remarks,
        BigDecimal otherCharges,
        BigDecimal odaCharge,
        BigDecimal freightFactorOverride,
        List<ShipmentItemCommand> items,
        BigDecimal actualWeight,
        BigDecimal length,
        BigDecimal width,
        BigDecimal height,
        BigDecimal invoiceValue,
        EwayBillDataCommand ewayBill,
        UUID destinationAreaId,
        BigDecimal ratePerKgOverride,
        Boolean appointmentDelivery,
        LocalDate appointmentDate,
        String appointmentTimeSlot,
        BigDecimal appointmentDeliveryCharge,
        Boolean insuranceApplicable,
        DeliveryType deliveryType,
        BigDecimal doorDeliveryCharge,
        /** Set when the edit was made on a booking screen; null from the edit table and older clients. */
        ShipmentEditForm form
) {
    /** An edit without a booking screen's own fields. */
    public UpdateShipmentCommand(
            Long expectedVersion,
            String pickupPincode,
            String deliveryPincode,
            String senderName,
            String senderAddress,
            String senderContact,
            String receiverName,
            String receiverAddress,
            String receiverContact,
            UUID serviceTypeId,
            UUID packageTypeId,
            UUID paymentModeId,
            ShipmentType shipmentType,
            LocalDate bookingDate,
            BigDecimal declaredValue,
            Integer numberOfPackages,
            String remarks,
            BigDecimal otherCharges,
            BigDecimal odaCharge,
            BigDecimal freightFactorOverride,
            List<ShipmentItemCommand> items,
            BigDecimal actualWeight,
            BigDecimal length,
            BigDecimal width,
            BigDecimal height,
            BigDecimal invoiceValue,
            EwayBillDataCommand ewayBill,
            UUID destinationAreaId,
            BigDecimal ratePerKgOverride,
            Boolean appointmentDelivery,
            LocalDate appointmentDate,
            String appointmentTimeSlot,
            BigDecimal appointmentDeliveryCharge,
            Boolean insuranceApplicable,
            DeliveryType deliveryType,
            BigDecimal doorDeliveryCharge) {
        this(expectedVersion, pickupPincode, deliveryPincode, senderName, senderAddress, senderContact, receiverName, receiverAddress,
                receiverContact, serviceTypeId, packageTypeId, paymentModeId, shipmentType, bookingDate, declaredValue, numberOfPackages,
                remarks, otherCharges, odaCharge, freightFactorOverride, items, actualWeight, length, width,
                height, invoiceValue, ewayBill, destinationAreaId, ratePerKgOverride, appointmentDelivery, appointmentDate, appointmentTimeSlot,
                appointmentDeliveryCharge, insuranceApplicable, deliveryType, doorDeliveryCharge, null);
    }
}
