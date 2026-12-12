package com.courier.modules.approval.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApprovalPolicyRepository extends JpaRepository<ApprovalPolicy, UUID> {

    @Query("select p from ApprovalPolicy p where p.companyId = :companyId and p.subjectType = :type")
    Optional<ApprovalPolicy> findForSubject(@Param("companyId") UUID companyId, @Param("type") ApprovalSubjectType type);

    @Query("select p from ApprovalPolicy p where p.companyId = :companyId")
    List<ApprovalPolicy> findAllInCompany(@Param("companyId") UUID companyId);
}
