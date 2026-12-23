package com.courier.modules.vendorbilling.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CostLineRepository extends JpaRepository<CostLine, UUID> {

    @Query("select l from CostLine l where l.companyId = :companyId and l.id = :id")
    Optional<CostLine> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select l from CostLine l where l.companyId = :companyId and l.sourceType = :type and l.sourceId = :sourceId")
    List<CostLine> findBySource(@Param("companyId") UUID companyId, @Param("type") CostSourceType type,
                                @Param("sourceId") UUID sourceId);

    @Query("select l from CostLine l where l.companyId = :companyId and l.leg = :leg and l.unitType = :type and l.unitId = :unitId "
            + "and l.segmentId = :segmentId and l.attempt = :attempt")
    Optional<CostLine> findUnit(@Param("companyId") UUID companyId, @Param("leg") Leg leg, @Param("type") CostUnitType type,
                                @Param("unitId") UUID unitId, @Param("segmentId") UUID segmentId, @Param("attempt") int attempt);

    /** Lines that cover one shipment directly (not through a manifest LR). */
    @Query("select l from CostLine l where l.companyId = :companyId and l.unitType = com.courier.modules.vendorbilling.domain.CostUnitType.SHIPMENT "
            + "and l.unitId = :shipmentId")
    List<CostLine> findForShipment(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId);

    @Query("select l from CostLine l where l.companyId = :companyId and l.status = com.courier.modules.vendorbilling.domain.CostLineStatus.UNPRICED "
            + "order by l.eventDate, l.createdAt")
    List<CostLine> findUnpriced(@Param("companyId") UUID companyId);

    @Query("select l from CostLine l where l.companyId = :companyId "
            + "and (:partnerId is null or l.partnerId = :partnerId) and (:leg is null or l.leg = :leg) "
            + "and (:status is null or l.status = :status) and l.eventDate between :from and :to "
            + "and (:q is null or lower(l.unitRef) like :q or exists (select d.id from DeliveryAssignment d "
            + "where d.companyId = l.companyId and d.shipmentId = l.unitId and lower(d.drsNumber) like :q)) order by l.eventDate desc, l.createdAt desc")
    Page<CostLine> search(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId, @Param("leg") Leg leg,
                          @Param("status") CostLineStatus status, @Param("from") LocalDate from, @Param("to") LocalDate to,
                          @Param("q") String q, Pageable page);

    /** Count and sums for the same filter: [status, count, taxable, gst]. */
    @Query("select l.status, count(l), coalesce(sum(l.taxable), 0), coalesce(sum(l.gstAmount), 0) from CostLine l "
            + "where l.companyId = :companyId and (:partnerId is null or l.partnerId = :partnerId) "
            + "and (:leg is null or l.leg = :leg) and l.eventDate between :from and :to "
            + "and (:q is null or lower(l.unitRef) like :q or exists (select d.id from DeliveryAssignment d "
            + "where d.companyId = l.companyId and d.shipmentId = l.unitId and lower(d.drsNumber) like :q)) group by l.status")
    List<Object[]> totals(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId, @Param("leg") Leg leg,
                          @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("q") String q);

    @Query("select l from CostLine l where l.companyId = :companyId and l.id in :ids")
    List<CostLine> findAllWithin(@Param("companyId") UUID companyId, @Param("ids") Collection<UUID> ids);

    // ---- statements (phase 4)

    /** Priced lines not yet billed, with an event date up to {@code upTo}, and not under an open dispute. */
    @Query("select l from CostLine l where l.companyId = :companyId and l.partnerId = :partnerId "
            + "and l.status = com.courier.modules.vendorbilling.domain.CostLineStatus.PRICED and l.statementId is null "
            + "and l.eventDate <= :upTo and not exists (select d.id from LineDispute d where d.companyId = :companyId "
            + "and d.openLineId = l.id) order by l.eventDate, l.unitRef")
    List<CostLine> findBillable(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                @Param("upTo") LocalDate upTo);

    @Query("select distinct l.partnerId from CostLine l where l.companyId = :companyId "
            + "and l.status = com.courier.modules.vendorbilling.domain.CostLineStatus.PRICED and l.statementId is null "
            + "and l.eventDate <= :upTo and l.partnerId is not null")
    List<UUID> partnersWithBillable(@Param("companyId") UUID companyId, @Param("upTo") LocalDate upTo);

    @Query("select l from CostLine l where l.companyId = :companyId and l.statementId = :statementId "
            + "order by l.leg, l.eventDate, l.unitRef")
    List<CostLine> findOnStatement(@Param("companyId") UUID companyId, @Param("statementId") UUID statementId);

    @Query("select count(l) from CostLine l where l.companyId = :companyId "
            + "and l.status = com.courier.modules.vendorbilling.domain.CostLineStatus.UNPRICED and l.eventDate <= :upTo")
    long countUnpricedUpTo(@Param("companyId") UUID companyId, @Param("upTo") LocalDate upTo);

    // ---- past work, for pricing from a chosen day (parallel run)

    @Query("select m.id from Manifest m where m.companyId = :companyId and m.coLoaderId is not null and m.dispatchedAt >= :from "
            + "order by m.dispatchedAt")
    List<UUID> findManifestsDispatchedSince(@Param("companyId") UUID companyId, @Param("from") java.time.Instant from);

    @Query("select d.shipmentId from DeliveryAssignment d where d.companyId = :companyId and d.deliveredAt >= :from "
            + "order by d.deliveredAt")
    List<UUID> findShipmentsDeliveredSince(@Param("companyId") UUID companyId, @Param("from") java.time.Instant from);

    @Query("select s.id from Shipment s where s.companyId = :companyId and s.rto = true and s.rtoStartedAt >= :from "
            + "order by s.rtoStartedAt")
    List<UUID> findRtoStartedSince(@Param("companyId") UUID companyId, @Param("from") java.time.Instant from);

    @Query("select d.shipmentId from DeliveryAssignment d where d.companyId = :companyId and d.deliveryUserId = :userId "
            + "and d.deliveredAt >= :from order by d.deliveredAt")
    List<UUID> findDeliveredByUserSince(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                        @Param("from") java.time.Instant from);

    @Query("select s.id from Shipment s, DeliveryAssignment d where s.companyId = :companyId and d.companyId = :companyId "
            + "and d.shipmentId = s.id and d.deliveryUserId = :userId and s.rto = true and s.rtoStartedAt >= :from "
            + "order by s.rtoStartedAt")
    List<UUID> findRtoStartedWithUserSince(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                           @Param("from") java.time.Instant from);

    @Query("select p.id from PickupRequest p where p.companyId = :companyId and p.pdpBranchId is not null and p.selfDrop = false "
            + "and p.shipmentId is not null and p.pickedUpAt >= :from order by p.pickedUpAt")
    List<UUID> findPickupsSince(@Param("companyId") UUID companyId, @Param("from") java.time.Instant from);

    /** Shipments of a business customer counted on a monthly fixed line (their 0 lines) between two days. */
    @Query("select count(distinct l.unitId) from CostLine l, com.courier.modules.shipment.domain.Shipment s "
            + "where l.companyId = :companyId and s.id = l.unitId and l.rateLineId = :lineId "
            + "and l.unitType = com.courier.modules.vendorbilling.domain.CostUnitType.SHIPMENT "
            + "and l.status <> com.courier.modules.vendorbilling.domain.CostLineStatus.REVERSED "
            + "and s.businessCustomerId = :customerId and l.eventDate between :from and :to")
    long countFixedLrs(@Param("companyId") UUID companyId, @Param("lineId") UUID lineId, @Param("customerId") UUID customerId,
                       @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Lines of a period to price again (refresh rates): every line but reversed ones and monthly fixed charges. */
    @Query("select l from CostLine l where l.companyId = :companyId and (:partnerId is null or l.partnerId = :partnerId) "
            + "and l.eventDate between :from and :to "
            + "and l.status <> com.courier.modules.vendorbilling.domain.CostLineStatus.REVERSED "
            + "and l.sourceType <> com.courier.modules.vendorbilling.domain.CostSourceType.MONTHLY_FIXED "
            + "order by l.eventDate, l.createdAt")
    List<CostLine> findToRefresh(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                 @Param("from") LocalDate from, @Param("to") LocalDate to);
}
