package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PartnerPaymentRepository extends JpaRepository<PartnerPayment, UUID> {

    @Query("select p from PartnerPayment p where p.companyId = :companyId and p.statementId = :statementId")
    Optional<PartnerPayment> findByStatement(@Param("companyId") UUID companyId, @Param("statementId") UUID statementId);
}
