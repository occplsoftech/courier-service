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

public interface RateAddonRepository extends JpaRepository<RateAddon, UUID> {

    @Query("select a from RateAddon a where a.companyId = :companyId and a.cardId = :cardId")
    List<RateAddon> findByCard(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId);
}
