package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ShipmentExpenseRepository extends JpaRepository<ShipmentExpense, UUID> {

    @Query("select e from ShipmentExpense e where e.companyId = :companyId and e.shipmentId = :shipmentId order by e.createdAt asc")
    List<ShipmentExpense> findByShipment(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId);

    /** Whether the shipment is on a live (not cancelled) customer invoice: its expenses are then locked. */
    @Query(value = "SELECT COUNT(*) FROM customer_invoice_lines l WHERE l.shipment_id = :shipmentId AND l.deleted = 0",
            nativeQuery = true)
    long countLiveInvoiceLines(@Param("shipmentId") byte[] shipmentId);
}
