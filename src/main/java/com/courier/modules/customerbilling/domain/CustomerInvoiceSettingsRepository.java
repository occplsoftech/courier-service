package com.courier.modules.customerbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CustomerInvoiceSettingsRepository extends JpaRepository<CustomerInvoiceSettings, UUID> {

    @Query("select s from CustomerInvoiceSettings s where s.companyId = :companyId")
    Optional<CustomerInvoiceSettings> findForCompany(@Param("companyId") UUID companyId);
}
