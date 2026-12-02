package com.courier.modules.partnerapi.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerServiceableAreaRepository extends JpaRepository<PartnerServiceableArea, UUID> {

    @Query("select a from PartnerServiceableArea a where a.companyId = :companyId and a.customerId = :customerId order by a.kind, a.pincode")
    List<PartnerServiceableArea> findForCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);
}
