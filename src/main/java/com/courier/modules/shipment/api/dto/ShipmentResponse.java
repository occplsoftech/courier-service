package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentType;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Full representation of a shipment, including its item grid. Nulls are serialised. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ShipmentResponse", description = "Shipment in full, with its item grid")
public record ShipmentResponse(
        UUID id, UUID companyId,
        String shipmentNumber, String trackingNumber,
        LocalDate bookingDate,
        UUID bookingBranchId, UUID deliveryBranchId, UUID manifestId,
        @Schema(description = "The booking branch's own city, shown at booking instead of "
                + "a branch picker") String fromCity,
        @Schema(description = "The destination pincode/area's resolved city, shown at "
                + "booking instead of a Delivery Branch picker") String toCity,
        UUID currentLocationId, UUID nextLocationId,
        String pickupPincode, String deliveryPincode,
        @Schema(description = "The specific Area of deliveryPincode the operator picked at "
                + "booking, when that pincode has more than one; null for shipments booked "
                + "before this field existed") UUID destinationAreaId,
        String senderName, String senderAddress, String senderContact,
        String receiverName, String receiverAddress, String receiverContact,
        UUID serviceTypeId, UUID packageTypeId, UUID paymentModeId,
        ShipmentType shipmentType,
        LocalDate expectedDeliveryDate,
        BigDecimal actualWeight, BigDecimal volumetricWeight, BigDecimal chargeableWeight,
        @Schema(description = "The customer's minimum chargeable weight that raised chargeableWeight; null when none did")
        BigDecimal minWeightApplied,
        BigDecimal declaredValue, Integer numberOfPackages,
        ShipmentStatus status,
        String remarks,
        boolean appointmentDelivery, LocalDate appointmentDate, String appointmentTimeSlot,
        boolean insuranceApplicable, DeliveryType deliveryType,
        Instant deliveredAt, String podPhotoUrl, String podSignatureUrl, String shipmentImageUrl,
        BigDecimal invoiceValue, boolean ewayBillRequired, EwayBillInfo ewayBill,
        UUID createdBy, String createdByName, Instant createdDate, UUID updatedBy, Instant updatedDate, Long version,
        @Schema(description = "STANDARD or MSRTC") String flowType,
        List<ShipmentItemResponse> items,
        @Schema(description = "Set when the shipment was handed to a courier partner from the hub") ForwardInfo forward,
        @Schema(description = "Set once a delivery attempt failed") UndeliveredInfo undelivered,
        @Schema(description = "COD, or a credit booking with an amount to collect: the amount the rider collects from the receiver for the shipper") BigDecimal codAmount,
        @Schema(description = "When the COD amount was collected (and paid into the customer's wallet)") Instant codCollectedAt,
        @Schema(description = "Set once a return to the sender started") RtoInfo rto,
        @Schema(description = "A return pickup booked by a portal customer: collected from their buyer, delivered to them") boolean returnPickup,
        @Schema(description = "The co-loader's own number for this AWB, given at outscan") String forwarderNumber,
        @Schema(description = "U Code typed at booking (Delivery Challan DLC 2)") String ucode,
        @Schema(description = "Set when office staff delivered a delivery person's shipment without POD") PodOverrideInfo podOverride,
        @Schema(description = "Installation the customer asked for (null when not booked with installation)") InstallationInfo installation,
        @Schema(description = "Set only on an international booking (booked from International Booking): it cannot be edited on a domestic booking screen") InternationalInfo international,
        @Schema(description = "The co-loader's courier's latest status from Shipway; null when the shipment is not tracked") com.courier.modules.shipment.domain.PartnerStatus partnerStatus,
        @Schema(description = "A Business Customer's booking priced at the default rate: they had no rate of their own for "
                + "the service, so the company zone tariff or District Level Freight priced it. False for a cash booking") boolean defaultRate,
        @Schema(description = "A credit booking saved without a rate: no freight yet, and not invoiced until it is priced") boolean ratePending,
        @Schema(description = "The partner carrier it was booked for, because we do not serve its PIN code; null for our own network. "
                + "It is with that carrier once `forward` says so") PartnerCarrier partnerCarrier
) {

    @Schema(name = "ShipmentPartnerCarrier")
    public record PartnerCarrier(String provider, String service) {
    }

    /** An international export / import booking: direction, the courier it went with, the destination country and the consignee. */
    @Schema(name = "ShipmentInternationalInfo")
    public record InternationalInfo(@Schema(description = "EXPORT / IMPORT") String direction, String courierName,
                                    String forwarder, String countryCode, String countryName, String consigneeCompany,
                                    String consigneeEmail, String consigneeZipcode,
                                    @Schema(description = "CASH / CREDIT") String billType,
                                    @Schema(description = "CASH / UPI / CARD / BANK_TRANSFER / CREDIT") String payBy) {
    }
    /** Installation at delivery (V218): status null until the delivery person records it; charge before GST, when installed. */
    @Schema(name = "ShipmentInstallationInfo")
    public record InstallationInfo(@Schema(description = "INSTALLED, NOT_INSTALLED, or null = not recorded yet") String status,
                                   java.math.BigDecimal charge, Instant recordedAt) {
    }

    /** Office override of the POD rule (V209): why, the note, who and when. */
    @Schema(name = "ShipmentPodOverrideInfo")
    public record PodOverrideInfo(@Schema(description = "PHONE_BROKEN, UPLOAD_FAILED, COURIER_PARTNER or OTHER") String reason, String note,
                                  UUID byUserId, String byName, Instant at) {
    }

    /** Return to the sender: when it started, whether it is back at the booking branch, and when / to whom it was handed back. */
    @Schema(name = "ShipmentRtoInfo")
    public record RtoInfo(Instant startedAt, boolean backAtOrigin, Instant deliveredAt, String handedTo) {
    }

    /** The last failed delivery attempt: why, when, how many so far, and whether it still waits for someone to act. */
    @Schema(name = "ShipmentUndeliveredInfo")
    public record UndeliveredInfo(int attempts, String reason, String reasonLabel, String note, Instant at, boolean open,
                                  @Schema(description = "3 attempts reached: staff should return it") boolean returnDue) {
    }

    /** The courier a hub handed the shipment to: its own AWB and label, what it charges us, and where the forward stands
     *  (SUBMITTING, UNKNOWN = needs checking with the courier, BOOKED). */
    @Schema(name = "ShipmentForwardInfo")
    public record ForwardInfo(String provider, String service, String state, String awb, String labelUrl, BigDecimal cost,
                              Instant forwardedAt, String note) {
    }

    /** The shipment's current E-Way Bill, read-only — plain fields only (no enum type),
     *  so this module never depends on {@code com.courier.modules.ewaybill}'s domain
     *  package, only its application interface (see {@code ShipmentMapper}). */
    @Schema(name = "ShipmentEwayBillInfo")
    public record EwayBillInfo(UUID id, String ewayBillNumber, String status, BigDecimal invoiceValue,
                               Instant validFrom, Instant validUntil, String documentUrl, String lastError) {
    }
}
