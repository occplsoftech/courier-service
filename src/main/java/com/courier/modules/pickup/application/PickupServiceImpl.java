package com.courier.modules.pickup.application;

import static com.courier.shared.security.SecurityUtils.denyDeliveryPerson;
import com.courier.modules.company.application.BranchPincodeMappingService;
import com.courier.modules.company.application.BranchService;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.pdp.application.PdpEarningService;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.pickup.domain.PickupStatus;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PickupServiceImpl implements PickupService {

    private static final String ENTITY = "PickupRequest";
    /** Who raises, edits, routes and cancels pickups: the company's admin only. A partner's own
     *  branch manager works assigned pickups (READ-gated actions below) but never routes them. */
    private static final String STAFF = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String READ = "isAuthenticated()";

    private final PickupRequestRepository pickups;
    private final BranchService branchService;
    private final UserService userService;
    private final AuditService auditService;
    private final PdpEarningService earningService;
    private final BranchPincodeMappingService pincodeMappings;
    private final PincodeCoverageLookupPort coverage;
    private final com.courier.modules.company.domain.BranchRepository branches;
    private final com.courier.modules.shipment.application.ShipmentService shipmentService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    @PreAuthorize(STAFF)
    public PickupRequest create(SaveCommand c) {
        UUID companyId = requireCompany();
        PickupRequest p = PickupRequest.builder().pickupNo(nextPickupNo(companyId)).build();
        apply(p, c);
        if (c.pdpBranchId() != null) {
            requirePartner(c.pdpBranchId());
            p.setPdpBranchId(c.pdpBranchId());
            p.setAssignedAt(Instant.now());
            p.setStatus(PickupStatus.ASSIGNED);
        }
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_CREATED, saved);
        return saved;
    }

    @Override
    @Transactional
    public PickupRequest createFromCustomerPortal(SaveCommand c) {
        UUID companyId = requireCompany();
        if (c.customerId() == null) {
            throw new BusinessRuleException("A portal pickup must name its customer.");
        }
        PickupRequest p = PickupRequest.builder().pickupNo(nextPickupNo(companyId)).build();
        apply(p, c);
        // The branch the pickup pincode is mapped to owns it and assigns it to its pickup team.
        coverage.findByPincode(c.pincode())
                .flatMap(ref -> pincodeMappings.findBranchForPincode(ref.pincodeId()))
                .filter(b -> b.isActive() && b.getBranchType() != BranchType.PICKUP_DELIVERY_PARTNER)
                .ifPresent(b -> p.setBookingBranchId(b.getId()));
        PickupRequest saved = pickups.save(p);
        auditService.record(AuditAction.PICKUP_CREATED, ENTITY, saved.getId(),
                Map.of("pickupNo", saved.getPickupNo(), "status", saved.getStatus().name(), "source", "CUSTOMER_PORTAL"));
        log.info("Pickup {} requested from the customer portal for customer {}", saved.getPickupNo(), c.customerId());
        return saved;
    }

    @Override
    @Transactional
    public PickupRequest reserveShipmentNo(UUID id, String shipmentNo) {
        PickupRequest p = load(id);
        if (p.getShipmentId() == null) {
            p.setShipmentNo(shipmentNo);
        }
        return pickups.save(p);
    }

    @Override
    @Transactional
    public PickupRequest attachPortalShipment(UUID id, UUID shipmentId, String shipmentNo, UUID bookingBranchId) {
        PickupRequest p = load(id);
        p.setShipmentId(shipmentId);
        p.setShipmentNo(shipmentNo);
        p.setBookingBranchId(bookingBranchId);
        return pickups.save(p);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<PickupRequest> findByNumberForCustomer(String pickupNo, UUID customerId) {
        return pickups.findByPickupNo(requireCompany(), pickupNo).filter(p -> customerId.equals(p.getCustomerId()));
    }

    @Override
    @Transactional
    @PreAuthorize(STAFF)
    public PickupRequest update(UUID id, SaveCommand c) {
        PickupRequest p = load(id);
        if (p.getStatus() != PickupStatus.REQUESTED && p.getStatus() != PickupStatus.ASSIGNED) {
            throw new BusinessRuleException("Only a pickup that is still Requested or Assigned can be edited.");
        }
        if (c.expectedVersion() != null && !Objects.equals(p.getVersion(), c.expectedVersion())) {
            throw new ObjectOptimisticLockingFailureException(PickupRequest.class, p.getId());
        }
        apply(p, c);
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_UPDATED, saved);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public PickupRequest get(UUID id) {
        PickupRequest p = load(id);
        Scope own = scope();
        if ((own.pdp() != null && !own.pdp().equals(p.getPdpBranchId()))
                || (own.booking() != null && !own.booking().equals(p.getBookingBranchId()))) {
            throw new ResourceNotFoundException(ENTITY, id);
        }
        return p;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Page<PickupRequest> search(PickupStatus status, UUID pdpBranchId, UUID bookingBranchId, String search, Pageable pageable) {
        denyDeliveryPerson();
        Scope own = scope();
        String term = search == null || search.isBlank() ? null : search.trim();
        return pickups.search(requireCompany(), status, own.pdp() != null ? own.pdp() : pdpBranchId,
                own.booking() != null ? own.booking() : bookingBranchId, term, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Map<PickupStatus, Long> stats(UUID bookingBranchId) {
        denyDeliveryPerson();
        Map<PickupStatus, Long> out = new EnumMap<>(PickupStatus.class);
        for (PickupStatus s : PickupStatus.values()) {
            out.put(s, 0L);
        }
        Scope own = scope();
        for (Object[] row : pickups.countByStatus(requireCompany(), own.pdp(), own.booking() != null ? own.booking() : bookingBranchId)) {
            out.merge(((PickupStatus) row[0]).shownAs((ShipmentStatus) row[1]), (Long) row[2], Long::sum);
        }
        return out;
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest assign(UUID id, UUID pdpBranchId) {
        PickupRequest p = load(id);
        requireMayRoute(p);
        requireNotMoved(p);
        requirePartner(pdpBranchId);
        p.moveTo(PickupStatus.ASSIGNED);
        p.setPdpBranchId(pdpBranchId);
        p.setAssignedAt(Instant.now());
        p.setAcceptedAt(null);
        p.setRejectReason(null);
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_ASSIGNED, saved);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public java.util.Optional<UUID> suggestPartner(UUID id) {
        PickupRequest p = load(id);
        requireMayRoute(p);
        return coverage.findByPincode(p.getPincode())
                .flatMap(ref -> pincodeMappings.findBranchForPincode(ref.pincodeId()))
                .filter(b -> b.getBranchType() == BranchType.PICKUP_DELIVERY_PARTNER && b.isActive() && b.isAllowPickup())
                .map(Branch::getId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public java.util.List<PartnerOption> assignablePartners() {
        Scope own = scope();
        if (own.pdp() != null) {
            return java.util.List.of(); // a partner's own staff do not route pickups
        }
        return branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(requireCompany(), com.courier.modules.company.domain.BranchStatus.ACTIVE)
                .stream().filter(b -> b.getBranchType() == BranchType.PICKUP_DELIVERY_PARTNER && b.isAllowPickup())
                .map(b -> new PartnerOption(b.getId(), b.getBranchCode(), b.getBranchName())).toList();
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest accept(UUID id) {
        PickupRequest p = loadForPartner(id);
        p.moveTo(PickupStatus.ACCEPTED);
        p.setAcceptedAt(Instant.now());
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_ACCEPTED, saved);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest reject(UUID id, String reason) {
        PickupRequest p = loadForPartner(id);
        String why = requireReason(reason, "A reason is required to reject a pickup.");
        p.moveTo(PickupStatus.REQUESTED);
        p.setRejectReason(why);
        p.setPdpBranchId(null);
        p.setAssignedAt(null);
        p.setAcceptedAt(null);
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_REJECTED, saved);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest start(UUID id) {
        PickupRequest p = loadForPartner(id);
        p.moveTo(PickupStatus.OUT_FOR_PICKUP);
        p.setStartedAt(Instant.now());
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_STARTED, saved);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest complete(UUID id, int actualParcels, BigDecimal actualWeightKg) {
        PickupRequest p = loadForPartner(id);
        if (actualParcels < 1) {
            throw new BusinessRuleException("Collected parcels must be at least 1.");
        }
        if (actualWeightKg == null || actualWeightKg.signum() <= 0) {
            throw new BusinessRuleException("Collected weight must be greater than zero.");
        }
        p.moveTo(PickupStatus.PICKED_UP);
        p.setActualParcels(actualParcels);
        p.setActualWeightKg(actualWeightKg);
        p.setPickedUpAt(Instant.now());
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_COMPLETED, saved);
        if (saved.getShipmentId() != null) {
            // The customer's portal booking already issued the shipment: collecting the parcel finishes the pickup, no second booking.
            saved.moveTo(PickupStatus.BOOKED);
            saved = pickups.save(saved);
            earningService.recordPickup(saved.getPdpBranchId(), saved.getId(), saved.getPickupNo(), saved.getPincode(),
                    saved.getActualWeightKg(), java.time.LocalDate.now(java.time.ZoneOffset.UTC));
            audit(AuditAction.PICKUP_BOOKED, saved);
            // Tells the customer their parcel was collected (Communication Center, after this commits).
            eventPublisher.publishEvent(new com.courier.modules.shipment.application.event.ShipmentEvent.PickedUp(
                    saved.getShipmentId(), saved.getCompanyId(), Instant.now()));
        }
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest fail(UUID id, String reason) {
        PickupRequest p = loadForPartner(id);
        p.setFailReason(requireReason(reason, "A reason is required to mark a pickup failed."));
        p.moveTo(PickupStatus.FAILED);
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_FAILED, saved);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest linkShipment(UUID id, UUID shipmentId, String shipmentNo) {
        PickupRequest p = loadForPartner(id);
        if (shipmentId == null) {
            throw new BusinessRuleException("A shipment is required.");
        }
        p.moveTo(PickupStatus.BOOKED);
        p.setShipmentId(shipmentId);
        p.setShipmentNo(shipmentNo);
        PickupRequest saved = pickups.save(p);
        // The partner is owed its pickup rate once the collected goods are booked. Accrued only. A self drop had no partner.
        if (!saved.isSelfDrop() && saved.getPdpBranchId() != null) {
            earningService.recordPickup(saved.getPdpBranchId(), saved.getId(), saved.getPickupNo(), saved.getPincode(),
                    saved.getActualWeightKg(), java.time.LocalDate.now(java.time.ZoneOffset.UTC));
        }
        audit(AuditAction.PICKUP_BOOKED, saved);
        eventPublisher.publishEvent(new com.courier.modules.pickup.domain.PickupShipmentLinked(saved.getCompanyId(), saved.getId(),
                saved.getPickupNo(), shipmentId));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(STAFF)
    public PickupRequest cancel(UUID id, String reason) {
        PickupRequest p = load(id);
        p.setCancelReason(requireReason(reason, "A reason is required to cancel a pickup."));
        p.moveTo(PickupStatus.CANCELLED);
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_CANCELLED, saved);
        return saved;
    }

    @Override
    @Transactional
    public PickupRequest rescheduleForCustomer(String pickupNo, UUID customerId, java.time.LocalDate date, String slot) {
        PickupRequest p = findByNumberForCustomer(pickupNo, customerId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, pickupNo));
        if (!p.getStatus().canMoveTo(PickupStatus.CANCELLED)) {
            throw new BusinessRuleException("This parcel has already been collected, so the pickup time can no longer be changed.");
        }
        java.time.LocalDate before = p.getPreferredDate();
        String beforeSlot = p.getPreferredSlot();
        p.setPreferredDate(date);
        p.setPreferredSlot(slot == null || slot.isBlank() ? null : slot.trim());
        PickupRequest saved = pickups.save(p);
        auditService.record(AuditAction.PICKUP_RESCHEDULED, ENTITY, saved.getId(),
                Map.of("pickupNo", saved.getPickupNo(), "date", String.valueOf(date), "slot", String.valueOf(saved.getPreferredSlot()),
                        "previousDate", String.valueOf(before), "previousSlot", String.valueOf(beforeSlot)));
        log.info("Pickup {} rescheduled to {} {} (was {} {})", saved.getPickupNo(), date, saved.getPreferredSlot(), before, beforeSlot);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCancellableForCustomer(String pickupNo, UUID customerId) {
        return findByNumberForCustomer(pickupNo, customerId).map(p -> p.getStatus().canMoveTo(PickupStatus.CANCELLED)).orElse(false);
    }

    @Override
    @Transactional
    public PickupRequest cancelForCustomer(String pickupNo, UUID customerId, String reason) {
        PickupRequest p = findByNumberForCustomer(pickupNo, customerId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, pickupNo));
        if (!p.getStatus().canMoveTo(PickupStatus.CANCELLED)) {
            throw new BusinessRuleException("This parcel has already been collected, so the booking can no longer be cancelled.");
        }
        p.setCancelReason(requireReason(reason, "A reason is required to cancel a pickup."));
        p.moveTo(PickupStatus.CANCELLED);
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_CANCELLED, saved);
        return saved;
    }

    // ------------------------------------------------------------------ helpers

    private void apply(PickupRequest p, SaveCommand c) {
        p.setCustomerId(c.customerId());
        p.setContactName(trim(c.contactName()));
        p.setContactMobile(trim(c.contactMobile()));
        p.setAddressLine(trim(c.addressLine()));
        p.setCity(trim(c.city()));
        p.setDistrictId(c.districtId());
        p.setPincode(trim(c.pincode()));
        p.setExpectedParcels(c.expectedParcels() == null ? 1 : c.expectedParcels());
        p.setExpectedWeightKg(c.expectedWeightKg());
        p.setPreferredDate(c.preferredDate());
        p.setPreferredSlot(trim(c.preferredSlot()));
        p.setRemarks(trim(c.remarks()));
        p.applyInvariants();
    }

    private PickupRequest load(UUID id) {
        return pickups.findByIdWithinCompany(id, requireCompany())
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    /** Loads a request the caller may work as the assigned partner (or as an admin). */
    private PickupRequest loadForPartner(UUID id) {
        PickupRequest p = load(id);
        UUID own = ownPartnerScope();
        if (own != null && !own.equals(p.getPdpBranchId())) {
            throw new BusinessRuleException("This pickup is not assigned to your branch.");
        }
        return p;
    }

    private Branch requirePartner(UUID branchId) {
        if (branchId == null) {
            throw new BusinessRuleException("A Pickup-Delivery Partner is required.");
        }
        // Straight from the repository: BranchService hides other branches from a branch manager, who must still be able to
        // assign a pickup of theirs to a partner.
        Branch b = branches.findByIdWithinCompany(branchId, requireCompany())
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
        if (b.getBranchType() != BranchType.PICKUP_DELIVERY_PARTNER) {
            throw new BusinessRuleException("Branch %s is not a Pickup-Delivery Partner.".formatted(b.getBranchCode()));
        }
        if (!b.isActive()) {
            throw new BusinessRuleException("Partner %s is inactive.".formatted(b.getBranchCode()));
        }
        if (!b.isAllowPickup()) {
            throw new BusinessRuleException("Partner %s is not allowed to do pickups.".formatted(b.getBranchCode()));
        }
        return b;
    }

    /** The caller's own branch when they are branch-bound (not a company/platform admin), else null. */
    /** Which pickups the caller sees: all (admin / platform), the ones assigned to their partner branch, or the ones their own branch owns. */
    private record Scope(UUID pdp, UUID booking) {
    }

    private Scope scope() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return new Scope(null, null);
        }
        UUID branchId = userService.getById(caller.userId()).getBranchId();
        if (branchId == null) {
            return new Scope(new UUID(0L, 0L), null); // a branch-bound caller with no branch matches nothing
        }
        BranchType type = branchService.getById(branchId).getBranchType();
        return type == BranchType.PICKUP_DELIVERY_PARTNER ? new Scope(branchId, null) : new Scope(null, branchId);
    }

    @Override
    @Transactional
    @PreAuthorize(READ)
    public PickupRequest selfDrop(UUID id, Integer actualParcels, BigDecimal actualWeightKg, UUID branchId) {
        denyDeliveryPerson();
        PickupRequest p = load(id);
        UUID droppedAt = dropBranch(p, branchId);
        requireNotMoved(p);
        int parcels = actualParcels == null ? p.getExpectedParcels() : actualParcels;
        BigDecimal weight = actualWeightKg == null ? p.getExpectedWeightKg() : actualWeightKg;
        if (parcels < 1) {
            throw new BusinessRuleException("Received parcels must be at least 1.");
        }
        if (weight == null || weight.signum() <= 0) {
            throw new BusinessRuleException("Enter the weight received: it must be greater than zero.");
        }
        p.receiveAtBranch();
        p.setBookingBranchId(droppedAt); // the pickup is that branch's now
        p.setActualParcels(parcels);
        p.setActualWeightKg(weight);
        p.setPickedUpAt(Instant.now());
        PickupRequest saved = pickups.save(p);
        audit(AuditAction.PICKUP_SELF_DROPPED, saved);
        if (saved.getShipmentId() != null) {
            // The customer's portal booking already issued the shipment: receiving the parcel finishes the pickup (no partner earning).
            saved.moveTo(PickupStatus.BOOKED);
            saved = pickups.save(saved);
            audit(AuditAction.PICKUP_BOOKED, saved);
            shipmentService.receivedBySelfDrop(saved.getShipmentId(), saved.getBookingBranchId());
            eventPublisher.publishEvent(new com.courier.modules.shipment.application.event.ShipmentEvent.PickedUp(
                    saved.getShipmentId(), saved.getCompanyId(), Instant.now()));
        }
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public PickupRequest findForSelfDrop(String number) {
        denyDeliveryPerson();
        requireMayReceive();
        String n = number == null ? "" : number.trim();
        if (n.isEmpty()) {
            throw new BusinessRuleException("Enter the shipment number or pickup number.");
        }
        return pickups.findByNumber(requireCompany(), n, SELF_DROP_FROM).stream().findFirst().orElseThrow(() ->
                new ResourceNotFoundException("No open pickup has the number " + n + ". It may already be received, collected or cancelled."));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, ShipmentStatus> shipmentStatuses(java.util.Collection<UUID> shipmentIds) {
        Map<UUID, ShipmentStatus> out = new java.util.HashMap<>();
        if (!shipmentIds.isEmpty()) {
            pickups.shipmentStatuses(requireCompany(), shipmentIds).forEach(r -> out.put((UUID) r[0], (ShipmentStatus) r[1]));
        }
        return out;
    }

    /** A parcel that already left the branch can no longer be collected or dropped, e.g. from a page opened before the outscan. */
    private void requireNotMoved(PickupRequest p) {
        if (p.getShipmentId() == null) {
            return;
        }
        ShipmentStatus now = shipmentStatuses(java.util.List.of(p.getShipmentId())).get(p.getShipmentId());
        if (PickupStatus.hasMoved(now)) {
            throw new BusinessRuleException("Shipment %s is already %s, so there is nothing left to pick up.".formatted(p.getShipmentNo(),
                    now == ShipmentStatus.MANIFEST_CREATED ? "outscanned" : now.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')));
        }
    }

    private static final java.util.Set<PickupStatus> SELF_DROP_FROM =
            java.util.EnumSet.of(PickupStatus.REQUESTED, PickupStatus.ASSIGNED, PickupStatus.ACCEPTED);

    /** Any branch may receive a self drop (owner, 2026-12-22); a pickup partner's staff or a user without a branch may not.
     *  Returns the caller's branch, null for an admin. */
    private UUID requireMayReceive() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return null;
        }
        UUID own = scope().booking();
        if (own == null) {
            throw new com.courier.shared.exception.ForbiddenException(com.courier.shared.exception.ErrorCode.ACCESS_DENIED,
                    "Only a branch can receive a self drop.");
        }
        return own;
    }

    /** Where the parcel was dropped: the caller's own branch; for an admin the branch they name, else the pickup's own. */
    private UUID dropBranch(PickupRequest p, UUID named) {
        UUID own = requireMayReceive();
        if (own != null) {
            return own;
        }
        return named == null && p.getBookingBranchId() != null ? p.getBookingBranchId() : requireDropBranch(named);
    }

    /** The branch an admin says the parcel was dropped at: an active branch of the company, not a pickup partner. */
    private UUID requireDropBranch(UUID branchId) {
        if (branchId == null) {
            throw new BusinessRuleException("Choose the branch that received the parcel.");
        }
        Branch b = branches.findByIdWithinCompany(branchId, requireCompany())
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
        if (!b.isActive() || b.getBranchType() == BranchType.PICKUP_DELIVERY_PARTNER) {
            throw new BusinessRuleException("Branch %s cannot receive a self drop.".formatted(b.getBranchCode()));
        }
        return b.getId();
    }

    @Override
    @Transactional
    public void closeOutForDelivery(UUID shipmentId) {
        pickups.findByShipment(requireCompany(), shipmentId).filter(p -> p.getStatus() == PickupStatus.REQUESTED).ifPresent(p -> {
            p.collectedByOwnStaff();
            audit(AuditAction.PICKUP_BOOKED, pickups.save(p));
        });
    }

    /** The company admin, or the manager of the branch the pickup belongs to, may assign it to a pickup partner. */
    private void requireMayRoute(PickupRequest p) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return;
        }
        UUID own = scope().booking();
        if (own == null || !own.equals(p.getBookingBranchId())) {
            throw new com.courier.shared.exception.ForbiddenException(com.courier.shared.exception.ErrorCode.ACCESS_DENIED,
                    "Only the branch this pickup belongs to can assign it.");
        }
    }

    private UUID ownPartnerScope() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return null;
        }
        UUID branchId = userService.getById(caller.userId()).getBranchId();
        // A branch-bound caller with no branch matches nothing, never everything.
        return branchId != null ? branchId : new UUID(0L, 0L);
    }

    /** PU-yyyyMMdd-NNNN, numbered per company per day. The unique key backstops a race. */
    private String nextPickupNo(UUID companyId) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant from = today.atStartOfDay().toInstant(ZoneOffset.UTC);
        long n = pickups.countCreatedBetween(companyId, from, from.plusSeconds(86_400)) + 1;
        return "PU-%tY%<tm%<td-%04d".formatted(today, n);
    }

    private void audit(AuditAction action, PickupRequest p) {
        auditService.record(action, ENTITY, p.getId(), Map.of("pickupNo", p.getPickupNo(), "status", p.getStatus().name()));
        log.info("Pickup {} -> {} by {}", p.getPickupNo(), p.getStatus(),
                SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system"));
    }

    private static String requireReason(String reason, String message) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessRuleException(message);
        }
        return reason.trim();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Pickups belong to a company."));
    }
}
