package com.courier.modules.shipment.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.pod.domain.PodVerificationStatus;
import com.courier.modules.shipment.api.dto.PublicShipmentTicketRequest;
import com.courier.modules.shipment.api.dto.PublicShipmentTicketResponse;
import com.courier.modules.shipment.api.dto.PublicTicketEventResponse;
import com.courier.modules.shipment.api.dto.PublicTrackDetailResponse;
import com.courier.modules.shipment.api.dto.PublicTrackEventResponse;
import com.courier.modules.shipment.api.dto.PublicTrackPodResponse;
import com.courier.modules.shipment.api.dto.PublicTrackProofPhotoResponse;
import com.courier.modules.shipment.api.dto.PublicTrackResponse;
import com.courier.modules.shipment.api.dto.PublicTrackTicketResponse;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.DeliveryJourney;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.support.domain.CompanyTicketSequenceRepository;
import com.courier.modules.support.domain.Ticket;
import com.courier.modules.support.domain.TicketCategory;
import com.courier.modules.support.domain.TicketCategoryRepository;
import com.courier.modules.support.domain.TicketPriority;
import com.courier.modules.support.domain.TicketRepository;
import com.courier.modules.support.domain.TicketStatus;
import com.courier.modules.support.domain.TicketStatusHistory;
import com.courier.modules.support.domain.TicketStatusHistoryRepository;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PublicTrackingServiceImpl implements PublicTrackingService {

    private static final String ENTITY = "Shipment";
    private static final Duration POD_LINK_TTL = Duration.ofMinutes(15);
    private static final String COMPLAINT_CATEGORY_NAME = "Shipment Issue";
    // TicketStatusHistory.changedByUserId is NOT NULL — there is no established "system
    // actor" convention in this codebase yet (raiseSystemTicket passes null there too, but
    // that path has never actually been exercised against the real DB; it would fail the
    // same way). A nil UUID reads unambiguously as "no human actor" without inventing a
    // fake user row.
    private static final UUID PUBLIC_ACTOR_ID = new UUID(0L, 0L);

    private final ShipmentRepository shipmentRepository;
    private final ShipmentStatusHistoryRepository shipmentStatusHistoryRepository;
    private final ShipmentAssetRepository shipmentAssetRepository;
    private final PodVerificationRepository podVerificationRepository;
    private final TicketRepository ticketRepository;
    private final TicketCategoryRepository ticketCategoryRepository;
    private final TicketStatusHistoryRepository ticketStatusHistoryRepository;
    private final CompanyTicketSequenceRepository ticketSequenceRepository;
    private final BranchRepository branchRepository;
    private final com.courier.modules.company.domain.CompanyRepository companyRepository;
    private final FileStoragePort fileStoragePort;
    private final PublicTrackVerificationLimiter verificationLimiter;
    private final java.util.Optional<com.courier.modules.shipment.domain.CourierBookingTrackingPort> courierBookings;

    /** The delivery record, for a POD captured from Delivery Updation (no POD Review entry). Optional so the
     *  hand-built service in tests keeps working; Spring always sets it. */
    private com.courier.modules.shipment.domain.DeliveryAssignmentRepository deliveryAssignments;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDeliveryAssignments(com.courier.modules.shipment.domain.DeliveryAssignmentRepository deliveryAssignments) {
        this.deliveryAssignments = deliveryAssignments;
    }

    /** The outside courier's journey. Optional for the same reason as {@link #deliveryAssignments}. */
    private com.courier.modules.shipment.domain.PartnerTrackingPort partnerTracking;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPartnerTracking(com.courier.modules.shipment.domain.PartnerTrackingPort partnerTracking) {
        this.partnerTracking = partnerTracking;
    }

    @Override
    @Transactional(readOnly = true)
    public PublicTrackResponse track(String number) {
        Shipment shipment;
        try {
            shipment = findShipment(number);
        } catch (ResourceNotFoundException notOurs) {
            // Not an OCCPL shipment: it may be a customer-portal booking delivered by an outside courier.
            var courier = courierBookings.flatMap(p -> p.findByAwb(number));
            if (courier.isEmpty()) {
                throw notOurs;
            }
            return fromCourier(courier.get());
        }

        List<com.courier.modules.shipment.domain.ShipmentStatusHistory> history =
                com.courier.modules.shipment.domain.ShipmentSteps.withoutUndoneLoadingSheets(
                        shipmentStatusHistoryRepository.findAllByShipmentIdOrderByChangedAtAsc(shipment.getId()));
        List<DeliveryJourney.Step> journeySteps = DeliveryJourney.of(history);
        List<PublicTrackEventResponse> timeline = java.util.stream.IntStream.range(0, history.size())
                // A note on a booked shipment (a self drop received at the branch) is not a second booking.
                .filter(i -> !(history.get(i).getStatus() == ShipmentStatus.BOOKED
                        && history.get(i).getPreviousStatus() == ShipmentStatus.BOOKED))
                .mapToObj(i -> PublicTrackEventResponse.of(history.get(i).getStatus(), history.get(i).getChangedAt(), journeySteps.get(i)))
                .toList();

        // The website shows an expected delivery date only once the shipment has been outscanned (owner, 2026-12-19):
        // from then on it is outscan date + delivery time.
        boolean outscanned = timeline.stream().anyMatch(e -> e.status() == ShipmentStatus.DISPATCHED);
        var journey = partnerTracking == null ? Optional.<com.courier.modules.shipment.domain.PartnerTracking>empty()
                : partnerTracking.forShipment(shipment.getCompanyId(), shipment.getId(), shipment.getStatus());
        PublicTrackResponse answer = withBrand(new PublicTrackResponse(
                shipment.getTrackingNumber(), shipment.getShipmentNumber(), shipment.getStatus(),
                shipment.getBookingDate(), outscanned ? shipment.getExpectedDeliveryDate() : null,
                shipment.getFromCity(), shipment.getToCity(), timeline), shipment.getCompanyId())
                .withCurrentLocation(resolveCurrentLocation(shipment, shipment.getCompanyId()))
                .withCurrentStep(DeliveryJourney.current(shipment))
                // A delivery user can stand for an outside courier too: the parcel is then on its way there, not at the door.
                .inTransitWithPartnerIf(withPartner(shipment)
                        || journey.map(com.courier.modules.shipment.domain.PartnerTracking::withCourier).orElse(false));
        return journey.map(answer::withPartner).orElse(answer);
    }

    /**
     * True when the shipment's DRS names a co-loader or a vendor, whether or not it also names one of our delivery boys
     * (a DRS may name any combination): the parcel goes on to the partner, so the customer sees "In transit".
     */
    private boolean withPartner(Shipment shipment) {
        if (deliveryAssignments == null) return false;
        return deliveryAssignments.findByShipmentIdWithinCompany(shipment.getId(), shipment.getCompanyId())
                .map(a -> a.getCoLoaderId() != null || a.getVendorBranchId() != null)
                .orElse(false);
    }

    /**
     * Proof of delivery and every proof photo, for a caller who passed the phone check. No POD Review gate: the latest
     * POD photo and signature are shown whatever their review status. Delivered time / by / received
     * by come from {@link #resolvePod} when it has them, else from the delivery record. Null when there is nothing.
     */
    private PublicTrackPodResponse verifiedPod(Shipment shipment) {
        UUID companyId = shipment.getCompanyId();
        List<ShipmentAsset> assets = shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
        String photo = latestAssetUrl(assets, ShipmentAssetType.POD, "PHOTO");
        String signature = latestAssetUrl(assets, ShipmentAssetType.POD, "SIGNATURE");
        List<PublicTrackProofPhotoResponse> proofs = assets.stream()
                .filter(a -> a.getAssetType() == ShipmentAssetType.POD && "PROOF".equals(a.getKind()) && a.getAssetUrl() != null)
                .map(a -> new PublicTrackProofPhotoResponse(fileStoragePort.presignGet(a.getAssetUrl(), POD_LINK_TTL), a.getCapturedAt()))
                .toList();

        PublicTrackPodResponse facts = resolvePod(shipment, companyId);
        String deliveredBy = facts != null ? facts.deliveredBy() : null;
        Instant deliveredAt = facts != null ? facts.deliveredAt() : null;
        String receivedBy = facts != null ? facts.receivedBy() : null;
        if (facts == null && shipment.getStatus() == ShipmentStatus.DELIVERED && deliveryAssignments != null) {
            var delivery = deliveryAssignments.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                    .filter(d -> d.getStatus() == com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED)
                    .orElse(null);
            if (delivery != null) {
                deliveredAt = delivery.getDeliveredAt();
                receivedBy = receivedBy(delivery.getReceiverName(), delivery.getReceiverRelation());
            }
        }
        if (photo == null && signature == null && proofs.isEmpty() && facts == null) {
            return null;
        }
        return new PublicTrackPodResponse(
                photo != null ? fileStoragePort.presignGet(photo, POD_LINK_TTL) : null,
                signature != null ? fileStoragePort.presignGet(signature, POD_LINK_TTL) : null,
                deliveredBy, deliveredAt, receivedBy, proofs);
    }

    /** The tracking page shows the company the shipment belongs to: its name and logo (uploaded, else its logo link). */
    private PublicTrackResponse withBrand(PublicTrackResponse r, UUID companyId) {
        if (companyId == null) return r;
        return companyRepository.findByCompanyId(companyId)
                .map(c -> r.withCompany(c.getCompanyName(),
                        c.getLogoDataUrl() != null && !c.getLogoDataUrl().isBlank() ? c.getLogoDataUrl() : blankToNullBrand(c.getLogo())))
                .orElse(r);
    }

    private static String blankToNullBrand(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Override
    @Transactional(readOnly = true)
    public PublicTrackDetailResponse verifyAndGetDetail(String number, String phoneLast4) {
        Shipment shipment = findShipment(number);
        verifyPhone(shipment, phoneLast4);
        return detail(shipment, true);
    }

    @Override
    @Transactional(readOnly = true)
    public PublicTrackDetailResponse getOpenDetail(String number) {
        return detail(findShipment(number), false);
    }

    /**
     * {@code verified}: the caller passed the phone check, so the sender's phone and tickets are
     * included. The receiver's phone and delivery pincode are always included.
     */
    private PublicTrackDetailResponse detail(Shipment shipment, boolean verified) {
        UUID companyId = shipment.getCompanyId();
        String currentLocation = resolveCurrentLocation(shipment, companyId);
        PublicTrackPodResponse pod = verifiedPod(shipment);
        List<PublicTrackTicketResponse> tickets = verified
                ? ticketRepository.findAllByRelatedShipmentIdWithinCompany(shipment.getId(), companyId)
                        .stream()
                        .map(t -> toTicketResponse(t, companyId))
                        .toList()
                : List.of();

        return new PublicTrackDetailResponse(
                shipment.getSenderName(), shipment.getSenderAddress(), verified ? shipment.getSenderContact() : null,
                shipment.getReceiverName(), shipment.getReceiverAddress(), shipment.getReceiverContact(),
                shipment.getDeliveryPincode(),
                currentLocation, pod, tickets);
    }

    @Override
    @Transactional
    public PublicShipmentTicketResponse raiseTicket(String number, PublicShipmentTicketRequest request) {
        Shipment shipment = findShipment(number);
        verifyPhone(shipment, request.phoneLast4());

        UUID companyId = shipment.getCompanyId();
        TicketCategory category = ticketCategoryRepository.findByNameIgnoreCase(COMPLAINT_CATEGORY_NAME)
                .orElseThrow(() -> {
                    log.error("Public shipment ticket raised but category '{}' is missing", COMPLAINT_CATEGORY_NAME);
                    return new BusinessRuleException(ErrorCode.SERVICE_UNAVAILABLE,
                            "This isn't available right now. Please call or email us directly.");
                });

        Ticket ticket = Ticket.builder()
                .ticketNumber(nextTicketNumber(companyId))
                .subject(request.subject())
                .description("Raised from the public tracking page for shipment " + shipment.getShipmentNumber()
                        + ".\n\n" + request.message())
                .categoryId(category.getId())
                .priority(TicketPriority.MEDIUM)
                .status(TicketStatus.OPEN)
                .relatedShipmentId(shipment.getId())
                .escalated(false)
                .build();
        // Same reasoning as PublicLeadServiceImpl: no CompanyContext is bound for an
        // unauthenticated request, so this must be set explicitly rather than relying on
        // CompanyEntityListener's auto-stamp.
        ticket.setCompanyId(companyId);
        Ticket saved = ticketRepository.save(ticket);

        // Same "one immutable row per transition, fromStatus null at creation" shape
        // TicketServiceImpl.create() writes — without this, the ticket would show a
        // status-update flow of nothing, unlike every authenticated-path ticket.
        TicketStatusHistory history = TicketStatusHistory.builder()
                .ticketId(saved.getId())
                .fromStatus(null)
                .toStatus(TicketStatus.OPEN)
                .changedByUserId(PUBLIC_ACTOR_ID)
                .remarks("Raised via public tracking page")
                .build();
        history.setCompanyId(companyId);
        ticketStatusHistoryRepository.save(history);

        log.info("Public shipment ticket {} raised for {}", saved.getTicketNumber(), shipment.getTrackingNumber());
        return new PublicShipmentTicketResponse(saved.getTicketNumber());
    }

    /** Shared second-factor gate for both {@link #verifyAndGetDetail} and {@link
     *  #raiseTicket} — same rate-limiter key (shipment number), so raising a ticket can't
     *  be used as a second avenue to brute-force the phone code. */
    private void verifyPhone(Shipment shipment, String phoneLast4) {
        String limiterKey = shipment.getShipmentNumber();
        verificationLimiter.checkAllowed(limiterKey);

        if (!matchesLast4(shipment.getReceiverContact(), phoneLast4)) {
            verificationLimiter.recordFailure(limiterKey);
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                    "Verification failed. Check the phone number and try again.");
        }
        verificationLimiter.reset(limiterKey);
    }

    private String nextTicketNumber(UUID companyId) {
        byte[] companyIdBytes = TimeOrderedUuid.toBytes(companyId);
        ticketSequenceRepository.advance(companyIdBytes);
        long serial = ticketSequenceRepository.nextValue();
        return "TKT-%06d".formatted(serial);
    }

    private static final java.time.ZoneId INDIA = java.time.ZoneId.of("Asia/Kolkata");

    /** An outside courier's booking as the public page shows it: booked, then the courier's last saved stage. */
    private static PublicTrackResponse fromCourier(com.courier.modules.shipment.domain.CourierBookingTrackingPort.CourierTrack t) {
        ShipmentStatus status = switch (t.stage() == null ? "" : t.stage()) {
            case "PICKED_UP" -> ShipmentStatus.IN_SCAN;
            case "IN_TRANSIT" -> ShipmentStatus.DISPATCHED;
            case "OUT_FOR_DELIVERY" -> ShipmentStatus.OUT_FOR_DELIVERY;
            case "DELIVERED" -> ShipmentStatus.DELIVERED;
            case "RETURNED" -> ShipmentStatus.RETURNED;
            case "CANCELLED" -> ShipmentStatus.CANCELLED;
            default -> ShipmentStatus.BOOKED;
        };
        List<PublicTrackEventResponse> timeline = new java.util.ArrayList<>();
        timeline.add(new PublicTrackEventResponse(ShipmentStatus.BOOKED, t.bookedAt()));
        if (status != ShipmentStatus.BOOKED) {
            timeline.add(new PublicTrackEventResponse(status, t.statusAt()));
        }
        return new PublicTrackResponse(t.trackingNumber(), t.reference(), status,
                t.bookedAt() == null ? null : t.bookedAt().atZone(INDIA).toLocalDate(), null, t.fromCity(), t.toCity(), timeline,
                t.courierName(), t.statusText(), t.location());
    }

    private Shipment findShipment(String number) {
        String trimmed = number == null ? "" : number.trim();
        if (trimmed.isEmpty()) {
            throw new ResourceNotFoundException(ENTITY, number);
        }

        List<Shipment> matches = shipmentRepository
                .findAllByTrackingNumberOrShipmentNumberForPublicTracking(trimmed);
        if (matches.isEmpty()) {
            // The co-loader's own number for a forwarded shipment (V181) — customers often only have that one.
            matches = shipmentRepository.findAllByForwarderNumberForPublicTracking(trimmed);
        }
        if (matches.isEmpty()) {
            throw new ResourceNotFoundException(ENTITY, trimmed);
        }
        if (matches.size() > 1) {
            // tracking_number is only unique per company — two different companies can
            // genuinely share one. There is no way to tell which the caller means without
            // some other identifying detail, and guessing risks showing one customer's
            // shipment to someone else entirely, so this fails the same way "not found"
            // does rather than picking one.
            log.warn("Public tracking lookup for '{}' matched {} shipments across companies; "
                    + "refusing to guess", trimmed, matches.size());
            throw new ResourceNotFoundException(ENTITY, trimmed);
        }
        return matches.get(0);
    }

    private boolean matchesLast4(String contact, String phoneLast4) {
        if (contact == null || phoneLast4 == null) {
            return false;
        }
        String digits = contact.replaceAll("\\D", "");
        // The placeholder means "no number": its last 4 digits are known to everyone, so it proves nothing.
        if (digits.length() < 4 || digits.endsWith(Customer.PLACEHOLDER_MOBILE)) {
            return false;
        }
        return digits.substring(digits.length() - 4).equals(phoneLast4);
    }

    private String resolveCurrentLocation(Shipment shipment, UUID companyId) {
        UUID branchId = shipment.getCurrentLocationId();
        if (branchId == null) {
            return null;
        }
        return branchRepository.findByIdWithinCompany(branchId, companyId)
                .map(this::formatBranchLocation)
                .orElse(null);
    }

    private String formatBranchLocation(Branch branch) {
        if (branch.getCity() != null && !branch.getCity().isBlank()) {
            return branch.getBranchName() + ", " + branch.getCity();
        }
        return branch.getBranchName();
    }

    /**
     * Delivered time, by and receiver (with the photo and signature) as POD Review and the delivery record allow.
     * <ul>
     *   <li>POD Review approved the capture ({@code PASS}): shown, with the reviewer's delivered-by and time.</li>
     *   <li>POD Review holds the capture (awaiting review or rejected): not shown; the reviewer's decision wins.</li>
     *   <li>No POD Review entry (the delivery was saved from Delivery or Delivery Updation): shown once the shipment
     *       is delivered, with the delivered time and who received it.</li>
     * </ul>
     * Photo and signature links are always presigned here: this response goes to an unauthenticated caller, so a
     * permanent link is never handed out, unlike the authenticated POD endpoints.
     */
    private PublicTrackPodResponse resolvePod(Shipment shipment, UUID companyId) {
        Optional<PodVerification> latest = podVerificationRepository
                .findLatestByShipmentIdWithinCompany(shipment.getId(), companyId);
        String deliveredBy;
        Instant deliveredAt;
        String receivedBy = null;
        if (latest.isPresent()) {
            if (latest.get().getVerificationStatus() != PodVerificationStatus.PASS) {
                return null;
            }
            deliveredBy = latest.get().getDeliveredBy();
            deliveredAt = latest.get().getVerifiedAt();
        } else {
            if (shipment.getStatus() != ShipmentStatus.DELIVERED || deliveryAssignments == null) {
                return null;
            }
            var delivery = deliveryAssignments.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                    .filter(a -> a.getStatus() == com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED)
                    .orElse(null);
            if (delivery == null) {
                return null;
            }
            deliveredBy = null;
            deliveredAt = delivery.getDeliveredAt();
            receivedBy = receivedBy(delivery.getReceiverName(), delivery.getReceiverRelation());
        }

        List<ShipmentAsset> assets = shipmentAssetRepository
                .findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
        String photoUrl = latestAssetUrl(assets, ShipmentAssetType.POD, "PHOTO");
        String signatureUrl = latestAssetUrl(assets, ShipmentAssetType.POD, "SIGNATURE");
        if (latest.isEmpty() && photoUrl == null && signatureUrl == null && receivedBy == null) {
            return null;
        }

        return new PublicTrackPodResponse(
                photoUrl != null ? fileStoragePort.presignGet(photoUrl, POD_LINK_TTL) : null,
                signatureUrl != null ? fileStoragePort.presignGet(signatureUrl, POD_LINK_TTL) : null,
                deliveredBy,
                deliveredAt,
                receivedBy);
    }

    /** "Ramesh (Security)", "Ramesh", or null. */
    private static String receivedBy(String name, String relation) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return relation == null || relation.isBlank() ? name.trim() : name.trim() + " (" + relation.trim() + ")";
    }

    /** Same "newest row for this (type, kind) wins" idiom as {@code ShipmentMapper}. */
    private String latestAssetUrl(List<ShipmentAsset> assets, ShipmentAssetType type, String kind) {
        return assets.stream()
                .filter(a -> a.getAssetType() == type && kind.equals(a.getKind()))
                .findFirst()
                .map(ShipmentAsset::getAssetUrl)
                .orElse(null);
    }

    private PublicTrackTicketResponse toTicketResponse(Ticket ticket, UUID companyId) {
        List<PublicTicketEventResponse> history = ticketStatusHistoryRepository
                .findByTicket(ticket.getId(), companyId)
                .stream()
                .map(h -> new PublicTicketEventResponse(h.getToStatus().name(), h.getCreatedAt()))
                .toList();

        return new PublicTrackTicketResponse(
                ticket.getTicketNumber(), ticket.getSubject(),
                ticket.getStatus() != null ? ticket.getStatus().name() : null,
                ticket.getPriority() != null ? ticket.getPriority().name() : null,
                ticket.getCreatedAt(), ticket.getResolvedAt(), history);
    }
}
