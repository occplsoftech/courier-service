package com.courier.modules.approval.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ApprovalRequest r where r.id = :id and r.companyId = :companyId")
    Optional<ApprovalRequest> findForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select r from ApprovalRequest r where r.companyId = :companyId and r.pendingKey = :key")
    Optional<ApprovalRequest> findPending(@Param("companyId") UUID companyId, @Param("key") String key);

    @Query("select r from ApprovalRequest r where r.companyId = :companyId and (:status is null or r.status = :status) "
            + "and (:type is null or r.subjectType = :type) order by r.createdAt desc")
    Page<ApprovalRequest> search(@Param("companyId") UUID companyId, @Param("status") ApprovalStatus status,
                                 @Param("type") ApprovalSubjectType type, Pageable page);
}
