package com.courier.modules.cashbill.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CashBillRepository extends JpaRepository<CashBill, UUID> {

    /** The live (not cancelled) bill the shipment is on, alone or with others. */
    @Query("select b from CashBill b where b.companyId = :companyId "
            + "and b.status = com.courier.modules.cashbill.domain.CashBill.Status.ISSUED "
            + "and b.id in (select l.billId from CashBillShipment l where l.companyId = :companyId "
            + "and l.shipmentId = :shipmentId and l.live = true)")
    Optional<CashBill> findLive(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId);

    /** Takes the next number and locks the series row until the transaction ends; read it with {@link #lastNo}. */
    @Modifying
    @Query(value = "INSERT INTO cash_bill_series (company_id, series_fy, last_no) VALUES (:companyId, :fy, 1) "
            + "ON DUPLICATE KEY UPDATE last_no = last_no + 1", nativeQuery = true)
    void advanceSeries(@Param("companyId") byte[] companyId, @Param("fy") String fy);

    @Query(value = "SELECT last_no FROM cash_bill_series WHERE company_id = :companyId AND series_fy = :fy FOR UPDATE",
            nativeQuery = true)
    int lastNo(@Param("companyId") byte[] companyId, @Param("fy") String fy);
}
