package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * Redacted projection of a shipment for the public (no-login) Track Shipment page —
 * origin/destination city, status and timeline only. Deliberately excludes address,
 * contact, pricing and every internal identifier (branch/vehicle/user) a JWT-authenticated
 * caller would get from {@link ShipmentResponse}; anyone with the AWB can call this
 * endpoint, so it must never carry anything more sensitive than what's printed on the
 * parcel's own shipping label — except {@code pod} (the proof of delivery and every proof
 * photo, as short-lived presigned links) and {@code parties} (sender and receiver name, address
 * and phone, and the current location), which are shown to anyone tracking the shipment.
 */
@Schema(name = "PublicTrackResponse", description = "Redacted shipment projection for public tracking")
public record PublicTrackResponse(
        String trackingNumber,
        String shipmentNumber,
        ShipmentStatus status,
        LocalDate bookingDate,
        LocalDate expectedDeliveryDate,
        String fromCity,
        String toCity,
        List<PublicTrackEventResponse> timeline,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The outside courier delivering it (a customer-portal booking), or null for an OCCPL shipment")
        String carrier,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The courier's latest status text and where, when known (outside couriers)")
        String latestStatus,
        String latestLocation,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The company the shipment belongs to, shown as the tracking page's brand")
        String companyName,
        @io.swagger.v3.oas.annotations.media.Schema(description = "That company's logo (an image data URL or link), or null")
        String companyLogo,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Proof of delivery and every proof photo, or null when there is none to show")
        PublicTrackPodResponse pod,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Sender, receiver and current location; null for an outside courier's booking")
        PublicTrackPartiesResponse parties
) {
    /** An OCCPL shipment: no outside courier. */
    public PublicTrackResponse(String trackingNumber, String shipmentNumber, ShipmentStatus status, LocalDate bookingDate,
                               LocalDate expectedDeliveryDate, String fromCity, String toCity, List<PublicTrackEventResponse> timeline) {
        this(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity, timeline, null, null, null,
                null, null, null, null);
    }

    /** Without the company brand (added by {@link #withCompany}). */
    public PublicTrackResponse(String trackingNumber, String shipmentNumber, ShipmentStatus status, LocalDate bookingDate,
                               LocalDate expectedDeliveryDate, String fromCity, String toCity, List<PublicTrackEventResponse> timeline,
                               String carrier, String latestStatus, String latestLocation) {
        this(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity, timeline, carrier,
                latestStatus, latestLocation, null, null, null, null);
    }

    /** The same answer with the owning company's brand. */
    public PublicTrackResponse withCompany(String name, String logo) {
        return new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity,
                timeline, carrier, latestStatus, latestLocation, name, logo, pod, parties);
    }

    /** The same answer with this proof of delivery. */
    public PublicTrackResponse withPod(PublicTrackPodResponse proof) {
        return new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity,
                timeline, carrier, latestStatus, latestLocation, companyName, companyLogo, proof, parties);
    }

    /** The same answer with the sender, receiver and current location. */
    public PublicTrackResponse withParties(PublicTrackPartiesResponse who) {
        return new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity,
                timeline, carrier, latestStatus, latestLocation, companyName, companyLogo, pod, who);
    }
}
