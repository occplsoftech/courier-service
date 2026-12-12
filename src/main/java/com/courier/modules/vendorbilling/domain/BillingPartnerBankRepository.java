package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingPartnerBankRepository extends JpaRepository<BillingPartnerBank, UUID> {

    @Query("select b from BillingPartnerBank b where b.companyId = :companyId and b.id = :id")
    Optional<BillingPartnerBank> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Active and pending accounts of these partners. */
    @Query("select b from BillingPartnerBank b where b.companyId = :companyId and b.partnerId in :partnerIds "
            + "and b.status in (com.courier.modules.vendorbilling.domain.PartnerBankStatus.ACTIVE, "
            + "com.courier.modules.vendorbilling.domain.PartnerBankStatus.PENDING)")
    List<BillingPartnerBank> findCurrent(@Param("companyId") UUID companyId, @Param("partnerIds") Collection<UUID> partnerIds);

    @Query("select b from BillingPartnerBank b where b.companyId = :companyId and b.partnerId = :partnerId and b.status = :status")
    List<BillingPartnerBank> findByStatus(@Param("companyId") UUID companyId, @Param("partnerId") UUID partnerId,
                                          @Param("status") PartnerBankStatus status);
}
