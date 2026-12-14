package com.courier.modules.partnerapplication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PartnerApplicationApprovalRepository extends JpaRepository<PartnerApplicationApproval, UUID> {

    @Query("select a from PartnerApplicationApproval a where a.companyId = :companyId and a.applicationId = :applicationId")
    List<PartnerApplicationApproval> findByApplication(@Param("applicationId") UUID applicationId,
                                                       @Param("companyId") UUID companyId);

    /** Clears every decision when an application is reopened, so the three steps start again. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from PartnerApplicationApproval a where a.companyId = :companyId and a.applicationId = :applicationId")
    int deleteByApplication(@Param("applicationId") UUID applicationId, @Param("companyId") UUID companyId);
}
