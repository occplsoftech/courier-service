package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PartnerInvoiceRepository extends JpaRepository<PartnerInvoice, UUID> {

    @Query("select i from PartnerInvoice i where i.companyId = :companyId and i.statementId = :statementId")
    Optional<PartnerInvoice> findByStatement(@Param("companyId") UUID companyId, @Param("statementId") UUID statementId);
}
