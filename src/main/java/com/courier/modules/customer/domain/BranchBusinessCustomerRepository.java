package com.courier.modules.customer.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Branch ↔ business customer assignments (V229). */
public interface BranchBusinessCustomerRepository extends JpaRepository<BranchBusinessCustomer, UUID> {

    List<BranchBusinessCustomer> findByCompanyId(UUID companyId);

    List<BranchBusinessCustomer> findByCompanyIdAndBranchId(UUID companyId, UUID branchId);

    boolean existsByCompanyIdAndBranchIdAndCustomerId(UUID companyId, UUID branchId, UUID customerId);

    @Modifying
    @Query("delete from BranchBusinessCustomer a where a.companyId = :companyId and a.branchId = :branchId "
            + "and a.customerId in :customerIds")
    int deleteAssignments(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId,
                          @Param("customerIds") Collection<UUID> customerIds);
}
