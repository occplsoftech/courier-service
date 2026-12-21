package com.courier.modules.customerportal.application;

import com.courier.modules.customerportal.rates.domain.ProofOfDelivery;
import com.courier.modules.shipment.application.ShipmentPortalQueries;
import com.courier.modules.shipment.application.ShipmentPortalQueries.PortalShipment;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Shipments booked for the customer at an OCCPL branch (not through the portal): the list, and one shipment's status
 * history and proof of delivery. The customer's own shipments and its sub-customers'; anyone else's answers 404.
 */
@Service
@RequiredArgsConstructor
public class CustomerPortalShipmentTracking {

    static final int MAX_PAGE_SIZE = 50;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Instant BEGINNING = Instant.EPOCH;
    private static final Instant END_OF_TIME = Instant.parse("9999-01-01T00:00:00Z");

    private final CurrentCustomerResolver resolver;
    private final ShipmentPortalQueries shipments;
    private final PortalCustomerLabels labels;

    public ShipmentTracking track(UUID shipmentId) {
        ActingCustomer acting = resolver.require();
        ShipmentPortalQueries.PortalTimeline t = shipments.timeline(acting.companyId(), acting.visibleCustomerIds(), shipmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        List<Step> steps = t.steps().stream()
                .map(s -> new Step(s.status().name(), s.at(), s.branchName()))
                .toList()
                .reversed();
        ProofOfDelivery pod = shipments.proofOfDelivery(acting.companyId(), shipmentId).map(ProofOfDelivery::of).orElse(null);
        return new ShipmentTracking(labels.label(acting, t.shipment()), steps, pod);
    }

    /**
     * The customer's branch-booked shipments, newest first; {@code from}/{@code to} are booking dates (India time, both
     * inclusive, either may be null).
     */
    public Page<PortalShipment> list(LocalDate from, LocalDate to, int page, int size) {
        ActingCustomer acting = resolver.require();
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessRuleException("The start date is after the end date.");
        }
        Instant start = from == null ? BEGINNING : from.atStartOfDay(INDIA).toInstant();
        Instant end = to == null ? END_OF_TIME : to.plusDays(1).atStartOfDay(INDIA).toInstant();
        PageRequest request = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE_SIZE)));
        return labels.label(acting, shipments.branchBooked(acting.companyId(), acting.visibleCustomerIds(), start, end, request));
    }

    /** Steps newest first; {@code proofOfDelivery} null until the shipment is delivered or has a POD file. */
    public record ShipmentTracking(PortalShipment shipment, List<Step> steps, ProofOfDelivery proofOfDelivery) {

        public ShipmentTracking(PortalShipment shipment, List<Step> steps) {
            this(shipment, steps, null);
        }
    }

    public record Step(String status, Instant at, String location) {
    }
}
