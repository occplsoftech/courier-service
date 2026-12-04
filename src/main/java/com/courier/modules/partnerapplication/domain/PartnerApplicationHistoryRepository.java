package com.courier.modules.partnerapplication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PartnerApplicationHistoryRepository extends JpaRepository<PartnerApplicationHistory, UUID> {

    @Query("select h from PartnerApplicationHistory h where h.companyId = :companyId and h.applicationId = :applicationId "
            + "order by h.createdAt asc")
    List<PartnerApplicationHistory> findByApplication(@Param("applicationId") UUID applicationId, @Param("companyId") UUID companyId);
}
