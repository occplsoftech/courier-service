package com.courier.modules.international.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface IntlCourierRepository extends JpaRepository<IntlCourier, UUID> {

    @Query("select c from IntlCourier c where c.companyId = :companyId order by lower(c.name)")
    List<IntlCourier> findAllOfCompany(@Param("companyId") UUID companyId);

    @Query("select count(c) > 0 from IntlCourier c where c.companyId = :companyId and lower(c.name) = lower(:name) and (:exceptId is null or c.id <> :exceptId)")
    boolean nameTaken(@Param("companyId") UUID companyId, @Param("name") String name, @Param("exceptId") UUID exceptId);
}
