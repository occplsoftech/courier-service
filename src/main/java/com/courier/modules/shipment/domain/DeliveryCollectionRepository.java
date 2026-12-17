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
    @Query("select c from DeliveryCollection c where concat(',', c.previousQrIds, ',') like concat('%,', :qrId, ',%')")
    Optional<DeliveryCollection> findByPreviousQrId(@Param("qrId") String qrId);

    List<DeliveryCollection> findAllByShipmentIdIn(Collection<UUID> shipmentIds);
}
