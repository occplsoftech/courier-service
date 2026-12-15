package com.courier.modules.customerbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ChargeRecalculationRunLineRepository extends JpaRepository<ChargeRecalculationRunLine, UUID> {

    @Query("select l from ChargeRecalculationRunLine l where l.companyId = :companyId and l.runId = :runId"
            + " order by l.bookingDate, l.shipmentNumber")
    List<ChargeRecalculationRunLine> findByRun(@Param("companyId") UUID companyId, @Param("runId") UUID runId);
}
