package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LineDisputeRepository extends JpaRepository<LineDispute, UUID> {

    @Query("select d from LineDispute d where d.companyId = :companyId and d.id = :id")
    Optional<LineDispute> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select d from LineDispute d where d.companyId = :companyId and d.openLineId = :lineId")
    Optional<LineDispute> findOpenForLine(@Param("companyId") UUID companyId, @Param("lineId") UUID lineId);

    @Query("select d from LineDispute d where d.companyId = :companyId and d.statementId = :statementId order by d.createdAt")
    List<LineDispute> findByStatement(@Param("companyId") UUID companyId, @Param("statementId") UUID statementId);

    @Query("select d from LineDispute d where d.companyId = :companyId and (:status is null or d.status = :status) "
            + "and (:partnerId is null or d.partnerId = :partnerId) order by d.createdAt desc")
    List<LineDispute> search(@Param("companyId") UUID companyId, @Param("status") DisputeStatus status,
                             @Param("partnerId") UUID partnerId);

    @Query("select count(d) > 0 from LineDispute d where d.companyId = :companyId and (d.costLineId = :lineId or d.openLineId = :lineId)")
    boolean existsForLine(@Param("companyId") UUID companyId, @Param("lineId") UUID lineId);
}
