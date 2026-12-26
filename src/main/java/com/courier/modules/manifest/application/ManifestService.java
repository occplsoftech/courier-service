package com.courier.modules.manifest.application;

import com.courier.modules.manifest.application.command.CreateManifestCommand;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestCriteria;
import com.courier.modules.manifest.domain.ManifestSummaryStats;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The minimal Manifest module Shipment Movement needs underneath it — see
 * {@code Manifest}'s own class-level note and V19's migration comment for why this
 * exists at all. {@code COMPANY_ADMIN}/{@code BRANCH_MANAGER}/{@code OPERATOR} write,
 * any authenticated company user reads, matching Shipment Booking's own tiers exactly
 * (the same desks that book also manifest).
 */
public interface ManifestService {

    /**
     * Every id in {@code command.shipmentIds()} must exist, be {@code BOOKED}, and carry
     * exactly {@code command.bookingBranchId()}/{@code command.deliveryBranchId()} — a
     * manifest can never group shipments travelling different lanes. Transitions each to
     * {@code MANIFEST_CREATED} and stamps its {@code manifestId}.
     */
    Manifest create(CreateManifestCommand command);

    Manifest getById(UUID id);

    Page<Manifest> search(ManifestCriteria criteria, Pageable pageable);

    /** The {@code DISPATCHED} manifests whose driver is the signed-in caller (a delivery person's own THCs), newest first. */
    List<Manifest> findDispatchedForCurrentDriver();

    /**
     * Unpaged shipment-count/weight/package totals over every manifest matching
     * {@code criteria} — the THC Report summary row, same filters as {@link #search}
     * minus paging.
     */
    ManifestSummaryStats summaryStats(ManifestCriteria criteria);

