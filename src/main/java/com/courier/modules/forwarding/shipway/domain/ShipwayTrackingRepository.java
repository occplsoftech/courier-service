package com.courier.modules.forwarding.shipway.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShipwayTrackingRepository extends JpaRepository<ShipwayTracking, UUID> {

    @Query("select t from ShipwayTracking t where t.shipmentId = :shipmentId and t.companyId = :companyId")
    Optional<ShipwayTracking> findByShipmentIdWithinCompany(@Param("shipmentId") UUID shipmentId, @Param("companyId") UUID companyId);

    @Query("select t from ShipwayTracking t where t.companyId = :companyId and t.shipmentId in :shipmentIds")
    List<ShipwayTracking> findByShipmentIds(@Param("companyId") UUID companyId, @Param("shipmentIds") Collection<UUID> shipmentIds);

    /** Still tracked rows of a company, registered with Shipway, whose next check is due; oldest due first. */
    @Query("select t from ShipwayTracking t where t.companyId = :companyId and t.stoppedReason is null"
            + " and t.registeredAt is not null and t.nextCheckAt <= :now order by t.nextCheckAt")
    List<ShipwayTracking> findDue(@Param("companyId") UUID companyId, @Param("now") Instant now, Pageable page);

    /** Still tracked rows of a company (to stop the ones whose DRS row went away). */
    @Query("select t from ShipwayTracking t where t.companyId = :companyId and t.stoppedReason is null")
    List<ShipwayTracking> findOpen(@Param("companyId") UUID companyId);

    /** Report rows: tracked shipments of a company first handed to Shipway in [from, to), newest first, with optional filters. */
    @Query(value = "select t from ShipwayTracking t"
            + " where t.companyId = :companyId and t.createdAt >= :from and t.createdAt < :to"
            + " and (:q is null or t.orderId like concat(:q, '%') or t.awb like concat(:q, '%') or t.drsNumber = :q)"
            + " and (:outcome is null or t.outcome = :outcome)"
            + " and (:state is null"
            + "   or (:state = 'ERROR' and t.pushError is not null and t.stoppedReason is null)"
            + "   or (:state = 'WAITING' and t.pushError is null and t.registeredAt is null and t.stoppedReason is null)"
            + "   or (:state = 'TRACKING' and t.pushError is null and t.registeredAt is not null and t.stoppedReason is null)"
            + "   or (:state = 'STOPPED' and t.stoppedReason is not null))"
            + " order by t.createdAt desc",
            countQuery = "select count(t) from ShipwayTracking t"
            + " where t.companyId = :companyId and t.createdAt >= :from and t.createdAt < :to"
            + " and (:q is null or t.orderId like concat(:q, '%') or t.awb like concat(:q, '%') or t.drsNumber = :q)"
            + " and (:outcome is null or t.outcome = :outcome)"
            + " and (:state is null"
            + "   or (:state = 'ERROR' and t.pushError is not null and t.stoppedReason is null)"
            + "   or (:state = 'WAITING' and t.pushError is null and t.registeredAt is null and t.stoppedReason is null)"
            + "   or (:state = 'TRACKING' and t.pushError is null and t.registeredAt is not null and t.stoppedReason is null)"
            + "   or (:state = 'STOPPED' and t.stoppedReason is not null))")
    Page<ShipwayTracking> report(@Param("companyId") UUID companyId, @Param("from") Instant from, @Param("to") Instant to,
                                 @Param("q") String q, @Param("outcome") ShipwayOutcome outcome, @Param("state") String state,
                                 Pageable page);

    /** Totals for the report header over the same window and search, ignoring the state and outcome filters. */
    @Query("select new com.courier.modules.forwarding.shipway.domain.ShipwayReportTotals(count(t),"
            + " coalesce(sum(case when t.registeredAt is not null then 1 else 0 end), 0),"
            + " coalesce(sum(case when t.pushError is not null and t.stoppedReason is null then 1 else 0 end), 0),"
            + " coalesce(sum(case when t.outcome = com.courier.modules.forwarding.shipway.domain.ShipwayOutcome.DELIVERED then 1 else 0 end), 0),"
            + " coalesce(sum(case when t.outcome = com.courier.modules.forwarding.shipway.domain.ShipwayOutcome.RTO then 1 else 0 end), 0),"
            + " coalesce(sum(case when t.outcome = com.courier.modules.forwarding.shipway.domain.ShipwayOutcome.FLAGGED then 1 else 0 end), 0))"
            + " from ShipwayTracking t"
            + " where t.companyId = :companyId and t.createdAt >= :from and t.createdAt < :to"
            + " and (:q is null or t.orderId like concat(:q, '%') or t.awb like concat(:q, '%') or t.drsNumber = :q)")
    ShipwayReportTotals reportTotals(@Param("companyId") UUID companyId, @Param("from") Instant from, @Param("to") Instant to,
                                     @Param("q") String q);
}
