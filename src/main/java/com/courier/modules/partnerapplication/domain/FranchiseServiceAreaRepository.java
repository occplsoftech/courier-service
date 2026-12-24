package com.courier.modules.partnerapplication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface FranchiseServiceAreaRepository extends JpaRepository<FranchiseServiceArea, UUID> {

    @Query("select s from FranchiseServiceArea s where s.companyId = :companyId and s.applicationId = :applicationId "
            + "order by s.pincode asc, s.service asc")
    List<FranchiseServiceArea> findByApplication(@Param("applicationId") UUID applicationId, @Param("companyId") UUID companyId);

    @Query("select s from FranchiseServiceArea s where s.companyId = :companyId and s.branchId = :branchId "
            + "order by s.pincode asc, s.service asc")
    List<FranchiseServiceArea> findByBranch(@Param("branchId") UUID branchId, @Param("companyId") UUID companyId);
}
