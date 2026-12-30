package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.BranchLookupPort;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only views of a portal account's shipments ({@code shipments.business_customer_id} is the account's customer or one of
 * its sub-customers; the portal passes that set) for the customer portal. No {@code @PreAuthorize}: the portal resolves the customer from the
 * signed-in account and passes it in; nothing else may call this with a customer id from a request.
 */
@Service
@RequiredArgsConstructor
public class ShipmentPortalQueries {

    private static final int MAX_RECENT = 50;

    private final ShipmentRepository repository;
    private final ShipmentStatusHistoryRepository history;
    private final BranchLookupPort branches;
    private final com.courier.modules.shipment.domain.DeliveryAssignmentRepository deliveries;
    private final com.courier.modules.shipment.domain.ShipmentAssetRepository assets;
    private final com.courier.modules.pod.domain.PodVerificationRepository podVerifications;
    private final com.courier.modules.shipment.application.storage.FileStoragePort files;

    /** How long a POD photo/signature link works (the same as public tracking's). */
    private static final java.time.Duration POD_LINK_TTL = java.time.Duration.ofMinutes(15);

    /** Shipments per status over these business customers (zero for every status none has). */
    @Transactional(readOnly = true)
    public Map<ShipmentStatus, Long> statusCounts(UUID companyId, Collection<UUID> customerIds) {
        Map<ShipmentStatus, Long> counts = new EnumMap<>(ShipmentStatus.class);
        for (ShipmentStatus s : ShipmentStatus.values()) {
            counts.put(s, 0L);
        }
        if (customerIds == null || customerIds.isEmpty()) {
            return counts;
        }
        repository.countByStatusForBusinessCustomers(companyId, customerIds)
                .forEach(row -> counts.put(row.getStatus(), row.getTotal()));
        return counts;
    }

    /** These business customers' latest shipments, newest first. */
    @Transactional(readOnly = true)
    public List<PortalShipment> recent(UUID companyId, Collection<UUID> customerIds, int limit) {
        if (customerIds == null || customerIds.isEmpty()) {
            return List.of();
        }
        int size = Math.max(1, Math.min(limit, MAX_RECENT));
        return repository.findRecentForBusinessCustomers(companyId, customerIds, PageRequest.of(0, size)).stream()
                .map(ShipmentPortalQueries::view)
                .toList();
    }

    /**
     * These customers' shipments booked for them at a branch (not through the portal), newest first, booked within [from, to)
     * when given. A shipment that belongs to a portal booking is left out: the portal lists those as bookings.
     */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<PortalShipment> branchBooked(UUID companyId, Collection<UUID> customerIds, Instant from,
                                                                              Instant to, org.springframework.data.domain.Pageable page) {
        if (customerIds == null || customerIds.isEmpty()) {
            return org.springframework.data.domain.Page.empty(page);
        }
        return repository.findBranchBookedForBusinessCustomers(companyId, customerIds, from, to, page).map(ShipmentPortalQueries::view);
    }

    /**
     * One shipment of these business customers with its status history, oldest first. Empty when the shipment is not one of
     * theirs — the portal answers that as "not found", never as "forbidden". Each step carries its branch name only; staff
     * remarks and user ids stay internal.
     */
    @Transactional(readOnly = true)
    public Optional<PortalTimeline> timeline(UUID companyId, Collection<UUID> customerIds, UUID shipmentId) {
        return repository.findByIdWithinCompany(shipmentId, companyId)
                .filter(s -> s.getBusinessCustomerId() != null && customerIds != null && customerIds.contains(s.getBusinessCustomerId()))
                .map(s -> timelineOf(s, companyId));
    }

    /**
     * The timeline of the shipment a branch booked from this customer's own pickup request. The caller has already looked the
     * pickup up for that customer, so the link is the proof of ownership; the shipment itself need not carry the customer (a branch
     * booking made from a pickup does not always pick the Business Customer).
     */
    @Transactional(readOnly = true)
    public Optional<PortalTimeline> timelineOfPickupShipment(UUID companyId, UUID shipmentId) {
        return repository.findByIdWithinCompany(shipmentId, companyId).map(s -> timelineOf(s, companyId));
    }

    /** The last failed delivery attempt of a portal shipment and what the customer chose, when an attempt has failed. */
    @Transactional(readOnly = true)
    public Optional<DeliveryIssue> deliveryIssue(UUID companyId, UUID shipmentId) {
        return repository.findByIdWithinCompany(shipmentId, companyId).filter(s -> s.getFailedAttempts() > 0)
                .map(s -> new DeliveryIssue(s.getFailedAttempts(),
                        s.getUndeliveredReason() == null ? null : s.getUndeliveredReason().getLabel(), s.getUndeliveredNote(),
                        s.getUndeliveredAt(), s.isUndeliveredOpen(), s.isReturnFlagged(Instant.now()),
                        s.getUndeliveredChoice() == null ? null : s.getUndeliveredChoice().name(),
                        s.getUndeliveredChoice() == null ? null : s.getUndeliveredChoice().getLabel(), s.getUndeliveredChoiceDate(),
                        s.getReceiverAddress(), s.getReceiverContact()));
    }

