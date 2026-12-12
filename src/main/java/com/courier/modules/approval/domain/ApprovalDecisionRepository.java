package com.courier.modules.approval.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ApprovalDecisionRepository extends JpaRepository<ApprovalDecision, UUID> {

    @Query("select d from ApprovalDecision d where d.companyId = :companyId and d.requestId in :ids order by d.stepNo")
    List<ApprovalDecision> findForRequests(@Param("companyId") UUID companyId, @Param("ids") Collection<UUID> ids);
}
