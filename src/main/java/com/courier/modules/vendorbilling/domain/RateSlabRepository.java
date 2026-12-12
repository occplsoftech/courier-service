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

public interface RateSlabRepository extends JpaRepository<RateSlab, UUID> {

    @Query("select s from RateSlab s where s.companyId = :companyId and s.lineId in :lineIds order by s.fromKg")
    List<RateSlab> findByLines(@Param("companyId") UUID companyId, @Param("lineIds") Collection<UUID> lineIds);
}
