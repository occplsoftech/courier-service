package com.courier.modules.shipment.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The delivery desk's current assignment for one shipment, and — once closed — its proof
 * of delivery. One row per shipment (re-assigning before delivery updates it in place);
 * the append-only record of what happened is {@code shipment_status_history}, the same
 * "current state vs. ledger" split {@code finance.domain.Wallet}/{@code WalletTransaction}
 * already draws.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "delivery_assignment",
        uniqueConstraints = @UniqueConstraint(name = "uk_delivery_assignment_company_shipment",
                columnNames = {"company_id", "shipment_id"}),
        indexes = {
                @Index(name = "idx_delivery_assignment_branch",
                        columnList = "company_id, delivery_branch_id, status"),
                @Index(name = "idx_delivery_assignment_user",
                        columnList = "company_id, delivery_user_id, status")
        })
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class DeliveryAssignment extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "delivery_branch_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID deliveryBranchId;

    @JdbcTypeCode(SqlTypes.BINARY)
    /** The staff delivery boy, or null when a co-loader ({@link #coLoaderId}) or a vendor
     *  ({@link #vendorBranchId}) delivers it; exactly one of the three is set. */
    @Column(name = "delivery_user_id", columnDefinition = "BINARY(16)")
    private UUID deliveryUserId;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.BINARY)
    @Column(name = "co_loader_id", columnDefinition = "BINARY(16)")
    private UUID coLoaderId;

    /** The vendor (a Pickup-Delivery Partner branch) who takes the run out. A name on the DRS only: the parcel stays with
     *  {@link #deliveryBranchId}, which closes the delivery and keeps its commission. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "vendor_branch_id", columnDefinition = "BINARY(16)")
    private UUID vendorBranchId;

    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;

    /** {@code "DRS" + 6-digit serial}, e.g. {@code DRS000001} — one number per bulk
     *  {@code assignOutForDelivery} call, stamped on every row it touches. Null on rows
     *  created before this column existed. */
    @Column(name = "drs_number", length = 20)
    private String drsNumber;

    /** True when the delivery boy made this DRS himself in the app (Make my DRS); false for an office DRS (V250). */
    @Builder.Default
    @Column(name = "self_made", nullable = false)
    private boolean selfMade = false;

    /** Self DRS "Verify & Print" (V262): the staff user who checked and printed this run, and when. Null until then. */
    @Column(name = "verified_by", columnDefinition = "BINARY(16)")
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    /** Optional — the delivery boy's own vehicle for this run, not validated against
     *  {@code manifest.domain.Vehicle} here (the manifest module is the only one allowed
     *  to depend the other way; see {@code ManifestServiceImpl}'s class doc). The
     *  controller validates it active before this is ever set. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "vehicle_id", columnDefinition = "BINARY(16)")
    private UUID vehicleId;

    /** Optional trip expenses, stamped on every row one bulk {@code assignOutForDelivery}
     *  ("Generate DRS") call touches — same convention {@link #drsNumber} already uses. */
    @Column(name = "fuel_cost", precision = 12, scale = 2)
    private BigDecimal fuelCost;

    @Column(name = "delivery_charge", precision = 12, scale = 2)
    private BigDecimal deliveryCharge;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private DeliveryAssignmentStatus status = DeliveryAssignmentStatus.ASSIGNED;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "receiver_name", length = 150)
    private String receiverName;

    @Column(name = "delivery_remarks", length = 500)
    private String deliveryRemarks;

    /** The receiver's relation to the consignee (V178), e.g. Self, Security, Neighbour. */
    @Column(name = "receiver_relation", length = 50)
    private String receiverRelation;

    /** How the delivery was proved (V178). */
    @Enumerated(EnumType.STRING)
    @Column(name = "proof_type", length = 30)
    private DeliveryProof proofType;

    @Column(name = "otp", length = 10)
    private String otp;

    /** Set only when office staff closed a delivery person's shipment without an app POD (V209). */
    @Enumerated(EnumType.STRING)
    @Column(name = "pod_override_reason", length = 20)
    private PodOverrideReason podOverrideReason;

    @Column(name = "pod_override_note", length = 255)
    private String podOverrideNote;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "pod_override_by", columnDefinition = "BINARY(16)")
    private UUID podOverrideBy;

    @Column(name = "pod_override_at")
    private Instant podOverrideAt;

    public void reassign(UUID deliveryUserId, UUID deliveryBranchId) {
        if (status == DeliveryAssignmentStatus.DELIVERED) {
            throw new BusinessRuleException("This shipment has already been delivered.");
        }
        this.deliveryUserId = deliveryUserId;
        this.deliveryBranchId = deliveryBranchId;
        this.assignedAt = Instant.now();
    }

    /** Re-assigned to a co-loader (or back to a staff user, with {@code coLoaderId} null). */
    public void reassign(UUID deliveryUserId, UUID coLoaderId, UUID deliveryBranchId) {
        reassign(deliveryUserId, coLoaderId, null, deliveryBranchId);
    }

    /** Re-assigned to whichever one of the three is given; the other two are cleared. */
    public void reassign(UUID deliveryUserId, UUID coLoaderId, UUID vendorBranchId, UUID deliveryBranchId) {
        reassign(deliveryUserId, deliveryBranchId);
        this.coLoaderId = coLoaderId;
        this.vendorBranchId = vendorBranchId;
    }

    /**
     * Records that office staff closed this delivery without POD: why, who and when. {@link PodOverrideReason#OTHER}
     * needs a note; a blank note is stored as null and a longer one is cut to 255.
     */
    public void recordPodOverride(PodOverrideReason reason, String note, UUID userId, Instant at) {
        if (reason == null) {
            throw new BusinessRuleException("Choose an overrideReason to deliver without POD.");
        }
        String clean = note == null || note.isBlank() ? null : note.trim();
        if (reason == PodOverrideReason.OTHER && clean == null) {
            throw new BusinessRuleException("Add an overrideNote saying why it is delivered without POD.");
        }
        if (clean != null && clean.length() > 255) {
            clean = clean.substring(0, 255);
        }
        this.podOverrideReason = reason;
        this.podOverrideNote = clean;
        this.podOverrideBy = userId;
        this.podOverrideAt = at == null ? Instant.now() : at;
    }

    /** A delivery recorded by mistake is taken back: the run is open again, so a new DRS can take the shipment. */
    public void undoDelivered() {
        if (status != DeliveryAssignmentStatus.DELIVERED) {
            throw new BusinessRuleException("This delivery is not recorded as delivered.");
        }
        this.status = DeliveryAssignmentStatus.ASSIGNED;
        this.deliveredAt = null;
        this.receiverName = null;
        this.receiverRelation = null;
        this.proofType = null;
        this.deliveryRemarks = null;
        this.otp = null;
        this.podOverrideReason = null;
        this.podOverrideNote = null;
        this.podOverrideBy = null;
        this.podOverrideAt = null;
    }

    /** Signature/photo capture urls are no longer stored here — see {@code ShipmentAsset}
     *  (V33); {@code ShipmentServiceImpl.deliver} records them as {@code POD} assets in the
     *  same transaction as this call. */
    public void markDelivered(String receiverName, String remarks, String otp) {
        markDelivered(receiverName, remarks, otp, null, null, null);
    }

    /**
     * As {@link #markDelivered(String, String, String)}, with the receiver's relation, the proof and the moment of
     * delivery ({@code null} = now). The moment cannot be in the future or before the shipment went out.
     */
    public void markDelivered(String receiverName, String remarks, String otp, String relation, DeliveryProof proof,
                              Instant at) {
        Instant when = at == null ? Instant.now() : at;
        if (when.isAfter(Instant.now().plusSeconds(60))) {
            throw new BusinessRuleException("The delivered date cannot be in the future.");
        }
        if (assignedAt != null && when.isBefore(assignedAt.truncatedTo(java.time.temporal.ChronoUnit.DAYS))) {
            throw new BusinessRuleException("The delivered date cannot be before the shipment went out for delivery.");
        }
        if (status == DeliveryAssignmentStatus.DELIVERED) {
            throw new BusinessRuleException("This shipment has already been delivered.");
        }
        if (receiverName == null || receiverName.isBlank()) {
            throw new BusinessRuleException("A receiver name is required to close a delivery.");
        }
        this.status = DeliveryAssignmentStatus.DELIVERED;
        this.deliveredAt = when;
        this.receiverRelation = relation == null || relation.isBlank() ? null : relation.trim();
        this.proofType = proof;
        this.receiverName = receiverName.trim();
        this.deliveryRemarks = remarks == null || remarks.isBlank() ? null : remarks.trim();
        this.otp = otp == null || otp.isBlank() ? null : otp.trim();
    }
}
