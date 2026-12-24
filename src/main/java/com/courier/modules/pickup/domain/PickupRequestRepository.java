package com.courier.modules.pickup.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PickupRequestRepository extends JpaRepository<PickupRequest, UUID> {

    @Query("select p from PickupRequest p where p.id = :id and p.companyId = :companyId")
    Optional<PickupRequest> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /**
     * {@code status} goes by {@link PickupStatus#shownAs}: a pickup still Requested whose shipment has already left the booking
     * branch is not waiting for anybody, so it is found under Booked (Cancelled, when the shipment was cancelled).
     */
    @Query("""
            select p from PickupRequest p
            left join Shipment s on s.id = p.shipmentId and s.companyId = p.companyId
            where p.companyId = :companyId
              and (:status is null
                   or (p.status = :status and (p.status <> com.courier.modules.pickup.domain.PickupStatus.REQUESTED
                        or s.id is null or s.status = com.courier.modules.shipment.domain.ShipmentStatus.BOOKED))
                   or (p.status = com.courier.modules.pickup.domain.PickupStatus.REQUESTED
                        and ((:status = com.courier.modules.pickup.domain.PickupStatus.CANCELLED
                                and s.status = com.courier.modules.shipment.domain.ShipmentStatus.CANCELLED)
                          or (:status = com.courier.modules.pickup.domain.PickupStatus.BOOKED
                                and s.status not in (com.courier.modules.shipment.domain.ShipmentStatus.BOOKED,
                                                     com.courier.modules.shipment.domain.ShipmentStatus.CANCELLED)))))
              and (:pdpBranchId is null or p.pdpBranchId = :pdpBranchId)
              and (:bookingBranchId is null or p.bookingBranchId = :bookingBranchId)
              and (:search is null or lower(p.pickupNo) like lower(concat('%', :search, '%'))
                   or lower(p.shipmentNo) like lower(concat('%', :search, '%'))
                   or lower(p.contactName) like lower(concat('%', :search, '%'))
                   or p.contactMobile like concat('%', :search, '%')
                   or p.pincode like concat('%', :search, '%'))
            order by p.createdAt desc""")
    Page<PickupRequest> search(@Param("companyId") UUID companyId, @Param("status") PickupStatus status,
                               @Param("pdpBranchId") UUID pdpBranchId, @Param("bookingBranchId") UUID bookingBranchId,
                               @Param("search") String search,
                               Pageable pageable);

    @Query("select p from PickupRequest p where p.companyId = :companyId and p.pickupNo = :pickupNo")
    Optional<PickupRequest> findByPickupNo(@Param("companyId") UUID companyId, @Param("pickupNo") String pickupNo);

    @Query("select p from PickupRequest p where p.companyId = :companyId and (p.shipmentNo = :number or p.pickupNo = :number) "
            + "and p.status in :statuses order by p.createdAt desc")
    List<PickupRequest> findByNumber(@Param("companyId") UUID companyId, @Param("number") String number,
                                     @Param("statuses") java.util.Collection<PickupStatus> statuses);

    /** Open requests without a shipment that carry this number, as the shipment number reserved for them or their own. Ids
     *  only, so the row is first loaded under {@link #findByIdForUpdate}'s lock. */
    @Query("select p.id from PickupRequest p where p.companyId = :companyId and p.shipmentId is null "
            + "and (p.shipmentNo = :number or p.pickupNo = :number) "
            + "and p.status not in (com.courier.modules.pickup.domain.PickupStatus.BOOKED, "
            + "com.courier.modules.pickup.domain.PickupStatus.FAILED, com.courier.modules.pickup.domain.PickupStatus.CANCELLED)")
    List<UUID> findIdsAwaitingShipment(@Param("companyId") UUID companyId, @Param("number") String number);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PickupRequest p where p.id = :id and p.companyId = :companyId")
    Optional<PickupRequest> findByIdForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select p from PickupRequest p where p.companyId = :companyId and p.shipmentId = :shipmentId")
    Optional<PickupRequest> findByShipment(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId);

    @Query("select count(p) from PickupRequest p where p.companyId = :companyId and p.createdAt >= :from and p.createdAt < :to")
    long countCreatedBetween(@Param("companyId") UUID companyId, @Param("from") Instant from, @Param("to") Instant to);

    /** Rows of pickup status, status of its shipment (null without one), count. */
    @Query("select p.status, s.status, count(p) from PickupRequest p "
            + "left join Shipment s on s.id = p.shipmentId and s.companyId = p.companyId where p.companyId = :companyId "
            + "and (:pdpBranchId is null or p.pdpBranchId = :pdpBranchId) "
            + "and (:bookingBranchId is null or p.bookingBranchId = :bookingBranchId) group by p.status, s.status")
    List<Object[]> countByStatus(@Param("companyId") UUID companyId, @Param("pdpBranchId") UUID pdpBranchId,
                                 @Param("bookingBranchId") UUID bookingBranchId);

    /** Rows of shipment id, current shipment status. */
    @Query("select s.id, s.status from Shipment s where s.companyId = :companyId and s.id in :ids")
    List<Object[]> shipmentStatuses(@Param("companyId") UUID companyId, @Param("ids") java.util.Collection<UUID> ids);
}
