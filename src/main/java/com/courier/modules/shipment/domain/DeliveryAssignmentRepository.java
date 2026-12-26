package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryAssignmentRepository extends JpaRepository<DeliveryAssignment, UUID> {

    /** Every row of one DRS (Scan → DRS → Edit). */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.drsNumber = :drsNumber order by d.assignedAt")
    List<DeliveryAssignment> findByDrsNumberWithinCompany(@Param("companyId") UUID companyId, @Param("drsNumber") String drsNumber);

    /** A parcel taken off a DRS keeps its (soft-deleted) row, and there is one row per shipment: un-delete it before the
     *  shipment goes out on a run again. Native, as the entity's own queries never see deleted rows. */
    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "UPDATE delivery_assignment SET deleted = FALSE, deleted_at = NULL, deleted_by = NULL "
            + "WHERE company_id = :companyId AND shipment_id = :shipmentId AND deleted = TRUE", nativeQuery = true)
    int restoreRemoved(@Param("companyId") byte[] companyId, @Param("shipmentId") byte[] shipmentId);

    /** {@link #restoreRemoved} for many shipments at once. */
    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "UPDATE delivery_assignment SET deleted = FALSE, deleted_at = NULL, deleted_by = NULL "
            + "WHERE company_id = :companyId AND shipment_id IN (:shipmentIds) AND deleted = TRUE", nativeQuery = true)
    int restoreAllRemoved(@Param("companyId") byte[] companyId, @Param("shipmentIds") Collection<byte[]> shipmentIds);


    @Query("select d from DeliveryAssignment d where d.shipmentId = :shipmentId and d.companyId = :companyId")
    Optional<DeliveryAssignment> findByShipmentIdWithinCompany(@Param("shipmentId") UUID shipmentId,
                                                                @Param("companyId") UUID companyId);

    /** Batch load for a page of shipment rows — the Delivery Report's "delivered at" column. */
    List<DeliveryAssignment> findByShipmentIdIn(Collection<UUID> shipmentIds);

    /** Delivery Report's date-range filter — resolved to a shipment id set up front since
     *  {@code deliveredAt} lives on this entity, not on {@code Shipment}. */
    @Query("select d.shipmentId from DeliveryAssignment d where d.deliveredAt >= :from and d.deliveredAt < :to")
    List<UUID> findShipmentIdsDeliveredBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** DRS Report's own grouping source — see {@code ShipmentService.listDrs}/{@code getDrsDetail}.
     *  Grouped by (deliveryUserId, deliveryBranchId, day) in the service layer rather than SQL,
     *  since there is no DRS batch id to group on and this keeps the query trivial. */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId "
            + "and d.assignedAt >= :from and d.assignedAt < :to order by d.assignedAt desc")
    List<DeliveryAssignment> findByCompanyAndAssignedAtBetween(@Param("companyId") UUID companyId,
                                                                @Param("from") Instant from,
                                                                @Param("to") Instant to);

    /** {@link #findByCompanyAndAssignedAtBetween} for one delivery person: what their own phone asks for (V237 index). */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.deliveryUserId = :userId "
            + "and d.assignedAt >= :from and d.assignedAt < :to order by d.assignedAt desc")
    List<DeliveryAssignment> findByDeliveryUserAndAssignedAtBetween(@Param("companyId") UUID companyId,
                                                                     @Param("userId") UUID userId,
                                                                     @Param("from") Instant from,
                                                                     @Param("to") Instant to);

    /** {@link #findByCompanyAndAssignedAtBetween} for one delivery branch (V237 index). */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.deliveryBranchId = :branchId "
            + "and d.assignedAt >= :from and d.assignedAt < :to order by d.assignedAt desc")
    List<DeliveryAssignment> findByBranchAndAssignedAtBetween(@Param("companyId") UUID companyId,
                                                               @Param("branchId") UUID branchId,
                                                               @Param("from") Instant from,
                                                               @Param("to") Instant to);

    /**
     * Delivery Updation lists (V178): assignments in one status, optionally one delivery branch and one shipment status,
     * searched by AWB, shipment number, consignee or DRS number ({@code q} lower-case, wrapped in %). Sort comes with
     * {@code pageable}.
     */
    @Query(value = "select a from DeliveryAssignment a, com.courier.modules.shipment.domain.Shipment s"
            + " where s.id = a.shipmentId and a.companyId = :companyId and s.companyId = :companyId and a.status = :status"
            + " and (:branchId is null or a.deliveryBranchId = :branchId)"
            + " and (:shipmentStatus is null or s.status = :shipmentStatus)"
            + " and (:q is null or lower(s.trackingNumber) like :q or lower(s.shipmentNumber) like :q"
            + " or lower(s.receiverName) like :q or lower(a.drsNumber) like :q)",
            countQuery = "select count(a) from DeliveryAssignment a, com.courier.modules.shipment.domain.Shipment s"
                    + " where s.id = a.shipmentId and a.companyId = :companyId and s.companyId = :companyId and a.status = :status"
                    + " and (:branchId is null or a.deliveryBranchId = :branchId)"
                    + " and (:shipmentStatus is null or s.status = :shipmentStatus)"
                    + " and (:q is null or lower(s.trackingNumber) like :q or lower(s.shipmentNumber) like :q"
                    + " or lower(s.receiverName) like :q or lower(a.drsNumber) like :q)")
    org.springframework.data.domain.Page<DeliveryAssignment> searchForUpdation(
            @Param("companyId") UUID companyId, @Param("status") DeliveryAssignmentStatus status,
            @Param("branchId") UUID branchId, @Param("shipmentStatus") ShipmentStatus shipmentStatus,
            @Param("q") String q, org.springframework.data.domain.Pageable pageable);

    /**
     * What was to be collected on a branch's runs delivered in {@code [from, to)}, without those paid online. Rows
     * {@code [deliveryUserId, paymentModeId, sum if To-Pay, sum if COD, sum if credit]}: the caller picks the sum by the
     * mode's kind, as in {@code DeliveryCollectionService.amountToCollect} (To-Pay: the freight; COD: the COD amount, else
     * the freight; credit: only a collection amount, its freight is billed).
     */
    @Query("select d.deliveryUserId, s.paymentModeId, "
            + "sum(case when c.netAmount > 0 then c.netAmount else 0 end), "
            + "sum(case when s.codAmount > 0 then s.codAmount when c.netAmount > 0 then c.netAmount else 0 end), "
            + "sum(case when s.codAmount > 0 then s.codAmount else 0 end) "
            + "from DeliveryAssignment d join Shipment s on s.id = d.shipmentId and s.companyId = d.companyId "
            + "left join ShipmentCharge c on c.shipmentId = d.shipmentId "
            + "where d.companyId = :companyId and d.deliveryBranchId = :branchId and d.status = :delivered "
            + "and d.deliveredAt >= :from and d.deliveredAt < :to and d.deliveryUserId is not null "
            + "and not exists (select 1 from DeliveryCollection o where o.shipmentId = d.shipmentId "
            + "and o.method = :online and o.status = :paid) "
            + "group by d.deliveryUserId, s.paymentModeId")
    List<Object[]> sumDeliveryCash(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId,
                                   @Param("from") Instant from, @Param("to") Instant to,
                                   @Param("delivered") DeliveryAssignmentStatus delivered,
                                   @Param("online") DeliveryCollection.Method online,
                                   @Param("paid") DeliveryCollection.Status paid);

    /** User Performance Report: a branch's DRS rows assigned or delivered in {@code [from, to)}. */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.deliveryBranchId = :branchId "
            + "and ((d.assignedAt >= :from and d.assignedAt < :to) or (d.deliveredAt >= :from and d.deliveredAt < :to))")
    List<DeliveryAssignment> findForBranchAssignedOrDeliveredBetween(@Param("companyId") UUID companyId,
                                                                    @Param("branchId") UUID branchId,
                                                                    @Param("from") Instant from, @Param("to") Instant to);

    /** A delivery person's runs assigned in {@code [from, to)} — the live map's per-day counts. */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.deliveryUserId in :userIds "
            + "and d.assignedAt >= :from and d.assignedAt < :to")
    List<DeliveryAssignment> findForUsersAssignedBetween(@Param("companyId") UUID companyId,
                                                        @Param("userIds") Collection<UUID> userIds,
                                                        @Param("from") Instant from, @Param("to") Instant to);

    /** One delivery person's assignments assigned or delivered in {@code [from, to)} — the shipments whose POD points belong to that day. */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.deliveryUserId = :userId "
            + "and ((d.assignedAt >= :from and d.assignedAt < :to) or (d.deliveredAt >= :from and d.deliveredAt < :to))")
    List<DeliveryAssignment> findForUserTouchingBetween(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                                       @Param("from") Instant from, @Param("to") Instant to);

    /**
     * Every still-open assignment of these users, whatever day it went out: the row is ASSIGNED and its shipment is
     * actually {@code OUT_FOR_DELIVERY}. The shipment check matters because a failed attempt (markUndelivered) moves the
     * shipment back to IN_SCAN but leaves the assignment row ASSIGNED. Company-scoped on both tables. Same join as
     * {@link #searchForUpdation}. Note: this JPQL has not been run against a database (no Docker); only its text is tested.
     */
    @Query("select d from DeliveryAssignment d, com.courier.modules.shipment.domain.Shipment s"
            + " where s.id = d.shipmentId and d.companyId = :companyId and s.companyId = :companyId"
            + " and d.deliveryUserId in :userIds"
            + " and d.status = com.courier.modules.shipment.domain.DeliveryAssignmentStatus.ASSIGNED"
            + " and s.status = com.courier.modules.shipment.domain.ShipmentStatus.OUT_FOR_DELIVERY")
    List<DeliveryAssignment> findOpenForUsers(@Param("companyId") UUID companyId,
                                              @Param("userIds") Collection<UUID> userIds);

    /** These users' deliveries closed in {@code [from, to)}. */
    @Query("select d from DeliveryAssignment d where d.companyId = :companyId and d.deliveryUserId in :userIds "
            + "and d.status = com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED "
            + "and d.deliveredAt >= :from and d.deliveredAt < :to")
    List<DeliveryAssignment> findDeliveredForUsersBetween(@Param("companyId") UUID companyId,
                                                          @Param("userIds") Collection<UUID> userIds,
                                                          @Param("from") Instant from, @Param("to") Instant to);

    /** Open DRS rows handed to a co-loader whose shipment is out for delivery with a forwarding number (Shipway tracking). */
    @Query("select new com.courier.modules.shipment.domain.ForwardedRow(d.shipmentId, s.shipmentNumber, s.forwarderNumber,"
            + " d.coLoaderId, d.deliveryBranchId, d.drsNumber, s.receiverName, s.receiverContact)"
            + " from DeliveryAssignment d, Shipment s where s.id = d.shipmentId and d.companyId = :companyId"
            + " and s.companyId = :companyId and d.coLoaderId is not null"
            + " and d.status = com.courier.modules.shipment.domain.DeliveryAssignmentStatus.ASSIGNED"
            + " and s.status = com.courier.modules.shipment.domain.ShipmentStatus.OUT_FOR_DELIVERY"
            + " and s.forwarderNumber is not null and s.forwarderNumber <> ''")
    List<ForwardedRow> findOpenCoLoaderForwarded(@Param("companyId") UUID companyId);

    /** Open DRS rows handed to a delivery user (no co-loader) whose shipment is out for delivery with a forwarding number:
     *  forwarding by a user named after the courier ("Dns Bluedart"); the Shipway job tracks those users it has a courier for. */
    @Query("select new com.courier.modules.shipment.domain.ForwardedRow(d.shipmentId, s.shipmentNumber, s.forwarderNumber,"
            + " d.coLoaderId, d.deliveryUserId, d.deliveryBranchId, d.drsNumber, s.receiverName, s.receiverContact)"
            + " from DeliveryAssignment d, Shipment s where s.id = d.shipmentId and d.companyId = :companyId"
            + " and s.companyId = :companyId and d.coLoaderId is null and d.deliveryUserId is not null"
            + " and d.status = com.courier.modules.shipment.domain.DeliveryAssignmentStatus.ASSIGNED"
            + " and s.status = com.courier.modules.shipment.domain.ShipmentStatus.OUT_FOR_DELIVERY"
            + " and s.forwarderNumber is not null and s.forwarderNumber <> ''")
    List<ForwardedRow> findOpenUserForwarded(@Param("companyId") UUID companyId);
}
