package com.courier.modules.oda.domain;

import com.courier.shared.lookup.RememberedInRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

@RememberedInRun
public interface OdaRateCardRepository extends JpaRepository<OdaRateCard, UUID> {

    /** The company's own cards and every customer's. */
    @Query("select c from OdaRateCard c where c.companyId = :companyId")
    List<OdaRateCard> findAllOfCompany(@Param("companyId") UUID companyId);

    /** What may price a booking: the company's cards and, with a customer, theirs. */
    @Query("select c from OdaRateCard c where c.companyId = :companyId and (c.customerId is null or c.customerId = :customerId)")
    List<OdaRateCard> findFor(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);
}
