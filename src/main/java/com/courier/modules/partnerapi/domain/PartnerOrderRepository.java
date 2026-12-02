package com.courier.modules.partnerapi.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerOrderRepository extends JpaRepository<PartnerOrder, UUID> {

    @Query("select o from PartnerOrder o where o.companyId = :companyId and o.customerId = :customerId and o.orderNumber = :orderNumber")
    Optional<PartnerOrder> findByOrderNumber(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId,
                                             @Param("orderNumber") String orderNumber);

    @Query("select o from PartnerOrder o where o.shipmentId = :shipmentId")
    Optional<PartnerOrder> findByShipment(@Param("shipmentId") UUID shipmentId);
}
