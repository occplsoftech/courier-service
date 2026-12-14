package com.courier.modules.forwarding.shipway.domain;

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
}
