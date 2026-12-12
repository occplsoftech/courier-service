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

public interface RateCollectionShareRepository extends JpaRepository<RateCollectionShare, UUID> {

    @Query("select s from RateCollectionShare s where s.companyId = :companyId and s.cardId = :cardId")
    List<RateCollectionShare> findByCard(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId);
}
