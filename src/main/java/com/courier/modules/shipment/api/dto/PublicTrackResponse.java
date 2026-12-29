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
 * parcel's own shipping label. Shipment numbers are sequential, so anyone can guess one: names,
 * addresses, phones, POD and proof photos are only on {@link PublicTrackDetailResponse}, after the
 * receiver's-phone check.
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
        @io.swagger.v3.oas.annotations.media.Schema(description = "The branch the shipment is at now (name, city), or null when not known or for an outside courier's booking")
        String currentLocation,
        @io.swagger.v3.oas.annotations.media.Schema(description = "An OCCPL shipment handed to an outside courier: that courier's status, place and scans, without its name or tracking number; else null")
        com.courier.modules.shipment.domain.PartnerTracking partner,
        @io.swagger.v3.oas.annotations.media.Schema(description = "What the status reads as now when a delivery attempt failed or it is going back: UNDELIVERED or RTO_MOVING; else null")
        com.courier.modules.shipment.domain.DeliveryJourney.Kind currentStep,
        @io.swagger.v3.oas.annotations.media.Schema(description = "currentStep in words, e.g. \"Undelivered (attempt 2)\"")
        String currentTitle,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Why the last delivery attempt failed (one of the fixed reasons), while currentStep is UNDELIVERED")
        String currentReason
) {
    /** An OCCPL shipment: no outside courier. */
    public PublicTrackResponse(String trackingNumber, String shipmentNumber, ShipmentStatus status, LocalDate bookingDate,
                               LocalDate expectedDeliveryDate, String fromCity, String toCity, List<PublicTrackEventResponse> timeline) {
        this(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity, timeline, null, null, null,
                null, null, null, null, null, null, null);
    }

    /** Without the company brand (added by {@link #withCompany}). */
    public PublicTrackResponse(String trackingNumber, String shipmentNumber, ShipmentStatus status, LocalDate bookingDate,
                               LocalDate expectedDeliveryDate, String fromCity, String toCity, List<PublicTrackEventResponse> timeline,
                               String carrier, String latestStatus, String latestLocation) {
        this(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity, timeline, carrier,
                latestStatus, latestLocation, null, null, null, null, null, null, null);
    }

    /** The same answer with the owning company's brand. */
    public PublicTrackResponse withCompany(String name, String logo) {
        return new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity,
                timeline, carrier, latestStatus, latestLocation, name, logo, currentLocation, partner,
                currentStep, currentTitle, currentReason);
    }

    /**
     * Out for delivery with a co-loader or vendor (Anjani, Bluedart, ...), not our own delivery boy: the customer sees
     * "In transit" (owner, 2026-12-19). Status and the out-for-delivery timeline entries become {@code DISPATCHED},
     * which the website labels "In transit".
     */
    public PublicTrackResponse inTransitWithPartner() {
        ShipmentStatus shown = status == ShipmentStatus.OUT_FOR_DELIVERY ? ShipmentStatus.DISPATCHED : status;
        List<PublicTrackEventResponse> events = timeline == null ? null : timeline.stream()
                .map(e -> e.status() == ShipmentStatus.OUT_FOR_DELIVERY ? e.inTransit() : e)
                .toList();
        return new PublicTrackResponse(trackingNumber, shipmentNumber, shown, bookingDate, expectedDeliveryDate, fromCity, toCity,
                events, carrier, latestStatus, latestLocation, companyName, companyLogo, currentLocation, partner,
                currentStep, currentTitle, currentReason);
    }

    /** {@link #inTransitWithPartner()} when {@code withPartner}, else this answer unchanged. */
    public PublicTrackResponse inTransitWithPartnerIf(boolean withPartner) {
        return withPartner ? inTransitWithPartner() : this;
    }

    /** The same answer with the branch the shipment is at now. */
    public PublicTrackResponse withCurrentLocation(String location) {
        return new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity,
                timeline, carrier, latestStatus, latestLocation, companyName, companyLogo, location, partner,
                currentStep, currentTitle, currentReason);
    }

    /** The same answer with the outside courier's journey; while the courier has the parcel, it is where the courier says. */
    public PublicTrackResponse withPartner(com.courier.modules.shipment.domain.PartnerTracking journey) {
        String place = journey.withCourier() && journey.location() != null ? journey.location() : currentLocation;
        return new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate, fromCity, toCity,
                timeline, carrier, latestStatus, latestLocation, companyName, companyLogo, place, journey,
                currentStep, currentTitle, currentReason);
    }

    /** The same answer saying "Undelivered" or "Returning to sender" now; unchanged for null. */
    public PublicTrackResponse withCurrentStep(com.courier.modules.shipment.domain.DeliveryJourney.Step now) {
        return now == null ? this : new PublicTrackResponse(trackingNumber, shipmentNumber, status, bookingDate, expectedDeliveryDate,
                fromCity, toCity, timeline, carrier, latestStatus, latestLocation, companyName, companyLogo, currentLocation, partner,
                now.kind(), now.title(), now.reason());
    }
}
