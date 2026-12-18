package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryCollectionRepository extends JpaRepository<DeliveryCollection, UUID> {

    @Query("select c from DeliveryCollection c where c.shipmentId = :shipmentId and c.companyId = :companyId")
    Optional<DeliveryCollection> findByShipmentWithinCompany(@Param("shipmentId") UUID shipmentId,
                                                             @Param("companyId") UUID companyId);

    /** Webhook lookup: no company context yet, the QR id is unique at Razorpay. */
    Optional<DeliveryCollection> findFirstByGatewayQrId(String gatewayQrId);

    /** Webhook lookup for a QR that was replaced by a newer one (a customer may still pay it). */
    default Optional<DeliveryCollection> findByPreviousQrId(String qrId) {
        return findByPreviousQrIdLike(escapeLike(qrId));
    }

    /** {@code pattern} is already escaped with {@link #escapeLike} ('!' is the escape character). */
    @Query("select c from DeliveryCollection c where concat(',', c.previousQrIds, ',') "
            + "like concat('%,', :pattern, ',%') escape '!'")
    Optional<DeliveryCollection> findByPreviousQrIdLike(@Param("pattern") String pattern);

    /** Razorpay ids look like {@code qr_XXXX} and '_' is a LIKE wildcard: escape it, '%' and the escape character. */
    static String escapeLike(String value) {
        return value.replace("!", "!!").replace("_", "!_").replace("%", "!%");
    }

    List<DeliveryCollection> findAllByShipmentIdIn(Collection<UUID> shipmentIds);

    /**
     * Rows with money received online, newest payment first: PAID, or PENDING with money already captured (a part
     * payment, or a row paid online whose charges rose and was reopened for the difference). A null branch means every
     * branch of the company.
     */
    default List<DeliveryCollection> findPaidOnlineByBranch(UUID companyId, UUID branchId) {
        return findByMethodAndStatus(companyId, DeliveryCollection.Method.ONLINE, DeliveryCollection.Status.PAID, branchId);
    }

    @Query("""
            select c from DeliveryCollection c where c.companyId = :companyId
              and c.method = :method and (c.status = :status or c.paidAmount > 0)
              and (:branchId is null or c.branchId = :branchId)
            order by c.paidAt desc""")
    List<DeliveryCollection> findByMethodAndStatus(@Param("companyId") UUID companyId,
                                                   @Param("method") DeliveryCollection.Method method,
                                                   @Param("status") DeliveryCollection.Status status,
                                                   @Param("branchId") UUID branchId);
}