    /**
     * Assigns the vehicle and driver and moves the manifest to {@code DISPATCHED}, after
     * checking (via {@code ShipmentService.findManifestCreatedShipments}) that it has at
     * least one shipment, then moves every one of them to {@code DISPATCHED} too (via
     * {@code ShipmentService.transitionToDispatched}) in the same transaction. Refuses a
     * manifest already dispatched, an inactive/foreign vehicle, or a driver id that is
     * not a real user of this company. {@code departureTime} is operator-entered and
     * optional — null falls back to the dispatch moment itself. {@code fuelCost}/
     * {@code driverAdvance}/{@code tollAmount}/{@code otherAmount} are all optional trip
     * expenses, stored as entered with no validation beyond non-negative.
     */
    Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, Instant departureTime,
            BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount, BigDecimal otherAmount);

    /** Dispatch with the outscan details: co-loader, forwarding number, bags. Vehicle and driver are optional then. */
    Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, Instant departureTime, BigDecimal fuelCost, BigDecimal driverAdvance,
                      BigDecimal tollAmount, BigDecimal otherAmount, UUID coLoaderId, String forwardingNumber, Integer bagsCount);

    /** As above, plus "With Forwarder No.": shipment id → the co-loader's own number for that AWB, saved on each shipment.
     *  Every key must be a shipment on this manifest. */
    Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, Instant departureTime, BigDecimal fuelCost, BigDecimal driverAdvance,
                      BigDecimal tollAmount, BigDecimal otherAmount, UUID coLoaderId, String forwardingNumber, Integer bagsCount,
                      java.util.Map<UUID, String> forwarderNumbers);

    /**
     * Handover details of a forwarding manifest (vendor billing phase 8): the seal and how it travels, and whether the
     * manifest's vendor collects it from our office (then the OTP sent to the vendor must have been verified).
     */
    record Handover(String sealNumber, com.courier.modules.manifest.domain.TransportMode transportMode, boolean vendorPickup) {
        public static final Handover NONE = new Handover(null, null, false);
    }

    /**
     * As above, with the handover details. Closing is part of leaving: every parcel must be payable to the billing
     * partners it is handed to (the co-loader's linehaul and the vendor's last mile), else nothing leaves and the parcels
     * are named.
     */
    Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, Instant departureTime, BigDecimal fuelCost, BigDecimal driverAdvance,
                      BigDecimal tollAmount, BigDecimal otherAmount, UUID coLoaderId, String forwardingNumber, Integer bagsCount,
                      java.util.Map<UUID, String> forwarderNumbers, Handover handover);

    /** A vendor-pickup OTP went to the vendor's user: who (so the operator can verify for them), masked mobile, minutes. */
    record VendorPickupOtpIssued(UUID vendorUserId, String vendorName, String maskedMobile, int expiresInMinutes) {
    }

    /**
     * The manifest's vendor collects it from our office: sends an OTP to the vendor branch's manager (else its oldest
     * active user with a mobile). The vendor reads it out; the operator verifies it with {@link #verifyDispatchOtp} for
     * {@code vendorUserId}, then dispatches with {@link Handover#vendorPickup()}.
     */
    VendorPickupOtpIssued requestVendorPickupOtp(UUID manifestId);

    /** The vendor hub checked the boxes in (vendor billing phase 8); called by the vendor billing module. */
    Manifest markHubReceived(UUID manifestId, UUID by);

    /**
     * Removes one shipment from a still-{@code CREATED} manifest, reverting it to
     * {@code BOOKED} (via {@code ShipmentService.detachFromManifest}) so it can be picked
     * up by a future manifest. Refuses a manifest already dispatched, or a shipment that
     * isn't actually on this manifest.
     */
    void removeShipment(UUID manifestId, UUID shipmentId);

    /** Draft (CREATED) only: scans more shipments onto it — same checks as {@link #create}. */
    Manifest addShipments(UUID manifestId, java.util.List<UUID> shipmentIds);

    /** Draft only: co-loader, own vehicle and driver, bags — what ASSIGN entered, changed before dispatch. */
    Manifest updateDraft(UUID manifestId, UUID coLoaderId, UUID vehicleId, UUID driverUserId, Integer bagsCount);

    /** As above, with the vendor (a Pickup-Delivery Partner branch; null for none). */
    Manifest updateDraft(UUID manifestId, UUID coLoaderId, UUID vendorBranchId, UUID vehicleId, UUID driverUserId, Integer bagsCount);

    /** As above, with the CD number (the co-loader's docket for the whole manifest): null keeps the saved one, blank clears it. */
    Manifest updateDraft(UUID manifestId, UUID coLoaderId, UUID vendorBranchId, UUID vehicleId, UUID driverUserId, Integer bagsCount,
                         String forwardingNumber);

    /** Draft only: the co-loader's number for each AWB on it (blank clears it). */
    void setForwarderNumbers(UUID manifestId, java.util.Map<UUID, String> forwarderNumbers);

    /** Draft only: every shipment goes back to Pending Outscan (BOOKED) and the manifest is deleted. */
    void deleteDraft(UUID manifestId);

    /** Result of a successful OTP request — never the raw code itself, only enough for the
     *  UI to tell the operator where it went and how long it lasts. */
    record DispatchOtpIssued(String maskedMobile, int expiresInMinutes) {
    }

    /**
     * Generates a 4-digit OTP, stores its hash against the manifest for {@code
     * driverUserId}, and sends it to that driver's mobile over the company's configured
     * SMS channel (Communication Center) — falling back to the same log-only sender every
     * other unwired notification in this project uses when no real gateway is configured.
     * Refuses a manifest already dispatched, an unknown driver, or a driver with no mobile
     * number on file.
     */
    DispatchOtpIssued requestDispatchOtp(UUID manifestId, UUID driverUserId);

    /**
     * Verifies {@code otp} against the manifest's currently-issued code for {@code
     * driverUserId} — a wrong code counts against a small attempt limit before the code is
     * invalidated outright and a fresh one must be requested. Verification is currently
     * optional: {@link #dispatch} does not require it to have succeeded first.
     */
    void verifyDispatchOtp(UUID manifestId, UUID driverUserId, String otp);

    /** Closes a dispatched manifest (COMPLETED) once none of its shipments is still DISPATCHED. Returns whether it closed it now. */
    boolean completeIfAllReceived(UUID manifestId);
}
