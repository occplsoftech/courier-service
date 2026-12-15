package com.courier.modules.customerbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChargeRecalculationRunRepository extends JpaRepository<ChargeRecalculationRun, UUID> {

    @Query("select r from ChargeRecalculationRun r where r.companyId = :companyId and r.customerId = :customerId"
            + " order by r.createdAt desc")
    List<ChargeRecalculationRun> findForCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);

    @Query("select r from ChargeRecalculationRun r where r.companyId = :companyId and r.id = :id")
    Optional<ChargeRecalculationRun> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);
}
