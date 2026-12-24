package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Scan;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayTimes;
import com.courier.modules.shipment.domain.PartnerTracking;
import com.courier.modules.shipment.domain.PartnerTrackingPort;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The courier's journey for the public tracking page, from the shipment's Shipway row. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipwayPartnerTrackingAdapter implements PartnerTrackingPort {

    /** Shipway's "No Information Yet": the courier has not scanned it. */
    private static final String NO_INFORMATION = "NFI";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ShipwayTrackingRepository repository;

    @Override
    @Transactional(readOnly = true)
    public Optional<PartnerTracking> forShipment(UUID companyId, UUID shipmentId, ShipmentStatus status) {
        return repository.findByShipmentIdWithinCompany(shipmentId, companyId)
                .filter(t -> t.getRegisteredAt() != null && shown(t, status))
                .map(t -> of(t, status));
    }

    /** Hidden once the parcel was taken back from the courier; kept when staff only marked it delivered before Shipway did. */
    private static boolean shown(ShipwayTracking t, ShipmentStatus status) {
        if (t.getStoppedReason() == null) {
            return true;
        }
        return switch (t.getStoppedReason()) {
            case "NO_COURIER" -> false;
            case "STAFF_UPDATED" -> status == ShipmentStatus.DELIVERED;
            default -> true;
        };
    }

    private static PartnerTracking of(ShipwayTracking t, ShipmentStatus status) {
        // Shipway answered about another parcel: its status is not this one's.
        boolean usable = !ShipwayStatusApplier.otherParcel(t) && !NO_INFORMATION.equals(t.getStatusCode());
        boolean withCourier = status == ShipmentStatus.OUT_FOR_DELIVERY
                && (t.getStoppedReason() == null || "EXPIRED".equals(t.getStoppedReason()));
        List<PartnerTracking.Scan> scans = scans(t).stream()
                .map(s -> new PartnerTracking.Scan(ShipwayTimes.iso(s.time()), s.location(), s.status())).toList();
        return new PartnerTracking(t.getCourier(), t.getAwb(), usable ? t.getStatusText() : null,
                usable ? ShipwayTimes.iso(t.getStatusAt()) : null, t.getLocation(), t.getExpectedOn(), link(t.getTrackingUrl()),
                withCourier, scans);
    }

    private static String link(String url) {
        return url != null && url.matches("(?i)https?://.+") ? url : null;
    }

    private static List<Scan> scans(ShipwayTracking t) {
        if (t.getScans() == null || t.getScans().isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(t.getScans(), new TypeReference<List<Scan>>() { });
        } catch (JsonProcessingException e) {
            log.warn("Saved Shipway scans of shipment {} cannot be read", t.getShipmentId());
            return List.of();
        }
    }
}
