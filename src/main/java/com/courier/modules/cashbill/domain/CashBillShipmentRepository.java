package com.courier.modules.cashbill.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface CashBillShipmentRepository extends JpaRepository<CashBillShipment, UUID> {

    @Query("select l from CashBillShipment l where l.companyId = :companyId and l.billId = :billId order by l.lineNo")
    List<CashBillShipment> findByBill(@Param("companyId") UUID companyId, @Param("billId") UUID billId);
}
