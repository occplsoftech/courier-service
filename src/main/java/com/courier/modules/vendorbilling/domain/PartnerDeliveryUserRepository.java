package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerDeliveryUserRepository extends JpaRepository<PartnerDeliveryUser, UUID> {

    @Query("select p from PartnerDeliveryUser p where p.companyId = :companyId")
    List<PartnerDeliveryUser> findAllInCompany(@Param("companyId") UUID companyId);

    @Query("select p from PartnerDeliveryUser p where p.companyId = :companyId and p.userId = :userId")
    Optional<PartnerDeliveryUser> findByUser(@Param("companyId") UUID companyId, @Param("userId") UUID userId);

    /** Hard delete: one row per user (unique key), so the user can be linked again later. */
    @Modifying
    @Query("delete from PartnerDeliveryUser p where p.companyId = :companyId and p.userId = :userId")
    int deleteByUser(@Param("companyId") UUID companyId, @Param("userId") UUID userId);
}
