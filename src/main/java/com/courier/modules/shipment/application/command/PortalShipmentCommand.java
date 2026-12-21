package com.courier.modules.shipment.application.command;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A shipment issued at the moment a business customer books in the portal, priced exactly as the customer was quoted (nothing is
 * recalculated, the branch wallet is not touched).
 *
 * @param paymentKind    PAID (already taken from the customer's wallet), TOPAY, COD or CREDIT — mapped to the company's own payment mode
 * @param serviceCode    the quoted service ("OCCPL_SURFACE"...), used to pick the service type when one matches; may be null
 * @param total          what the customer was quoted and charged; the shipment's net amount
 * @param reference      the portal booking id, kept in the remarks
 */
public record PortalShipmentCommand(
        UUID bookingBranchId,
        UUID businessCustomerId,
        String reference,
        String pickupPincode,
        String deliveryPincode,
        String senderName, String senderAddress, String senderContact,
        String receiverName, String receiverAddress, String receiverContact,
        String fromCity, String toCity,
        String paymentKind,
        String serviceCode,
        String contents,
        BigDecimal declaredValue,
        int numberOfPackages,
        BigDecimal actualWeight,
        BigDecimal chargeableWeight,
        BigDecimal length, BigDecimal breadth, BigDecimal height,
        BigDecimal freight, BigDecimal fuel, BigDecimal handling, BigDecimal oda, BigDecimal insurance, BigDecimal gst,
        BigDecimal other,
        BigDecimal total,
        /** COD only: the amount to collect from the receiver (the customer's money); null otherwise. */
        BigDecimal codAmount,
        /** A return pickup: collected from the customer's buyer, delivered to the customer (Phase 12.1 B). */
        boolean returnPickup,
        /** U Code (Delivery Challan DLC 2) the customer gave on a bulk sheet row; null when none. */
        String ucode,
        /** The customer asked for installation at delivery (V218). */
        boolean installationRequired,
        /** The shipment number the customer gave (bulk sheet); null = the branch's next number. */
        String shipmentNumber,
        /** The customer is sending documents: booked with the Document package type and shipment type. */
        boolean document) {

    /** A parcel (non-document). */
    public PortalShipmentCommand(UUID bookingBranchId, UUID businessCustomerId, String reference, String pickupPincode, String deliveryPincode,
                                 String senderName, String senderAddress, String senderContact, String receiverName, String receiverAddress,
                                 String receiverContact, String fromCity, String toCity, String paymentKind, String serviceCode, String contents,
                                 BigDecimal declaredValue, int numberOfPackages, BigDecimal actualWeight, BigDecimal chargeableWeight,
                                 BigDecimal length, BigDecimal breadth, BigDecimal height, BigDecimal freight, BigDecimal fuel, BigDecimal handling,
                                 BigDecimal oda, BigDecimal insurance, BigDecimal gst, BigDecimal other, BigDecimal total, BigDecimal codAmount,
                                 boolean returnPickup, String ucode, boolean installationRequired, String shipmentNumber) {
        this(bookingBranchId, businessCustomerId, reference, pickupPincode, deliveryPincode, senderName, senderAddress, senderContact,
                receiverName, receiverAddress, receiverContact, fromCity, toCity, paymentKind, serviceCode, contents, declaredValue,
                numberOfPackages, actualWeight, chargeableWeight, length, breadth, height, freight, fuel, handling, oda, insurance, gst,
                other, total, codAmount, returnPickup, ucode, installationRequired, shipmentNumber, false);
    }

    /** With the branch's next shipment number. */
    public PortalShipmentCommand(UUID bookingBranchId, UUID businessCustomerId, String reference, String pickupPincode, String deliveryPincode,
                                 String senderName, String senderAddress, String senderContact, String receiverName, String receiverAddress,
                                 String receiverContact, String fromCity, String toCity, String paymentKind, String serviceCode, String contents,
                                 BigDecimal declaredValue, int numberOfPackages, BigDecimal actualWeight, BigDecimal chargeableWeight,
                                 BigDecimal length, BigDecimal breadth, BigDecimal height, BigDecimal freight, BigDecimal fuel, BigDecimal handling,
                                 BigDecimal oda, BigDecimal insurance, BigDecimal gst, BigDecimal other, BigDecimal total, BigDecimal codAmount,
                                 boolean returnPickup, String ucode, boolean installationRequired) {
        this(bookingBranchId, businessCustomerId, reference, pickupPincode, deliveryPincode, senderName, senderAddress, senderContact,
                receiverName, receiverAddress, receiverContact, fromCity, toCity, paymentKind, serviceCode, contents, declaredValue,
                numberOfPackages, actualWeight, chargeableWeight, length, breadth, height, freight, fuel, handling, oda, insurance, gst,
                other, total, codAmount, returnPickup, ucode, installationRequired, null);
    }

    /** Without installation. */
    public PortalShipmentCommand(UUID bookingBranchId, UUID businessCustomerId, String reference, String pickupPincode, String deliveryPincode,
                                 String senderName, String senderAddress, String senderContact, String receiverName, String receiverAddress,
                                 String receiverContact, String fromCity, String toCity, String paymentKind, String serviceCode, String contents,
                                 BigDecimal declaredValue, int numberOfPackages, BigDecimal actualWeight, BigDecimal chargeableWeight,
                                 BigDecimal length, BigDecimal breadth, BigDecimal height, BigDecimal freight, BigDecimal fuel, BigDecimal handling,
                                 BigDecimal oda, BigDecimal insurance, BigDecimal gst, BigDecimal other, BigDecimal total, BigDecimal codAmount,
                                 boolean returnPickup, String ucode) {
        this(bookingBranchId, businessCustomerId, reference, pickupPincode, deliveryPincode, senderName, senderAddress, senderContact,
                receiverName, receiverAddress, receiverContact, fromCity, toCity, paymentKind, serviceCode, contents, declaredValue,
                numberOfPackages, actualWeight, chargeableWeight, length, breadth, height, freight, fuel, handling, oda, insurance, gst,
                other, total, codAmount, returnPickup, ucode, false);
    }

    /** Without a U Code or installation. */
    public PortalShipmentCommand(UUID bookingBranchId, UUID businessCustomerId, String reference, String pickupPincode, String deliveryPincode,
                                 String senderName, String senderAddress, String senderContact, String receiverName, String receiverAddress,
                                 String receiverContact, String fromCity, String toCity, String paymentKind, String serviceCode, String contents,
                                 BigDecimal declaredValue, int numberOfPackages, BigDecimal actualWeight, BigDecimal chargeableWeight,
                                 BigDecimal length, BigDecimal breadth, BigDecimal height, BigDecimal freight, BigDecimal fuel, BigDecimal handling,
                                 BigDecimal oda, BigDecimal insurance, BigDecimal gst, BigDecimal other, BigDecimal total, BigDecimal codAmount,
                                 boolean returnPickup) {
        this(bookingBranchId, businessCustomerId, reference, pickupPincode, deliveryPincode, senderName, senderAddress, senderContact,
                receiverName, receiverAddress, receiverContact, fromCity, toCity, paymentKind, serviceCode, contents, declaredValue,
                numberOfPackages, actualWeight, chargeableWeight, length, breadth, height, freight, fuel, handling, oda, insurance, gst,
                other, total, codAmount, returnPickup, null, false);
    }

    /** A normal (outbound) portal shipment. */
    public PortalShipmentCommand(UUID bookingBranchId, UUID businessCustomerId, String reference, String pickupPincode, String deliveryPincode,
                                 String senderName, String senderAddress, String senderContact, String receiverName, String receiverAddress,
                                 String receiverContact, String fromCity, String toCity, String paymentKind, String serviceCode, String contents,
                                 BigDecimal declaredValue, int numberOfPackages, BigDecimal actualWeight, BigDecimal chargeableWeight,
                                 BigDecimal length, BigDecimal breadth, BigDecimal height, BigDecimal freight, BigDecimal fuel, BigDecimal handling,
                                 BigDecimal oda, BigDecimal insurance, BigDecimal gst, BigDecimal other, BigDecimal total, BigDecimal codAmount) {
        this(bookingBranchId, businessCustomerId, reference, pickupPincode, deliveryPincode, senderName, senderAddress, senderContact,
                receiverName, receiverAddress, receiverContact, fromCity, toCity, paymentKind, serviceCode, contents, declaredValue,
                numberOfPackages, actualWeight, chargeableWeight, length, breadth, height, freight, fuel, handling, oda, insurance, gst,
                other, total, codAmount, false);
    }
}
