package com.courier.modules.pickup.application;

import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Pickup requests worked by Pickup-Delivery Partners. The company admin
 * create, edit, assign and cancel; the assigned partner (or an admin) accepts, rejects,
 * starts, completes or fails; a booked shipment is linked back with {@link #linkShipment}.
 * A partner-bound caller only ever sees requests assigned to their own branch.
 */
public interface PickupService {

    PickupRequest create(SaveCommand command);

    /** Only while REQUESTED or ASSIGNED. */
    PickupRequest update(UUID id, SaveCommand command);

    PickupRequest get(UUID id);

    Page<PickupRequest> search(PickupStatus status, UUID pdpBranchId, UUID bookingBranchId, String search, Pageable pageable);

    /** Count per status for the caller's scope (all of the company's, or their own partner's). */
    default Map<PickupStatus, Long> stats() {
        return stats(null);
    }

    /** Counts per status; {@code bookingBranchId} narrows an admin's counts to one branch (a branch user always sees their own). */
    Map<PickupStatus, Long> stats(UUID bookingBranchId);

    /** Assigns (or reassigns) to a Pickup-Delivery Partner. */
    PickupRequest assign(UUID id, UUID pdpBranchId);

    /** The active Pickup-Delivery Partner mapped to this pickup's pincode (Pincode Branch Mapping), if any. */
    java.util.Optional<UUID> suggestPartner(UUID id);

    /** An active pickup partner a pickup can be assigned to. */
    record PartnerOption(UUID id, String code, String name) {
    }

    /**
     * The active Pickup-Delivery Partners (allowed to do pickups) a pickup can be assigned to: for the company admin and for the
     * manager of a branch, who may not otherwise "see" other branches. A partner's own staff get an empty list.
     */
    java.util.List<PartnerOption> assignablePartners();

    PickupRequest accept(UUID id);

    /** Back to the pool (REQUESTED); the reason is kept for staff. */
    PickupRequest reject(UUID id, String reason);

    PickupRequest start(UUID id);

    /**
     * Self drop: the customer brought the parcel to the branch, so no pickup partner is needed. Staff of any branch
     * (it becomes that branch's pickup) or the company admin. Parcels and weight default to what
     * was expected. A pickup whose shipment the portal already issued is then Booked, and that shipment's history shows the branch
     * that received it. {@code branchId}: where an admin says it was dropped; without it the pickup's own branch.
     */
    PickupRequest selfDrop(UUID id, Integer actualParcels, BigDecimal actualWeightKg, UUID branchId);

    /** The open pickup with exactly this shipment or pickup number, in any branch, for a branch about to receive it as a self drop. */
    PickupRequest findForSelfDrop(String number);

    /**
     * The shipment went out for delivery: its pickup request, if still waiting for someone to be assigned, is finished, so
     * nobody is sent to collect it and the customer can no longer cancel it. One given to a partner stays theirs to complete.
     */
    void closeOutForDelivery(UUID shipmentId);

    /** Current status of these shipments, by shipment id. */
    Map<UUID, com.courier.modules.shipment.domain.ShipmentStatus> shipmentStatuses(java.util.Collection<UUID> shipmentIds);

    /** Goods collected: records what was actually picked up. */
    PickupRequest complete(UUID id, int actualParcels, BigDecimal actualWeightKg);

    /** The visit failed (customer unavailable, wrong address...). Terminal. */
    PickupRequest fail(UUID id, String reason);

    /** Links the shipment booked from a PICKED_UP request; the request becomes BOOKED. */
    PickupRequest linkShipment(UUID id, UUID shipmentId, String shipmentNo);

    PickupRequest cancel(UUID id, String reason);

    /** Whether the customer's own pickup can still be cancelled (it has not been collected). False for anyone else's or an unknown number. */
    boolean isCancellableForCustomer(String pickupNo, UUID customerId);

    /**
     * Changes the preferred date and slot of the customer's own pickup while it is not yet collected. No {@code @PreAuthorize}: the portal
     * has resolved the customer. A partner already assigned stays assigned and sees the new time.
     */
    PickupRequest rescheduleForCustomer(String pickupNo, UUID customerId, java.time.LocalDate date, String slot);

    /**
     * Cancels the customer's own pickup before it is collected. No {@code @PreAuthorize}: the portal has resolved the customer. Refused
     * with a plain message once the parcel was collected.
     */
    PickupRequest cancelForCustomer(String pickupNo, UUID customerId, String reason);

    /**
     * Ties the shipment issued when a customer booked in the portal to its pickup request, without moving the request: it
     * is collected as usual and becomes BOOKED by itself when the parcel is picked up. No {@code @PreAuthorize}: the portal
     * is the only caller.
     */
    PickupRequest attachPortalShipment(UUID id, UUID shipmentId, String shipmentNo, UUID bookingBranchId);

    /**
     * Keeps the shipment number a portal booking was given (the customer's series or the sheet's) on its pickup, before the
     * shipment exists, so the branch sees it and books the parcel with it.
     */
    PickupRequest reserveShipmentNo(UUID id, String shipmentNo);

    /**
     * A pickup booked by a business customer in the customer portal (OCCPL network service). No
     * {@code @PreAuthorize}: the portal has resolved the customer from the signed-in account and is the only
     * caller. Created REQUESTED like a staff-entered one; operations assign and book it as usual.
     */
    PickupRequest createFromCustomerPortal(SaveCommand command);

    /** A pickup by its number, for its own customer only (empty for anyone else's). Portal tracking. */
    java.util.Optional<PickupRequest> findByNumberForCustomer(String pickupNo, UUID customerId);

    record SaveCommand(UUID customerId, String contactName, String contactMobile, String addressLine,
                       String city, UUID districtId, String pincode, Integer expectedParcels,
                       BigDecimal expectedWeightKg, LocalDate preferredDate, String preferredSlot,
                       String remarks, UUID pdpBranchId, Long expectedVersion) {
    }
}
