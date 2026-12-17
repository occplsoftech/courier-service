package com.courier.modules.vendorbilling.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdjustmentNoteRepository extends JpaRepository<AdjustmentNote, UUID> {

    @Query("select n from AdjustmentNote n where n.companyId = :companyId and n.id = :id")
    Optional<AdjustmentNote> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Approved notes not yet billed, approved before {@code before}. */
    @Query("select n from AdjustmentNote n where n.companyId = :companyId and n.partnerId = :partnerId "
            + "and n.status = com.courier.modules.vendorbilling.domain.NoteStatus.APPROVED and n.statementId is null "
            + "and n.approvedAt < :before order by n.approvedAt")
    List<AdjustmentNote> findBillable(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                      @Param("before") Instant before);

    @Query("select distinct n.partnerId from AdjustmentNote n where n.companyId = :companyId "
            + "and n.status = com.courier.modules.vendorbilling.domain.NoteStatus.APPROVED and n.statementId is null "
            + "and n.approvedAt < :before")
    List<UUID> partnersWithBillable(@Param("companyId") UUID companyId, @Param("before") Instant before);

    @Query("select n from AdjustmentNote n where n.companyId = :companyId and n.statementId = :statementId order by n.noteNo")
    List<AdjustmentNote> findOnStatement(@Param("companyId") UUID companyId, @Param("statementId") UUID statementId);

    @Query("select n from AdjustmentNote n where n.companyId = :companyId and (:partnerId is null or n.partnerId = :partnerId) "
            + "and (:status is null or n.status = :status) order by n.createdAt desc")
    Page<AdjustmentNote> search(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                @Param("status") NoteStatus status, Pageable page);

    @Query("select count(n) from AdjustmentNote n where n.companyId = :companyId and n.noteNo like :prefix")
    long countNumbered(@Param("companyId") UUID companyId, @Param("prefix") String prefix);

    @Query("select count(n) > 0 from AdjustmentNote n where n.companyId = :companyId and n.costLineId = :lineId")
    boolean existsForLine(@Param("companyId") UUID companyId, @Param("lineId") UUID lineId);
}
