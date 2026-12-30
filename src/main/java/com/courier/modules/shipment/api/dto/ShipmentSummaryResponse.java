package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * List-row projection of a shipment.
 *
 * <p>{@code netAmount} is not a column on {@code shipments} — it lives on the separate
 * {@code shipment_charges} row this module writes at booking time (see {@code
 * ShipmentCharge}) — so the service batch-fetches it per page rather than per row, and
 * it comes in {@code null} only for a row that somehow has no charge record.
 */
@Schema(name = "ShipmentSummaryResponse", description = "Shipment list row")
public record ShipmentSummaryResponse(
        UUID id, String shipmentNumber, String trackingNumber, LocalDate bookingDate,
        UUID bookingBranchId, UUID deliveryBranchId, UUID currentLocationId, UUID nextLocationId,
        /** The booking branch's own city — no longer a Delivery Branch pick at booking, see
         *  {@code Shipment.fromCity}/{@code toCity}. */
        String fromCity,
        /** The destination pincode/area's resolved city. */
        String toCity,
        UUID manifestId, UUID paymentModeId, DeliveryType deliveryType,
        String senderName, String senderContact, String receiverName, String receiverContact,
        BigDecimal chargeableWeight, BigDecimal netAmount,
        BigDecimal totalCommission, BigDecimal commissionOnBasicFreight,
        BigDecimal branchCommissionOnOtherAmount, BigDecimal companyCommissionOnBasicFreight,
        ShipmentStatus status, Instant deliveredAt, Instant createdDate, Long version,
        /** Current E-Way Bill's invoice number, null where the shipment has none —
         *  the THC's own INVOICE NO column. */
        String invoiceNumber,
        /** When the shipment was last IN_SCAN'd (received at a branch/hub) — the latest of
         *  possibly several such entries if it crossed more than one hop. Null until it's
         *  been received anywhere. */
        Instant receivedAt,
        /** The government-issued E-Way Bill number itself (distinct from {@link
         *  #invoiceNumber}) — null until Part-A has actually succeeded. The THC's own
         *  E-WAY BILL NO column. */
        String ewayBillNumber,
        /** Package count — the THC's own QTY column. */
        Integer numberOfPackages,
        /** Set once a delivery attempt failed (Phase 10.2), so the Delivery list can show it. */
        ShipmentResponse.UndeliveredInfo undelivered,
        /** Portal COD: the amount to collect from the receiver for the customer; null otherwise. */
        java.math.BigDecimal codAmount,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Being (or was) returned to the sender") boolean rto,
        @io.swagger.v3.oas.annotations.media.Schema(description = "A return pickup booked by a portal customer") boolean returnPickup,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Actual weight (kg), for the outscan table") BigDecimal actualWeight,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Receiver address, for the DRS table") String receiverAddress,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The co-loader's own number for this AWB, given at outscan") String forwarderNumber,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Service (Surface, Premium…), the manifest's Mode column") UUID serviceTypeId,
        String deliveryPincode,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The Area picked at booking (manifest print Destination)") UUID destinationAreaId,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Origin pincode, for the Shipment Booking report") String pickupPincode,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Courier partner the hub forwarded it to (e.g. DELHIVERY); null when not forwarded") String forwardProvider,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The courier partner's AWB for it; null when not forwarded") String forwardAwb,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Box sizes in cm, for the Shipment Booking report; only on the shipment list, "
                + "null when no size was entered") java.util.List<BoxSize> boxes,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Delivery district (location masters: the delivery area, else the "
                + "delivery pincode); only on the shipment list and bulk tracking") String deliveryDistrict,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Delivery state (pincode master sheet); only on the shipment list and bulk tracking")
        String deliveryState,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The partner carrier's service it was booked for, because we do not serve its "
                + "PIN code: forward it from the hub. Null for our own network") String partnerCarrier,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Who delivered it: delivery boy, co-loader, vendor or courier partner; only on the "
                + "shipment list, null until delivered") String deliveredBy
) {

    /** {@code quantity} boxes of one size; a side that was not entered is null. */
    public record BoxSize(Integer quantity, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm) {
    }
}
