package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerStatus;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Billing partners (vendor and co-loader payees). Company admin only for now; the accounts screens bring their own
 * permission in phase 4. A bank account takes effect only through an approved request ({@link PartnerBankApproval}).
 */
@Service
@RequiredArgsConstructor
public class BillingPartnerService {

    static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private static final Pattern GSTIN = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
    private static final Pattern ACCOUNT = Pattern.compile("^[0-9]{9,18}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final BigDecimal MAX_GST = new BigDecimal("28");
    private static final BigDecimal MAX_TDS = new BigDecimal("30");

    private final BillingPartnerRepository partners;
    private final BillingPartnerBankRepository banks;
    private final BranchRepository branches;
    private final CoLoaderRepository coLoaders;
    private final ApprovalService approvals;
    private final AuditService audit;

    // ---- reading ----

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<BillingPartner> list() {
        return partners.findAllInCompany(CompanyContext.requireCompanyId());
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public BillingPartner get(UUID id) {
        return load(id);
    }

    /** The active and pending bank accounts of these partners. */
    @Transactional(readOnly = true)
    public List<BillingPartnerBank> currentBanks(List<UUID> partnerIds) {
        if (partnerIds.isEmpty()) return List.of();
        return banks.findCurrent(CompanyContext.requireCompanyId(), partnerIds);
    }

    /** The partner paid for work done by this vendor branch, if any (used by later phases). */
    @Transactional(readOnly = true)
    public Optional<BillingPartner> forVendorBranch(UUID branchId) {
        return partners.findByVendorBranch(CompanyContext.requireCompanyId(), branchId);
    }

    /** The partner paid for work done by this co-loader, if any (used by later phases). */
    @Transactional(readOnly = true)
    public Optional<BillingPartner> forCoLoader(UUID coLoaderId) {
        return partners.findByCoLoader(CompanyContext.requireCompanyId(), coLoaderId);
    }

    // ---- writing ----

    @Transactional
    @PreAuthorize(ADMIN)
    public BillingPartner create(PartnerCommand cmd) {
        BillingPartner p = new BillingPartner();
        apply(p, cmd);
        BillingPartner saved = partners.save(p);
        audit.record(AuditAction.BILLING_PARTNER_CREATED, "BillingPartner", saved.getId(), Map.of("name", saved.getName()));
        return saved;
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public BillingPartner update(UUID id, PartnerCommand cmd) {
        BillingPartner p = load(id);
        apply(p, cmd);
        BillingPartner saved = partners.save(p);
        audit.record(AuditAction.BILLING_PARTNER_UPDATED, "BillingPartner", saved.getId(), Map.of("name", saved.getName()));
        return saved;
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public BillingPartner setActive(UUID id, boolean active) {
        BillingPartner p = load(id);
        p.setStatus(active ? BillingPartnerStatus.ACTIVE : BillingPartnerStatus.INACTIVE);
        BillingPartner saved = partners.save(p);
        audit.record(active ? AuditAction.BILLING_PARTNER_ACTIVATED : AuditAction.BILLING_PARTNER_DEACTIVATED,
                "BillingPartner", saved.getId(), Map.of("name", saved.getName()));
        return saved;
    }

    /**
     * Proposes a payout bank account. It waits for approval; until then payouts use the current account (if any), and the
     * partner shows "bank change waiting for approval".
     */
    @Transactional
    @PreAuthorize(ADMIN)
    public ApprovalRequest proposeBank(UUID partnerId, String holder, String accountNumber, String ifsc, String bankName) {
        BillingPartner p = load(partnerId);
        String h = clean(holder, 150);
        String n = accountNumber == null ? "" : accountNumber.replaceAll("\\s+", "");
        String code = ifsc == null ? "" : ifsc.trim().toUpperCase(Locale.ROOT);
        if (h == null) throw new BusinessRuleException("Enter the account holder's name.");
        if (!ACCOUNT.matcher(n).matches()) throw new BusinessRuleException("Enter the account number: 9 to 18 digits.");
        if (!IFSC.matcher(code).matches()) throw new BusinessRuleException("Enter a valid IFSC, e.g. SBIN0001234.");
        if (approvals.pendingFor(ApprovalSubjectType.PARTNER_BANK, p.getId()).isPresent()) {
            throw new BusinessRuleException("A bank change for %s already waits for approval.".formatted(p.getName()));
        }
        BillingPartnerBank b = new BillingPartnerBank();
        b.setPartnerId(p.getId());
        b.setAccountHolder(h);
        b.setAccountNumber(n);
        b.setIfsc(code);
        b.setBankName(clean(bankName, 150));
        b.setStatus(PartnerBankStatus.PENDING);
        banks.save(b);
        p.setBankReviewRequired(true);
        partners.save(p);
        audit.record(AuditAction.BILLING_PARTNER_BANK_PROPOSED, "BillingPartner", p.getId(),
                Map.of("account", b.maskedNumber(), "ifsc", code));
        // Subject = the partner, so a partner has one bank change open at a time; the handler finds its PENDING account.
        return approvals.raise(ApprovalSubjectType.PARTNER_BANK, p.getId(),
                "Bank account for %s: %s, IFSC %s, holder %s".formatted(p.getName(), b.maskedNumber(), code, h));
    }

    // ---- rules ----

    /** Validates and copies the command onto the partner. Refuses with the first problem found. */
    void apply(BillingPartner p, PartnerCommand c) {
        List<String> problems = new ArrayList<>(problems(c));
        if (problems.isEmpty()) problems.addAll(conflicts(c, p.getId()));
        if (!problems.isEmpty()) throw new BusinessRuleException(problems.get(0));
        String name = clean(c.name(), 150);
        String mobile = digits(c.mobile());
        p.setName(name);
        p.setVendorBranchId(c.vendorBranchId());
        p.setCoLoaderId(c.coLoaderId());
        p.setContactPerson(clean(c.contactPerson(), 150));
        p.setMobile(mobile);
        p.setEmail(clean(c.email(), 255));
        p.setCity(clean(c.city(), 100));
        p.setPickupFromOffice(c.pickupFromOffice());
        p.setCreditDays(c.creditDays() == null ? 30 : c.creditDays());
        p.setNotes(clean(c.notes(), 500));
        p.setGstin(upper(c.gstin()));
        p.setVendorGstType(gstType(c.vendorGstType()));
        p.setVendorGstRate(gstRate(c.vendorGstType(), c.vendorGstRate()));
        p.setCoLoaderGstType(gstType(c.coLoaderGstType()));
        p.setCoLoaderGstRate(gstRate(c.coLoaderGstType(), c.coLoaderGstRate()));
        p.setPan(upper(c.pan()));
        p.setConstitution(c.constitution());
        p.setTdsSection(c.tdsSection() == null || c.tdsSection().isBlank() ? "194C" : c.tdsSection().trim());
        p.setTdsRate(c.tdsRate());
        if (c.tdsSingleThreshold() != null) p.setTdsSingleThreshold(c.tdsSingleThreshold());
        if (c.tdsAnnualThreshold() != null) p.setTdsAnnualThreshold(c.tdsAnnualThreshold());
        p.setTdsExempt(c.tdsExempt());
        p.setTdsExemptReason(c.tdsExempt() ? clean(c.tdsExemptReason(), 300) : null);
        if (c.carryNegativeBalance() != null) p.setCarryNegativeBalance(c.carryNegativeBalance());
    }

    /**
     * Clashes with other partners and bad links: the same name or mobile, a vendor branch that isn't a Pickup-Delivery
     * Partner, a branch or co-loader already linked elsewhere. {@code selfId}: the partner being edited (null when new).
     */
    List<String> conflicts(PartnerCommand c, UUID selfId) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<String> out = new ArrayList<>();
        String name = clean(c.name(), 150);
        partners.findByNameKey(companyId, BillingPartner.keyOf(name)).filter(o -> !o.getId().equals(selfId))
                .ifPresent(o -> out.add("A partner named %s already exists.".formatted(o.getName())));
        String mobile = digits(c.mobile());
        if (mobile != null && partners.findByMobile(companyId, mobile).stream().anyMatch(o -> !o.getId().equals(selfId))) {
            out.add("Another partner already has mobile %s.".formatted(mobile));
        }
        if (c.vendorBranchId() != null) {
            Optional<Branch> b = branches.findByIdWithinCompany(c.vendorBranchId(), companyId);
            if (b.isEmpty()) out.add("That vendor branch doesn't exist.");
            else if (b.get().getBranchType() != BranchType.PICKUP_DELIVERY_PARTNER) {
                out.add("%s is not a Pickup-Delivery Partner branch.".formatted(b.get().getBranchName()));
            } else {
                partners.findByVendorBranch(companyId, b.get().getId()).filter(o -> !o.getId().equals(selfId))
                        .ifPresent(o -> out.add("Vendor %s is already partner %s.".formatted(b.get().getBranchName(), o.getName())));
            }
        }
        if (c.coLoaderId() != null) {
            Optional<CoLoader> cl = coLoaders.findWithinCompany(c.coLoaderId(), companyId);
            if (cl.isEmpty()) out.add("That co-loader doesn't exist.");
            else partners.findByCoLoader(companyId, cl.get().getId()).filter(o -> !o.getId().equals(selfId))
                    .ifPresent(o -> out.add("Co-loader %s is already partner %s.".formatted(cl.get().getName(), o.getName())));
        }
        return out;
    }

    /** Every problem with the command that needs no lookup, in form order. Empty = fine. */
    static List<String> problems(PartnerCommand c) {
        List<String> out = new ArrayList<>();
        String name = clean(c.name(), 1000);
        if (name == null) out.add("Enter the partner's name.");
        else if (name.length() > 150) out.add("The name is longer than 150 characters.");
        if (c.vendorBranchId() == null && c.coLoaderId() == null) {
            out.add("Choose its role: link a vendor branch, a co-loader, or both.");
        }
        String mobile = digits(c.mobile());
        if (mobile != null && (mobile.length() < 10 || mobile.length() > 15)) out.add("The mobile number needs 10 to 15 digits.");
        String email = clean(c.email(), 255);
        if (email != null && !EMAIL.matcher(email).matches()) out.add("The email address isn't valid.");
        if (c.creditDays() != null && (c.creditDays() < 0 || c.creditDays() > 365)) out.add("Credit days must be 0 to 365.");
        String gstin = upper(c.gstin());
        if (gstin != null && !GSTIN.matcher(gstin).matches()) out.add("The GSTIN isn't valid (15 characters, e.g. 27ABCDE1234F1Z5).");
        checkGst("vendor", c.vendorGstType(), c.vendorGstRate(), gstin, c.vendorBranchId() != null, out);
        checkGst("co-loader", c.coLoaderGstType(), c.coLoaderGstRate(), gstin, c.coLoaderId() != null, out);
        String pan = upper(c.pan());
        if (pan != null && !PAN.matcher(pan).matches()) out.add("The PAN isn't valid (10 characters, e.g. ABCDE1234F).");
        if (c.tdsRate() != null && (c.tdsRate().signum() < 0 || c.tdsRate().compareTo(MAX_TDS) > 0)) {
            out.add("The TDS rate must be 0 to 30%.");
        }
        if ((c.tdsSingleThreshold() != null && c.tdsSingleThreshold().signum() < 0)
                || (c.tdsAnnualThreshold() != null && c.tdsAnnualThreshold().signum() < 0)) {
            out.add("TDS thresholds can't be negative.");
        }
        if (c.tdsExempt() && clean(c.tdsExemptReason(), 300) == null) {
            out.add("Say why no TDS is deducted (e.g. transporter declaration of 10 or fewer goods vehicles, with PAN).");
        }
        return out;
    }

    private static void checkGst(String role, GstType type, BigDecimal rate, String gstin, boolean hasRole, List<String> out) {
        GstType t = gstType(type);
        if (t == GstType.NONE) return;
        if (!hasRole) return; // ignored for a role the partner doesn't hold
        if (rate == null || rate.signum() <= 0 || rate.compareTo(MAX_GST) > 0) {
            out.add("Enter the %s GST rate (above 0, at most 28%%).".formatted(role));
        }
        if (t == GstType.FORWARD && gstin == null) out.add("A partner charging GST (%s) needs its GSTIN.".formatted(role));
    }

    private static GstType gstType(GstType t) {
        return t == null ? GstType.NONE : t;
    }

    private static BigDecimal gstRate(GstType t, BigDecimal rate) {
        return gstType(t) == GstType.NONE || rate == null ? BigDecimal.ZERO : rate;
    }

    private BillingPartner load(UUID id) {
        return partners.findWithinCompany(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("BillingPartner", id));
    }

    static String clean(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }

    static String upper(String s) {
        String t = clean(s, 50);
        return t == null ? null : t.replace(" ", "").toUpperCase(Locale.ROOT);
    }

    /** Digits only, keeping the last 10 of an Indian number written with +91 or 0. */
    static String digits(String s) {
        if (s == null) return null;
        String d = s.replaceAll("\\D", "");
        if (d.isEmpty()) return null;
        if (d.length() == 12 && d.startsWith("91")) return d.substring(2);
        if (d.length() == 11 && d.startsWith("0")) return d.substring(1);
        return d;
    }
}
