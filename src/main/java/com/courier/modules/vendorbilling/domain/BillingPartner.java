package com.courier.modules.vendorbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * The payee behind a delivery vendor (a Pickup-Delivery Partner branch), a co-loader, or both: what billing needs to
 * pay it (GST per role, TDS, bank, credit days). Its roles are the links it holds. Operations keep using the branch and
 * the co-loader.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "billing_partners")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class BillingPartner extends CompanyOwnedEntity {

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "name_key", nullable = false, length = 150)
    private String nameKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private BillingPartnerStatus status = BillingPartnerStatus.ACTIVE;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "vendor_branch_id", columnDefinition = "BINARY(16)")
    private UUID vendorBranchId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "co_loader_id", columnDefinition = "BINARY(16)")
    private UUID coLoaderId;

    @Column(name = "contact_person", length = 150)
    private String contactPerson;

    @Column(name = "mobile", length = 20)
    private String mobile;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "pickup_from_office", nullable = false)
    private boolean pickupFromOffice;

    @Column(name = "credit_days", nullable = false)
    private int creditDays = 30;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "gstin", length = 15)
    private String gstin;

    @Enumerated(EnumType.STRING)
    @Column(name = "vendor_gst_type", nullable = false, length = 10)
    private GstType vendorGstType = GstType.NONE;

    @Column(name = "vendor_gst_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal vendorGstRate = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "coloader_gst_type", nullable = false, length = 10)
    private GstType coLoaderGstType = GstType.NONE;

    @Column(name = "coloader_gst_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal coLoaderGstRate = BigDecimal.ZERO;

    @Column(name = "pan", length = 10)
    private String pan;

    @Enumerated(EnumType.STRING)
    @Column(name = "constitution", length = 12)
    private Constitution constitution;

    @Column(name = "tds_section", nullable = false, length = 20)
    private String tdsSection = "194C";

    /** Null: from the constitution (see {@code TdsRules}). */
    @Column(name = "tds_rate", precision = 5, scale = 2)
    private BigDecimal tdsRate;

    @Column(name = "tds_single_threshold", nullable = false, precision = 12, scale = 2)
    private BigDecimal tdsSingleThreshold = new BigDecimal("30000");

    @Column(name = "tds_annual_threshold", nullable = false, precision = 12, scale = 2)
    private BigDecimal tdsAnnualThreshold = new BigDecimal("100000");

    @Column(name = "tds_exempt", nullable = false)
    private boolean tdsExempt;

    @Column(name = "tds_exempt_reason", length = 300)
    private String tdsExemptReason;

    @Column(name = "carry_negative_balance", nullable = false)
    private boolean carryNegativeBalance = true;

    @Column(name = "bank_review_required", nullable = false)
    private boolean bankReviewRequired;

    public Set<PartnerRole> roles() {
        Set<PartnerRole> r = EnumSet.noneOf(PartnerRole.class);
        if (vendorBranchId != null) r.add(PartnerRole.VENDOR);
        if (coLoaderId != null) r.add(PartnerRole.CO_LOADER);
        return r;
    }

    public boolean isActive() {
        return status == BillingPartnerStatus.ACTIVE;
    }

    /** The name compared for uniqueness: lower case, no white space. */
    public static String keyOf(String name) {
        return name == null ? "" : name.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    @PrePersist
    @PreUpdate
    void refreshKey() {
        this.nameKey = keyOf(name);
    }
}
