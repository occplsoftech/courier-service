package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingPartnerRepository extends JpaRepository<BillingPartner, UUID> {

    @Query("select p from BillingPartner p where p.companyId = :companyId and p.id = :id")
    Optional<BillingPartner> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select p from BillingPartner p where p.companyId = :companyId order by p.name")
    List<BillingPartner> findAllInCompany(@Param("companyId") UUID companyId);

    @Query("select p from BillingPartner p where p.companyId = :companyId and p.nameKey = :key")
    Optional<BillingPartner> findByNameKey(@Param("companyId") UUID companyId, @Param("key") String key);

    @Query("select p from BillingPartner p where p.companyId = :companyId and p.vendorBranchId = :branchId")
    Optional<BillingPartner> findByVendorBranch(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId);

    @Query("select p from BillingPartner p where p.companyId = :companyId and p.coLoaderId = :coLoaderId")
    Optional<BillingPartner> findByCoLoader(@Param("companyId") UUID companyId, @Param("coLoaderId") UUID coLoaderId);

    @Query("select p from BillingPartner p where p.companyId = :companyId and p.mobile = :mobile")
    List<BillingPartner> findByMobile(@Param("companyId") UUID companyId, @Param("mobile") String mobile);

    /** Companies with any billing partner (for the monthly statement run; not company-scoped on purpose). */
    @Query("select distinct p.companyId from BillingPartner p")
    List<UUID> findCompaniesWithPartners();
}
