package com.courier.modules.partnerapplication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PartnerApplicationStepRepository extends JpaRepository<PartnerApplicationStep, UUID> {

    @Query("select s from PartnerApplicationStep s where s.companyId = :companyId and s.applicationId = :applicationId")
    List<PartnerApplicationStep> findByApplication(@Param("applicationId") UUID applicationId, @Param("companyId") UUID companyId);
}
