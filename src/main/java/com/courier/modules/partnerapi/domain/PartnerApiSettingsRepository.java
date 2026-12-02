package com.courier.modules.partnerapi.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerApiSettingsRepository extends JpaRepository<PartnerApiSettings, UUID> {

    @Query("select s from PartnerApiSettings s where s.companyId = :companyId and s.customerId = :customerId")
    Optional<PartnerApiSettings> findForCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);

    @Query("select s from PartnerApiSettings s where s.companyId = :companyId and s.awbPrefix = :prefix")
    Optional<PartnerApiSettings> findByPrefix(@Param("companyId") UUID companyId, @Param("prefix") String prefix);
}
