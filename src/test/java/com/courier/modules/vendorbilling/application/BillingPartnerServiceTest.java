package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BillingPartnerServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID PDP_BRANCH = UUID.randomUUID();
    private static final UUID HUB_BRANCH = UUID.randomUUID();

    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final BillingPartnerBankRepository banks = mock(BillingPartnerBankRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final ApprovalService approvals = mock(ApprovalService.class);
    private final List<BillingPartnerBank> savedBanks = new ArrayList<>();
    private BillingPartnerService service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new BillingPartnerService(partners, banks, branches, mock(CoLoaderRepository.class), approvals,
                mock(AuditService.class));
        when(partners.save(any())).thenAnswer(i -> i.getArgument(0));
        when(partners.findByNameKey(eq(COMPANY), anyString())).thenReturn(Optional.empty());
        when(branches.findByIdWithinCompany(PDP_BRANCH, COMPANY)).thenReturn(Optional.of(branch(PDP_BRANCH, BranchType.PICKUP_DELIVERY_PARTNER)));
        when(branches.findByIdWithinCompany(HUB_BRANCH, COMPANY)).thenReturn(Optional.of(branch(HUB_BRANCH, BranchType.HUB)));
        when(partners.findByVendorBranch(eq(COMPANY), any())).thenReturn(Optional.empty());
        when(banks.save(any())).thenAnswer(i -> { savedBanks.add(i.getArgument(0)); return i.getArgument(0); });
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static Branch branch(UUID id, BranchType type) {
        Branch b = new Branch();
        b.setId(id);
        b.setBranchName("Pune Express");
        b.setBranchType(type);
        return b;
    }

    private static PartnerCommand vendor(String name) {
        return new PartnerCommand(name, PDP_BRANCH, null, null, "+91 98765 43210", null, null, false, null, null,
                null, null, null, null, null, null, null, null, null, null, null, false, null, null);
    }

    @Test
    void createsAVendorPartnerWithDefaults() {
        BillingPartner p = service.create(vendor("  Pune   Express "));
        assertThat(p.getName()).isEqualTo("Pune Express");
        assertThat(p.roles()).containsExactly(PartnerRole.VENDOR);
        assertThat(p.getMobile()).isEqualTo("9876543210");
        assertThat(p.getCreditDays()).isEqualTo(30);
        assertThat(p.getVendorGstType()).isEqualTo(GstType.NONE);
        assertThat(BillingPartner.keyOf(p.getName())).isEqualTo("puneexpress");
    }

    @Test
    void refusesAPartnerWithNoRoleOrALinkToANonPartnerBranch() {
        PartnerCommand noRole = new PartnerCommand("X", null, null, null, null, null, null, false, null, null, null,
                null, null, null, null, null, null, null, null, null, null, false, null, null);
        assertThatThrownBy(() -> service.create(noRole)).hasMessageContaining("Choose its role");
        PartnerCommand hub = new PartnerCommand("X", HUB_BRANCH, null, null, null, null, null, false, null, null, null,
                null, null, null, null, null, null, null, null, null, null, false, null, null);
        assertThatThrownBy(() -> service.create(hub)).hasMessageContaining("not a Pickup-Delivery Partner");
    }

    @Test
    void refusesADuplicateName() {
        BillingPartner other = new BillingPartner();
        other.setId(UUID.randomUUID());
        other.setName("Pune Express");
        when(partners.findByNameKey(COMPANY, "puneexpress")).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.create(vendor("PUNE EXPRESS"))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void checksTaxFields() {
        PartnerCommand bad = new PartnerCommand("X", PDP_BRANCH, null, null, "123", "not-mail", null, false, 400, null,
                "27ABCDE1234F1Z", GstType.FORWARD, new BigDecimal("40"), null, null, "ABCDE123", null, null,
                new BigDecimal("31"), null, null, true, null, null);
        assertThat(BillingPartnerService.problems(bad)).containsExactly(
                "The mobile number needs 10 to 15 digits.",
                "The email address isn't valid.",
                "Credit days must be 0 to 365.",
                "The GSTIN isn't valid (15 characters, e.g. 27ABCDE1234F1Z5).",
                "Enter the vendor GST rate (above 0, at most 28%).",
                "The PAN isn't valid (10 characters, e.g. ABCDE1234F).",
                "The TDS rate must be 0 to 30%.",
                "Say why no TDS is deducted (e.g. transporter declaration of 10 or fewer goods vehicles, with PAN).");
        PartnerCommand noGstin = new PartnerCommand("X", PDP_BRANCH, null, null, null, null, null, false, null, null,
                null, GstType.FORWARD, new BigDecimal("18"), null, null, null, null, null, null, null, null, false, null, null);
        assertThat(BillingPartnerService.problems(noGstin)).containsExactly("A partner charging GST (vendor) needs its GSTIN.");
        PartnerCommand rcm = new PartnerCommand("X", PDP_BRANCH, null, null, null, null, null, false, null, null,
                null, GstType.RCM, new BigDecimal("5"), GstType.FORWARD, null, "abcde1234f", Constitution.INDIVIDUAL,
                null, null, null, null, false, null, null);
        assertThat(BillingPartnerService.problems(rcm)).isEmpty(); // RCM needs no GSTIN; co-loader GST ignored without that role
    }

    @Test
    void tdsRateFollowsExemptionPanOverrideAndConstitution() {
        BillingPartner p = new BillingPartner();
        assertThat(TdsRules.effectiveRate(p)).isEqualByComparingTo("20");          // no PAN
        p.setPan("ABCDE1234F");
        p.setConstitution(Constitution.INDIVIDUAL);
        assertThat(TdsRules.effectiveRate(p)).isEqualByComparingTo("1");
        p.setConstitution(Constitution.FIRM);
        assertThat(TdsRules.effectiveRate(p)).isEqualByComparingTo("2");
        p.setTdsRate(new BigDecimal("0.75"));
        assertThat(TdsRules.effectiveRate(p)).isEqualByComparingTo("0.75");
        p.setTdsExempt(true);
        assertThat(TdsRules.effectiveRate(p)).isEqualByComparingTo("0");
    }

    @Test
    void aBankAccountWaitsForApprovalAndIsMaskedInSummaries() {
        BillingPartner p = new BillingPartner();
        p.setId(UUID.randomUUID());
        p.setName("Pune Express");
        when(partners.findWithinCompany(p.getId(), COMPANY)).thenReturn(Optional.of(p));
        when(approvals.pendingFor(ApprovalSubjectType.PARTNER_BANK, p.getId())).thenReturn(Optional.empty());
        when(approvals.raise(eq(ApprovalSubjectType.PARTNER_BANK), eq(p.getId()), anyString())).thenAnswer(i -> {
            ApprovalRequest r = new ApprovalRequest();
            r.setSummary(i.getArgument(2));
            return r;
        });
        assertThatThrownBy(() -> service.proposeBank(p.getId(), "A", "12AB", "SBIN0001234", null)).hasMessageContaining("9 to 18 digits");
        assertThatThrownBy(() -> service.proposeBank(p.getId(), "A", "123456789012", "SBIN001234", null)).hasMessageContaining("IFSC");

        ApprovalRequest r = service.proposeBank(p.getId(), "Pune Express", "1234 5678 9012", "sbin0001234", "SBI");
        assertThat(savedBanks).singleElement().satisfies(b -> {
            assertThat(b.getStatus()).isEqualTo(PartnerBankStatus.PENDING);
            assertThat(b.getAccountNumber()).isEqualTo("123456789012");
            assertThat(b.getIfsc()).isEqualTo("SBIN0001234");
        });
        assertThat(p.isBankReviewRequired()).isTrue();
        assertThat(r.getSummary()).contains("XXXXXXXX9012").doesNotContain("123456789012");
    }

    @Test
    void normalisesIndianMobiles() {
        assertThat(BillingPartnerService.digits("+91-98765 43210")).isEqualTo("9876543210");
        assertThat(BillingPartnerService.digits("09876543210")).isEqualTo("9876543210");
        assertThat(BillingPartnerService.digits(" ")).isNull();
    }
}