    /**
     * Proof of delivery of one of the customer's shipments: who received it and when, the latest photo and signature, and every
     * file the delivery operator or the office uploaded (photos, signature, proof photos, POD/proof attachments) as short-lived
     * links. No POD Review gate (the customer sees what was uploaded straight away, as public tracking does after its phone
     * check). Empty while the shipment is not delivered and has nothing uploaded.
     */
    @Transactional(readOnly = true)
    public Optional<Pod> proofOfDelivery(UUID companyId, UUID shipmentId) {
        Optional<Shipment> found = repository.findByIdWithinCompany(shipmentId, companyId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Shipment s = found.get();
        var all = assets.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(a -> a.getAssetType() == com.courier.modules.shipment.domain.ShipmentAssetType.POD && a.getAssetUrl() != null)
                .toList();
        if (s.getStatus() != ShipmentStatus.DELIVERED && all.isEmpty()) {
            return Optional.empty();
        }
        var assignment = deliveries.findByShipmentIdWithinCompany(shipmentId, companyId).orElse(null);
        String ref = s.getTrackingNumber() != null ? s.getTrackingNumber() : s.getShipmentNumber();
        List<PodFile> podFiles = new java.util.ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            podFiles.add(podFile(all.get(i), ref, all.size() - i));
        }
        return Optional.of(new Pod(s.getShipmentNumber(), s.getTrackingNumber(),
                assignment == null ? null : assignment.getReceiverName(),
                assignment != null && assignment.getDeliveredAt() != null ? assignment.getDeliveredAt() : null,
                presign(latestPod(all, "PHOTO")), presign(latestPod(all, "SIGNATURE")), false, podFiles));
    }

    private PodFile podFile(com.courier.modules.shipment.domain.ShipmentAsset a, String ref, int n) {
        String kind = switch (a.getKind() == null ? "" : a.getKind()) {
            case "PHOTO" -> "PHOTO";
            case "SIGNATURE" -> "SIGNATURE";
            case "PROOF", "ATT_PROOF" -> "PROOF";
            default -> "POD";
        };
        String label = switch (a.getKind() == null ? "" : a.getKind()) {
            case "PHOTO" -> "Delivery photo";
            case "SIGNATURE" -> "Receiver's signature";
            case "PROOF" -> "Proof photo";
            case "ATT_PROOF" -> "Proof document";
            default -> "POD document";
        };
        String path = a.getAssetUrl().toLowerCase(java.util.Locale.ROOT);
        Instant at = a.getCapturedAt() != null ? a.getCapturedAt() : a.getCreatedAt();
        int dot = path.lastIndexOf('.');
        String ext = dot < 0 || dot < path.lastIndexOf('/') ? "" : path.substring(dot);
        String filename = "POD-" + (ref == null ? "shipment" : ref) + "-" + n + ext;
        return new PodFile(kind, label, presign(a.getAssetUrl()), path.contains(".pdf"), at,
                files.presignDownload(a.getAssetUrl(), POD_LINK_TTL, filename), filename);
    }

    private static String latestPod(java.util.List<com.courier.modules.shipment.domain.ShipmentAsset> all, String kind) {
        return all.stream().filter(a -> kind.equals(a.getKind()))
                .findFirst().map(com.courier.modules.shipment.domain.ShipmentAsset::getAssetUrl).orElse(null);
    }

    private String presign(String url) {
        return url == null ? null : files.presignGet(url, POD_LINK_TTL);
    }

    /** {@code photoPending} is kept for older portal builds and is always false now. {@code files} newest first. */
    public record Pod(String shipmentNumber, String trackingNumber, String deliveredTo, Instant deliveredAt, String photoUrl,
                      String signatureUrl, boolean photoPending, List<PodFile> files) {
    }

    /**
     * One uploaded POD file: kind PHOTO, SIGNATURE, PROOF or POD; a short-lived link to show it; whether it is a PDF; when it was
     * taken; and a short-lived link that downloads it as {@code filename} instead of opening it.
     */
    public record PodFile(String kind, String label, String url, boolean pdf, Instant at, String downloadUrl, String filename) {

        public PodFile(String kind, String label, String url, boolean pdf, Instant at) {
            this(kind, label, url, pdf, at, url, null);
        }
    }

