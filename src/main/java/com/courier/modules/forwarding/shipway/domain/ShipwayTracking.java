package com.courier.modules.forwarding.shipway.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One shipment handed to a co-loader and tracked through the company's Shipway account by its forwarding number (V263).
 * {@code registeredAt} is null until Shipway has accepted the forwarding number; {@code stoppedReason} non-null means it is
 * no longer asked about.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "shipway_tracking")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipwayTracking extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    /** The forwarding number registered with Shipway. */
    @Column(name = "awb", length = 80, nullable = false)
    private String awb;

    @Column(name = "carrier_id", nullable = false)
    private Integer carrierId;

    /** Shipway's order id: our shipment number. */
    @Column(name = "order_id", length = 40, nullable = false)
    private String orderId;

    /** The courier's name as the co-loader's Shipway courier (Bluedart...), for display. */
    @Column(name = "courier", length = 80)
    private String courier;

    /** Who the shipment was registered for: the co-loader, or the delivery user standing for the courier (V266). */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "assignee_id", columnDefinition = "BINARY(16)")
    private UUID assigneeId;

    /** The DRS the shipment was on when tracking started; a new DRS restarts a stopped row. */
    @Column(name = "drs_number", length = 60)
    private String drsNumber;

    @Column(name = "registered_at")
    private Instant registeredAt;

    /** Why Shipway refused the forwarding number, or why our update could not be made; null when fine. */
    @Column(name = "push_error", length = 255)
    private String pushError;

    @Column(name = "status_code", length = 10)
    private String statusCode;

    @Column(name = "status_text", length = 255)
    private String statusText;

    /** The partner's own time of that status, as Shipway sent it. */
    @Column(name = "status_at", length = 40)
    private String statusAt;

    /** Where the courier last scanned it. */
    @Column(name = "location", length = 160)
    private String location;

    /** The delivery date the courier expects, as Shipway sent it. */
    @Column(name = "expected_on", length = 40)
    private String expectedOn;

    /** The courier's own tracking page for it. */
    @Column(name = "tracking_url", length = 500)
    private String trackingUrl;

    /** The courier's scans, newest first: a JSON list of {@code ShipwayClient.Scan}. */
    @Column(name = "scans", columnDefinition = "MEDIUMTEXT")
    private String scans;

    @Column(name = "checked_at")
    private Instant checkedAt;

    @Column(name = "next_check_at")
    private Instant nextCheckAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 12, nullable = false)
    private ShipwayOutcome outcome = ShipwayOutcome.NONE;

    /** DELIVERED, RTO, FLAGGED, STAFF_UPDATED, NO_COURIER or EXPIRED; null while it is still tracked. */
    @Column(name = "stopped_reason", length = 40)
    private String stoppedReason;
}
