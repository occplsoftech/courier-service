package com.courier.modules.customerbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.SQLRestriction;

/**
 * A company's tax-invoice settings (V272): where the final invoice series continues from, the default credit period,
 * and what the invoice prints beyond the company profile (MSME number, bank details, SAC code, terms).
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "customer_invoice_settings")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CustomerInvoiceSettings extends CompanyOwnedEntity {

    public static final String DEFAULT_SAC = "996812";
    public static final String DEFAULT_DESCRIPTION = "Courier and Logistics";

    /** The next final invoice's running number in the month {@link #nextInvoiceFy} / {@link #nextInvoiceMonth}; another month starts at 1. */
    @Column(name = "next_invoice_no", nullable = false)
    @Builder.Default
    private int nextInvoiceNo = 1;

    @Column(name = "next_invoice_fy", length = 7)
    private String nextInvoiceFy;

    /** The month (JAN) {@link #nextInvoiceNo} is for (V310); null = set before numbers started again each month: not used. */
    @Column(name = "next_invoice_month", length = 3)
    private String nextInvoiceMonth;

    @Column(name = "default_credit_days", nullable = false)
    @Builder.Default
    private int defaultCreditDays = 0;

    @Column(name = "msme_reg_no", length = 50)
    private String msmeRegNo;

    /** The company PAN printed on proformas and tax invoices; null = the company profile's. */
    @Column(name = "pan_number", length = 10)
    private String panNumber;

    /** The company GSTIN printed on proformas and tax invoices; null = the company profile's. */
    @Column(name = "gst_number", length = 15)
    private String gstNumber;

    @Column(name = "bank_account_no", length = 40)
    private String bankAccountNo;

    @Column(name = "bank_ifsc", length = 20)
    private String bankIfsc;

    @Column(name = "bank_name", length = 100)
    private String bankName;

    @Column(name = "bank_branch", length = 150)
    private String bankBranch;

    @Column(name = "sac_code", nullable = false, length = 10)
    @Builder.Default
    private String sacCode = DEFAULT_SAC;

    @Column(name = "service_description", nullable = false, length = 100)
    @Builder.Default
    private String serviceDescription = DEFAULT_DESCRIPTION;

    /** One term per line; null prints the standard terms. */
    @Column(name = "terms", columnDefinition = "TEXT")
    private String terms;

    /** The company stamp printed above "Authorised Signature" (V280): a data: URL, PNG/JPEG/WebP ≤ 150 KB. */
    @Column(name = "stamp_data_url", columnDefinition = "MEDIUMTEXT")
    private String stampDataUrl;

    /** The invoice footer's contact (V280); null = the company profile's mobile / e-mail / website. */
    @Column(name = "invoice_phone", length = 30)
    private String invoicePhone;

    @Column(name = "invoice_email", length = 150)
    private String invoiceEmail;

    @Column(name = "invoice_website", length = 150)
    private String invoiceWebsite;
}
