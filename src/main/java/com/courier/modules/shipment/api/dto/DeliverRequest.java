package com.courier.modules.shipment.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record DeliverRequest(
        @NotNull UUID shipmentId,
        @NotBlank @Size(max = 150) String receiverName,
        @Size(max = 500) String remarks,
        @Size(max = 10) String otp,
        @Size(max = 1000) String signatureUrl,
        @Size(max = 1000) String photoUrl,
        @Size(max = 50) String receiverRelation,
        com.courier.modules.shipment.domain.DeliveryProof proofType,
        java.time.LocalDate deliveredOn,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Office staff only: why a delivery person's shipment is "
                + "closed without a POD photo. Required then; a delivery person may never send it.")
        com.courier.modules.shipment.domain.PodOverrideReason overrideReason,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Required when overrideReason is OTHER")
        @Size(max = 255) String overrideNote,
        @io.swagger.v3.oas.annotations.media.Schema(description = "For a shipment booked with installation: true = installed (the "
                + "Installation Charges are added), false = not installed. Omit to record it later (POST /shipments/{id}/installation).")
        Boolean installed,
        @io.swagger.v3.oas.annotations.media.Schema(description = "More POD photos besides photoUrl (from pod-upload), "
                + "each kept as its own photo. At most 9.")
        @Size(max = 9) java.util.List<@Size(max = 1000) String> morePhotoUrls,
        @io.swagger.v3.oas.annotations.media.Schema(description = "How the customer paid a To-Pay / COD amount: CASH or "
                + "ONLINE (Razorpay UPI QR, refused unless the payment was received). Omit = CASH. A shipment already "
                + "paid online is recorded ONLINE whatever is sent.")
        com.courier.modules.shipment.domain.DeliveryCollection.Method collectionMode
) {
}
