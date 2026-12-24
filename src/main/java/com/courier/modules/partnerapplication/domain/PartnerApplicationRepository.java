package com.courier.modules.partnerapplication.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerApplicationRepository extends JpaRepository<PartnerApplication, UUID>,
        JpaSpecificationExecutor<PartnerApplication> {

    @Query("select a from PartnerApplication a where a.id = :id and a.companyId = :companyId")
    Optional<PartnerApplication> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** The same, locked until the transaction ends: terms and approvals must not change at the same moment. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PartnerApplication a where a.id = :id and a.companyId = :companyId")
    Optional<PartnerApplication> findForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** The application a franchise branch was made from; empty for any other branch. */
    @Query("select a from PartnerApplication a where a.companyId = :companyId and a.branchId = :branchId")
    Optional<PartnerApplication> findByBranch(@Param("branchId") UUID branchId, @Param("companyId") UUID companyId);

    /** This mobile's applications, newest first: a second submission is pointed back at an open one. */
    @Query("select a from PartnerApplication a where a.companyId = :companyId and a.mobile = :mobile order by a.createdAt desc")
    List<PartnerApplication> findByMobile(@Param("companyId") UUID companyId, @Param("mobile") String mobile);

    /** {@code kind} null counts every kind. */
    @Query("select a.status, count(a) from PartnerApplication a where a.companyId = :companyId "
            + "and (:kind is null or a.kind = :kind) group by a.status")
    List<Object[]> countByStatus(@Param("companyId") UUID companyId, @Param("kind") PartnerApplicationKind kind);

    /** How many of each kind nobody has looked at yet. */
    @Query("select a.kind, count(a) from PartnerApplication a where a.companyId = :companyId "
            + "and a.status = com.courier.modules.partnerapplication.domain.PartnerApplicationStatus.NEW group by a.kind")
    List<Object[]> countNewByKind(@Param("companyId") UUID companyId);

    /**
     * Advances the company's reference-number counter. {@link #advanceSequence} and {@link #sequenceValue} must run
     * back to back in the caller's transaction (same contract as {@code CompanyTicketSequenceRepository}).
     */
    @Modifying
    @Query(value = "INSERT INTO partner_application_sequences (company_id, sequence_value) VALUES (:companyId, LAST_INSERT_ID(1)) "
            + "ON DUPLICATE KEY UPDATE sequence_value = LAST_INSERT_ID(sequence_value + 1)", nativeQuery = true)
    void advanceSequence(@Param("companyId") byte[] companyId);

    @Query(value = "SELECT LAST_INSERT_ID()", nativeQuery = true)
    long sequenceValue();
}
