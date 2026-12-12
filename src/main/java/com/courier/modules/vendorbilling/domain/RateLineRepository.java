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

public interface RateLineRepository extends JpaRepository<RateLine, UUID> {

    @Query("select l from RateLine l where l.companyId = :companyId and l.cardId = :cardId order by l.sortNo")
    List<RateLine> findByCard(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId);

    @Query("select l from RateLine l where l.companyId = :companyId and l.cardId in :cardIds order by l.sortNo")
    List<RateLine> findByCards(@Param("companyId") UUID companyId, @Param("cardIds") Collection<UUID> cardIds);
}