    /** Of these shipments, the ones whose last delivery attempt failed and still wait for the customer's choice (12.2 dashboard). */
    @Transactional(readOnly = true)
    public java.util.Set<UUID> awaitingDeliveryChoice(UUID companyId, java.util.Collection<UUID> shipmentIds) {
        if (shipmentIds == null || shipmentIds.isEmpty()) {
            return java.util.Set.of();
        }
        return repository.findAllById(shipmentIds).stream()
                .filter(s -> companyId.equals(s.getCompanyId()) && s.isUndeliveredOpen() && s.getUndeliveredChoice() == null)
                .map(com.courier.modules.shipment.domain.Shipment::getId)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** When a portal shipment's COD amount was collected (and paid into the customer's wallet); empty until then. */
    @Transactional(readOnly = true)
    public Optional<Instant> codCollectedAt(UUID companyId, UUID shipmentId) {
        return repository.findByIdWithinCompany(shipmentId, companyId).map(Shipment::getCodCollectedAt);
    }

    public record DeliveryIssue(int attempts, String reason, String note, Instant at, boolean open, boolean returnFlagged,
                                String choice, String choiceLabel, LocalDate choiceDate, String receiverAddress, String receiverPhone) {
    }

    private PortalTimeline timelineOf(Shipment s, UUID companyId) {
        Map<UUID, String> names = new HashMap<>();
        List<PortalStep> steps = com.courier.modules.shipment.domain.ShipmentSteps.withoutUndoneLoadingSheets(
                        history.findAllByShipmentIdWithinCompany(s.getId(), companyId)).stream()
                .map(h -> new PortalStep(h.getStatus(), h.getChangedAt(), h.getBranchId() == null ? null
                        : names.computeIfAbsent(h.getBranchId(), id -> branches.findBranch(id, companyId)
                                .map(BranchLookupPort.BranchRef::branchName).orElse(null))))
                .toList();
        return new PortalTimeline(view(s), steps, forwarded(s));
    }

    /** The courier a hub handed the shipment to, when it has (state BOOKED); the customer's tracking then follows that courier too. */
    private static Forwarded forwarded(Shipment s) {
        return s.isForwarded() ? new Forwarded(s.getForwardProvider(), s.getForwardOrderRef(), s.getForwardAwb(), s.getForwardLabelUrl(),
                s.getForwardedAt()) : null;
    }

    private static PortalShipment view(Shipment s) {
        return new PortalShipment(s.getId(), s.getShipmentNumber(), s.getTrackingNumber(), s.getBookingDate(),
                s.getStatus(), s.getReceiverName(), s.getNumberOfPackages(), s.getChargeableWeight(),
                s.getExpectedDeliveryDate(), s.getCreatedAt(), s.isRto(), s.getBusinessCustomerId(), null, null);
    }

    public record PortalTimeline(PortalShipment shipment, List<PortalStep> steps, Forwarded forwarded) {

        public PortalTimeline(PortalShipment shipment, List<PortalStep> steps) {
            this(shipment, steps, null);
        }
    }

    /** The courier partner a hub handed the shipment to (provider code, its order reference and AWB, label, and when). */
    public record Forwarded(String providerCode, String orderRef, String awb, String labelUrl, Instant at) {
    }

    public record PortalStep(ShipmentStatus status, Instant at, String branchName) {
    }

    /**
     * What the portal shows of a shipment: no charges or staff data. {@code customerId}/{@code customerCode}/{@code customerName}
     * say whose shipment it is (the account's own customer or one of its sub-customers); code and name are filled in by the
     * portal and may be null.
     */
    public record PortalShipment(UUID id, String shipmentNumber, String trackingNumber, LocalDate bookingDate,
                                 ShipmentStatus status, String receiverName, Integer packages,
                                 BigDecimal chargeableWeight, LocalDate expectedDeliveryDate, Instant createdAt, boolean rto,
                                 UUID customerId, String customerCode, String customerName) {

        public PortalShipment(UUID id, String shipmentNumber, String trackingNumber, LocalDate bookingDate, ShipmentStatus status,
                              String receiverName, Integer packages, BigDecimal chargeableWeight, LocalDate expectedDeliveryDate,
                              Instant createdAt, boolean rto) {
            this(id, shipmentNumber, trackingNumber, bookingDate, status, receiverName, packages, chargeableWeight, expectedDeliveryDate,
                    createdAt, rto, null, null, null);
        }

        /** The same shipment labelled with its customer's code and name. */
        public PortalShipment withCustomer(String code, String name) {
            return new PortalShipment(id, shipmentNumber, trackingNumber, bookingDate, status, receiverName, packages, chargeableWeight,
                    expectedDeliveryDate, createdAt, rto, customerId, code, name);
        }

        public PortalShipment(UUID id, String shipmentNumber, String trackingNumber, LocalDate bookingDate, ShipmentStatus status,
                              String receiverName, Integer packages, BigDecimal chargeableWeight, LocalDate expectedDeliveryDate,
                              Instant createdAt) {
            this(id, shipmentNumber, trackingNumber, bookingDate, status, receiverName, packages, chargeableWeight, expectedDeliveryDate,
                    createdAt, false);
        }
    }
}
