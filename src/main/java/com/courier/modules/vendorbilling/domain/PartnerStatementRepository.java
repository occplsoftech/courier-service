package com.courier.modules.vendorbilling.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerStatementRepository extends JpaRepository<PartnerStatement, UUID> {

    @Query("select s from PartnerStatement s where s.companyId = :companyId and s.id = :id")
    Optional<PartnerStatement> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select s from PartnerStatement s where s.companyId = :companyId and s.partnerId = :partnerId and s.period = :period")
    Optional<PartnerStatement> findForPeriod(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                             @Param("period") String period);

    @Query("select s from PartnerStatement s where s.companyId = :companyId "
            + "and (:period is null or s.period = :period) and (:status is null or s.status = :status) "
            + "and (:partnerId is null or s.partnerId = :partnerId) order by s.period desc, s.statementNo desc")
    Page<PartnerStatement> search(@Param("companyId") UUID companyId, @Param("period") String period,
                                  @Param("status") StatementStatus status, @Param("partnerId") UUID partnerId, Pageable page);

    /** Phase 7: what the partner sees in its portal, every statement but drafts. */
    @Query("select s from PartnerStatement s where s.companyId = :companyId and s.partnerId = :partnerId "
            + "and s.status <> com.courier.modules.vendorbilling.domain.StatementStatus.DRAFT order by s.period desc, s.statementNo desc")
    Page<PartnerStatement> findSentToPartner(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId, Pageable page);

    @Query("select count(s) from PartnerStatement s where s.companyId = :companyId and s.statementNo like :prefix")
    long countNumbered(@Param("companyId") UUID companyId, @Param("prefix") String prefix);

    /** An approved receivable (negative net) from before this period, still to be carried or received. */
    @Query("select s from PartnerStatement s where s.companyId = :companyId and s.partnerId = :partnerId "
            + "and s.status = com.courier.modules.vendorbilling.domain.StatementStatus.APPROVED and s.net < 0 "
            + "and s.periodTo < :before order by s.periodTo desc")
    List<PartnerStatement> findReceivables(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                           @Param("before") LocalDate before);

    /** This financial year's earlier statements: [sum taxable, sum TDS base], for the annual threshold and catch-up. */
    @Query("select coalesce(sum(s.taxable), 0), coalesce(sum(s.tdsBase), 0) from PartnerStatement s "
            + "where s.companyId = :companyId and s.partnerId = :partnerId and s.periodFrom >= :fyFrom and s.periodTo < :before")
    List<Object[]> yearSoFar(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                             @Param("fyFrom") LocalDate fyFrom, @Param("before") LocalDate before);

    @Query("select s from PartnerStatement s where s.companyId = :companyId and s.periodFrom >= :from and s.periodTo <= :to "
            + "and s.status in :statuses and s.tdsAmount > 0 order by s.period, s.statementNo")
    List<PartnerStatement> findWithTds(@Param("companyId") UUID companyId, @Param("from") LocalDate from,
                                       @Param("to") LocalDate to, @Param("statuses") Collection<StatementStatus> statuses);

    @Query("select s from PartnerStatement s where s.companyId = :companyId "
            + "and s.status = com.courier.modules.vendorbilling.domain.StatementStatus.APPROVED and s.net > 0 "
            + "order by s.dueDate, s.statementNo")
    List<PartnerStatement> findToPay(@Param("companyId") UUID companyId);
}
