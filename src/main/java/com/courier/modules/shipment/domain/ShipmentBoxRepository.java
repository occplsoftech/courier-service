package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ShipmentBoxRepository extends JpaRepository<ShipmentBox, UUID> {

    /** Every box of the shipment, removed ones included, by box number. */
    @Query("select b from ShipmentBox b where b.companyId = :companyId and b.shipmentId = :shipmentId order by b.boxNo")
    List<ShipmentBox> findByShipment(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId);

    /** The active box with this printed label. */
    @Query("select b from ShipmentBox b where b.companyId = :companyId and b.label = :label "
            + "and b.status = com.courier.modules.shipment.domain.ShipmentBoxStatus.ACTIVE")
    java.util.Optional<ShipmentBox> findActiveByLabel(@Param("companyId") UUID companyId, @Param("label") String label);
}
