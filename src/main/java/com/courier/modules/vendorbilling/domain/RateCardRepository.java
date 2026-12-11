package com.courier.modules.vendorbilling.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RateCardRepository extends JpaRepository<RateCard, UUID> {

    @Query("select c from RateCard c where c.companyId = :companyId and c.id = :id")
    Optional<RateCard> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from RateCard c where c.companyId = :companyId and c.id = :id")
    Optional<RateCard> findForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select c from RateCard c where c.companyId = :companyId order by c.partnerId, c.partnerRole, c.cardVersion desc")
    List<RateCard> findAllInCompany(@Param("companyId") UUID companyId);

    /** Every version of one partner's card for one role, newest first; locked, for approval and versioning. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from RateCard c where c.companyId = :companyId and c.partnerId = :partnerId and c.partnerRole = :role "
            + "order by c.cardVersion desc")
    List<RateCard> findVersionsForUpdate(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                         @Param("role") PartnerRole role);

    @Query("select c from RateCard c where c.companyId = :companyId and c.partnerId = :partnerId and c.partnerRole = :role "
            + "order by c.cardVersion desc")
    List<RateCard> findVersions(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                @Param("role") PartnerRole role);

    @Query("select count(c) from RateCard c where c.companyId = :companyId and c.partnerId in :partnerIds")
    long countForPartners(@Param("companyId") UUID companyId, @Param("partnerIds") Collection<UUID> partnerIds);
}
