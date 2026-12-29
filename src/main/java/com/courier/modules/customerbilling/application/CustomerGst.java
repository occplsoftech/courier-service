package com.courier.modules.customerbilling.application;

import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A business customer's GST, one answer for the booking, the rate screens and the invoice: the customer's own GST %, else
 * Settings → Finance → Credit customer GST %; CGST + SGST or IGST by the customer's state ({@link CustomerInvoiceGenerator#taxContext}).
 */
@Component
@RequiredArgsConstructor
public class CustomerGst {

    private final CustomerInvoiceGenerator generator;

    /** The customer's GST %; null without a customer (a walk-in booking uses the company's booking GST %). */
    @Transactional(readOnly = true)
    public BigDecimal percent(UUID customerId) {
        return customerId == null ? null : of(customerId).gstPercent();
    }

    @Transactional(readOnly = true)
    public CustomerInvoiceGenerator.TaxContext of(UUID customerId) {
        UUID company = CompanyContext.getCompanyId().orElseThrow(() -> new com.courier.shared.exception.BusinessRuleException(
                "No company is bound to this request. Customers belong to a company."));
        return generator.taxContext(company, customerId);
    }
}
