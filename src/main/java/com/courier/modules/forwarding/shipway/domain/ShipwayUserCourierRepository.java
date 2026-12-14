package com.courier.modules.forwarding.shipway.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShipwayUserCourierRepository extends JpaRepository<ShipwayUserCourier, UUID> {

    @Query("select m from ShipwayUserCourier m where m.companyId = :companyId")
    List<ShipwayUserCourier> findAllWithinCompany(@Param("companyId") UUID companyId);

    @Query("select m from ShipwayUserCourier m where m.userId = :userId and m.companyId = :companyId")
    Optional<ShipwayUserCourier> findByUserWithinCompany(@Param("userId") UUID userId, @Param("companyId") UUID companyId);

    /** Hard delete: one row per user (unique key), so a removed courier can be set again later. */
    @Modifying
    @Transactional
    @Query("delete from ShipwayUserCourier m where m.userId = :userId and m.companyId = :companyId")
    void deleteByUserWithinCompany(@Param("userId") UUID userId, @Param("companyId") UUID companyId);
}
