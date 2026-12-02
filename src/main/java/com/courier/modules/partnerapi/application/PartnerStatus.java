package com.courier.modules.partnerapi.application;

import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The partner API's public status codes: our internal statuses mapped to a fixed list a partner builds on, so a change
 * inside OCCPL never breaks their integration. Also the POD (receiver, time, signed file links) and a step's location.
 *
 * <pre>
 *   BOOKED · MANIFESTED · IN_TRANSIT · REACHED_HUB · OUT_FOR_DELIVERY · DELIVERY_FAILED · DELIVERED
 *   RTO_INITIATED · RTO_IN_TRANSIT · RTO_DELIVERED · CANCELLED · POD_UPLOADED
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PartnerStatus {

    public static final List<String> CODES = List.of("BOOKED", "MANIFESTED", "IN_TRANSIT", "REACHED_HUB", "OUT_FOR_DELIVERY",
            "DELIVERY_FAILED", "DELIVERED", "RTO_INITIATED", "RTO_IN_TRANSIT", "RTO_DELIVERED", "CANCELLED", "POD_UPLOADED");

    private static final Map<String, String> DESCRIPTIONS = Map.ofEntries(
            Map.entry("BOOKED", "Booked"), Map.entry("MANIFESTED", "Packed on a manifest to the next hub"),
            Map.entry("IN_TRANSIT", "In transit"), Map.entry("REACHED_HUB", "Reached a hub / branch"),
            Map.entry("OUT_FOR_DELIVERY", "Out for delivery"), Map.entry("DELIVERY_FAILED", "Delivery attempt failed"),
            Map.entry("DELIVERED", "Delivered"), Map.entry("RTO_INITIATED", "Return to origin started"),
            Map.entry("RTO_IN_TRANSIT", "Returning to origin"), Map.entry("RTO_DELIVERED", "Returned to origin"),
            Map.entry("CANCELLED", "Cancelled"), Map.entry("POD_UPLOADED", "Proof of delivery added"));

    public record Event(String code, String description) {
    }

    private final DeliveryAssignmentRepository assignments;
    private final ShipmentAssetRepository assets;
    private final FileStoragePort files;
    private final ServiceTypeRepository serviceTypes;

    @PersistenceContext
    private EntityManager em;

    public static String describe(String code) {
        return DESCRIPTIONS.getOrDefault(code, code);
    }

    /** A status-history line as a partner event; null for a line a partner has no use for (an internal note). */
    public Event event(ShipmentStatus status, ShipmentStatus previous, String remarks, boolean rto) {
        String r = remarks == null ? "" : remarks.trim();
        String code = switch (status) {
            case BOOKED -> status == previous ? null : "BOOKED";
            case READY_FOR_MANIFEST -> r.startsWith("Return to sender started") ? "RTO_INITIATED" : status == previous ? null : "REACHED_HUB";
            case MANIFEST_CREATED -> rto ? "RTO_IN_TRANSIT" : "MANIFESTED";
            case DISPATCHED, FORWARDED -> rto ? "RTO_IN_TRANSIT" : "IN_TRANSIT";
            case IN_SCAN -> {
                if (r.startsWith("Delivery attempt")) yield "DELIVERY_FAILED";
                if (r.startsWith("Return to sender started")) yield "RTO_INITIATED";
                if (r.startsWith("Taken off DRS") || status == previous) yield null;
                yield rto ? "RTO_IN_TRANSIT" : "REACHED_HUB";
            }
            case OUT_FOR_DELIVERY -> "OUT_FOR_DELIVERY";
            case DELIVERED -> "DELIVERED";
            case RETURNED -> "RTO_DELIVERED";
            case CANCELLED -> "CANCELLED";
        };
        if (code == null) return null;
        String text = describe(code);
        if ("DELIVERY_FAILED".equals(code) || "RTO_INITIATED".equals(code) || "CANCELLED".equals(code)) {
            text = r.isEmpty() ? text : r;
        }
        return new Event(code, text);
    }

    /** The shipment's status now, as a public code. */
    public String code(Shipment s) {
        return switch (s.getStatus()) {
            case BOOKED -> "BOOKED";
            case READY_FOR_MANIFEST, IN_SCAN -> s.isRto() ? "RTO_IN_TRANSIT" : s.isUndeliveredOpen() ? "DELIVERY_FAILED" : "REACHED_HUB";
            case MANIFEST_CREATED -> s.isRto() ? "RTO_IN_TRANSIT" : "MANIFESTED";
            case DISPATCHED, FORWARDED -> s.isRto() ? "RTO_IN_TRANSIT" : "IN_TRANSIT";
            case OUT_FOR_DELIVERY -> "OUT_FOR_DELIVERY";
            case DELIVERED -> "DELIVERED";
            case RETURNED -> "RTO_DELIVERED";
            case CANCELLED -> "CANCELLED";
        };
    }

    /** Where a step happened: the branch's city, else its name. */
    public String location(UUID branchId) {
        if (branchId == null) return null;
        try {
            List<?> rows = em.createNativeQuery("SELECT city, branch_name FROM branches WHERE id = :id")
                    .setParameter("id", TimeOrderedUuid.toBytes(branchId)).getResultList();
            if (rows.isEmpty()) return null;
            Object[] r = (Object[]) rows.get(0);
            return r[0] != null && !r[0].toString().isBlank() ? r[0].toString() : r[1] == null ? null : r[1].toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Receiver, time and the POD files as links that work for {@code ttl} (the files themselves stay private). */
    public PartnerApiService.Pod pod(Shipment s, Duration ttl) {
        DeliveryAssignment a = assignments.findByShipmentIdWithinCompany(s.getId(), s.getCompanyId()).orElse(null);
        List<String> links = new ArrayList<>();
        for (ShipmentAsset asset : assets.findAllByShipmentIdWithinCompany(s.getId(), s.getCompanyId())) {
            if (asset.getAssetType() != ShipmentAssetType.POD) continue;
            try {
                links.add(files.presignGet(asset.getAssetUrl(), ttl));
            } catch (RuntimeException e) {
                log.debug("Partner API: POD link not signed: {}", e.getMessage());
            }
        }
        if (a == null && links.isEmpty()) return null;
        return new PartnerApiService.Pod(a == null ? null : a.getReceiverName(), a == null ? null : a.getReceiverRelation(),
                a == null ? null : a.getDeliveredAt(), links);
    }

    public String serviceName(Shipment s) {
        return s.getServiceTypeId() == null ? null : serviceTypes.findById(s.getServiceTypeId()).map(x -> x.getName()).orElse(null);
    }
}
