package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface RateFixedCustomerRepository extends JpaRepository<RateFixedCustomer, UUID> {

    @Query("select f from RateFixedCustomer f where f.companyId = :companyId and f.cardId = :cardId order by f.coveredFrom")
    List<RateFixedCustomer> findByCard(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId);
}
