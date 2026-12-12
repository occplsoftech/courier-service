package com.courier.modules.vendorbilling.application;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateFixedCustomer;
import com.courier.modules.vendorbilling.domain.RateFixedCustomerRepository;
import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateAddonRepository;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateCardRepository;
import com.courier.modules.vendorbilling.domain.RateCardStatus;
import com.courier.modules.vendorbilling.domain.RateCollectionShareRepository;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.modules.vendorbilling.domain.RateLineRepository;
import com.courier.modules.vendorbilling.domain.RateSlabRepository;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateCardServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final RateCardRepository cards = mock(RateCardRepository.class);
    private final RateLineRepository lines = mock(RateLineRepository.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final ApprovalService approvals = mock(ApprovalService.class);
    private final LaneDirectory lanes = mock(LaneDirectory.class);
    private final RateFixedCustomerRepository fixedCustomers = mock(RateFixedCustomerRepository.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final List<RateFixedCustomer> savedFixed = new ArrayList<>();
    private final List<RateLine> savedLines = new ArrayList<>();
    private RateCardService service;
    private BillingPartner partner;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new RateCardService(cards, lines, mock(RateSlabRepository.class), mock(RateAddonRepository.class),
                mock(RateCollectionShareRepository.class), fixedCustomers, customers, partners, approvals, lanes, mock(AuditService.class));
        partner = new BillingPartner();
        partner.setId(UUID.randomUUID());
        partner.setName("Pune Express");
        partner.setVendorBranchId(UUID.randomUUID());
        partner.setVendorGstType(GstType.RCM);
        partner.setVendorGstRate(new BigDecimal("5"));
        when(partners.findWithinCompany(partner.getId(), COMPANY)).thenReturn(Optional.of(partner));
        when(cards.save(any())).thenAnswer(i -> {
            RateCard c = i.getArgument(0);
            if (c.getId() == null) c.setId(UUID.randomUUID());
            c.setCompanyId(COMPANY);
            return c;
        });
        when(lines.save(any())).thenAnswer(i -> {
            RateLine l = i.getArgument(0);
            l.setId(UUID.randomUUID());
            savedLines.add(l);
            return l;
        });
        when(lanes.cityName(any())).thenReturn("Pune");
        when(fixedCustomers.save(any())).thenAnswer(i -> {
            savedFixed.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(lanes.districtName(any())).thenReturn("Pune");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private RateCardCommand cmd(PartnerRole role, LocalDate from) {
        return new RateCardCommand(partner.getId(), role, from, null, null, WeightType.ACTUAL, null, null, null,
                BigDecimal.ONE, null, null, " Main card ", List.of(RateCardRulesTest.perKg(Leg.LAST_MILE, "411001 411002", BigDecimal.TEN)),
                List.of(), List.of());
    }

    private static RateCard version(int n, RateCardStatus status, LocalDate from, LocalDate to) {
        RateCard c = new RateCard();
        c.setId(UUID.randomUUID());
        c.setCompanyId(COMPANY);
        c.setCardVersion(n);
        c.setStatus(status);
        c.setValidFrom(from);
        c.setValidTo(to);
        return c;
    }

    @Test
    void createTakesNextVersionAndThePartnersGst() {
        when(cards.findVersionsForUpdate(COMPANY, partner.getId(), PartnerRole.VENDOR))
                .thenReturn(List.of(version(2, RateCardStatus.APPROVED, LocalDate.of(2026, 1, 1), null)));
        RateCard c = service.create(cmd(PartnerRole.VENDOR, LocalDate.of(2027, 1, 1)));
        assertThat(c.getCardVersion()).isEqualTo(3);
        assertThat(c.getStatus()).isEqualTo(RateCardStatus.DRAFT);
        assertThat(c.getGstType()).isEqualTo(GstType.RCM);
        assertThat(c.getGstRate()).isEqualByComparingTo("5");
        assertThat(c.getBillingUnit()).isEqualTo(BillingUnit.SHIPMENT_LR);
        assertThat(c.getNotes()).isEqualTo("Main card");
        assertThat(savedLines).singleElement().satisfies(l -> {
            assertThat(l.getDestPincodes()).isEqualTo("411001,411002");
            assertThat(l.getSortNo()).isEqualTo(1);
        });
    }

    private Customer customer(CustomerType type, String name) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setCustomerType(type);
        c.setCompanyName(name);
        c.setFirstName(name);
        when(customers.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(Optional.of(c));
        return c;
    }

    private RateCardCommand fixedCmd(FixedMode mode, RateCardCommand.FixedCustomerCmd... ticked) {
        LineCmd fixed = new LineCmd(Leg.LAST_MILE, null, null, null, null, null, RateBasis.MONTHLY_FIXED, null, null, null, null, null,
                null, null, null, null, null, null, List.of(), mode, mode == FixedMode.GROUP ? new BigDecimal("25000") : null, true,
                mode == FixedMode.GROUP ? 15 : null, mode == FixedMode.GROUP ? new BigDecimal("120") : null, List.of(ticked));
        return new RateCardCommand(partner.getId(), PartnerRole.VENDOR, LocalDate.of(2027, 1, 1), null, null, WeightType.ACTUAL, null,
                null, null, BigDecimal.ONE, null, null, null, List.of(fixed), List.of(), List.of());
    }

    @Test
    void aMonthlyFixedLineKeepsItsBusinessCustomersAndHasNoLane() {
        Customer apex = customer(CustomerType.BUSINESS, "Apex Pharma");
        service.create(fixedCmd(FixedMode.PER_CUSTOMER, new RateCardCommand.FixedCustomerCmd(apex.getId(), new BigDecimal("15000"),
                LocalDate.of(2027, 1, 1), null, false, 10, new BigDecimal("120"))));
        assertThat(savedLines).singleElement().satisfies(l -> {
            assertThat(l.getBasis()).isEqualTo(RateBasis.MONTHLY_FIXED);
            assertThat(l.getFixedMode()).isEqualTo(FixedMode.PER_CUSTOMER);
            assertThat(l.getLaneLabel()).isEqualTo("Monthly fixed");
        });
        assertThat(savedFixed).singleElement().satisfies(f -> {
            assertThat(f.getCustomerId()).isEqualTo(apex.getId());
            assertThat(f.getMonthlyAmount()).isEqualByComparingTo("15000");
            assertThat(f.isProrate()).isFalse();
            assertThat(f.getLrCap()).isEqualTo(10);
        });
    }

    @Test
    void aGroupLineDropsPerCustomerAmountsAndOnlyBusinessCustomersCanBeTicked() {
        Customer apex = customer(CustomerType.BUSINESS, "Apex Pharma");
        service.create(fixedCmd(FixedMode.GROUP, new RateCardCommand.FixedCustomerCmd(apex.getId(), new BigDecimal("15000"),
                null, null, null, 10, new BigDecimal("120"))));
        assertThat(savedFixed).singleElement().satisfies(f -> {
            assertThat(f.getMonthlyAmount()).isNull();
            assertThat(f.getLrCap()).isNull();
            assertThat(f.getCoveredFrom()).isEqualTo(LocalDate.of(2027, 1, 1));
            assertThat(f.isProrate()).isTrue();
        });
        assertThat(savedLines.get(0).getGroupAmount()).isEqualByComparingTo("25000");

        Customer person = customer(CustomerType.INDIVIDUAL, "Ravi");
        when(cards.findVersionsForUpdate(any(), any(), any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.create(fixedCmd(FixedMode.GROUP, new RateCardCommand.FixedCustomerCmd(person.getId(), null,
                LocalDate.of(2027, 1, 1), null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("is not a business customer");
    }

    @Test
    void createRefusesARoleThePartnerDoesntHaveAndASecondDraft() {
        assertThatThrownBy(() -> service.create(cmd(PartnerRole.CO_LOADER, LocalDate.of(2027, 1, 1))))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Pune Express is not a co-loader.");
        when(cards.findVersionsForUpdate(COMPANY, partner.getId(), PartnerRole.VENDOR))
                .thenReturn(List.of(version(1, RateCardStatus.PENDING_APPROVAL, LocalDate.of(2027, 1, 1), null)));
        assertThatThrownBy(() -> service.create(cmd(PartnerRole.VENDOR, LocalDate.of(2027, 1, 1))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Version 1 of this card is still waiting for approval; finish it first.");
    }

    @Test
    void startClash() {
        RateCard draft = version(3, RateCardStatus.DRAFT, LocalDate.of(2027, 1, 1), null);
        assertThat(RateCardService.startClash(draft, List.of(draft,
                version(2, RateCardStatus.APPROVED, LocalDate.of(2026, 6, 1), null),
                version(1, RateCardStatus.RETIRED, LocalDate.of(2027, 6, 1), null)))).isNull();
        assertThat(RateCardService.startClash(draft, List.of(version(2, RateCardStatus.APPROVED, LocalDate.of(2027, 1, 1), null))))
                .isEqualTo("The card must start after version 2, which starts on 1 Jan 2027.");
        assertThat(RateCardService.startClash(draft, List.of(version(2, RateCardStatus.PENDING_APPROVAL, LocalDate.of(2026, 1, 1), null))))
                .isEqualTo("Version 2 of this card is already waiting for approval.");
    }

    @Test
    void approvalEndsThePreviousVersionTheDayBefore() {
        RateCard v1 = version(1, RateCardStatus.APPROVED, LocalDate.of(2026, 1, 1), null);
        RateCard v2 = version(2, RateCardStatus.APPROVED, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31));
        RateCard v3 = version(3, RateCardStatus.PENDING_APPROVAL, LocalDate.of(2027, 1, 1), null);
        RateCard old = version(0, RateCardStatus.APPROVED, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31));
        when(cards.findForUpdate(v3.getId(), COMPANY)).thenReturn(Optional.of(v3));
        when(cards.findVersionsForUpdate(eq(COMPANY), any(), any())).thenReturn(List.of(v3, v2, v1, old));
        ApprovalRequest r = new ApprovalRequest();
        r.setCompanyId(COMPANY);
        r.setSubjectId(v3.getId());
        service.approved(r);
        assertThat(v3.getStatus()).isEqualTo(RateCardStatus.APPROVED);
        assertThat(v2.getValidTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(v1.getValidTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(old.getValidTo()).isEqualTo(LocalDate.of(2025, 12, 31));
    }

    @Test
    void returnedGoesBackToDraft() {
        RateCard v = version(1, RateCardStatus.PENDING_APPROVAL, LocalDate.of(2027, 1, 1), null);
        when(cards.findForUpdate(v.getId(), COMPANY)).thenReturn(Optional.of(v));
        ApprovalRequest r = new ApprovalRequest();
        r.setCompanyId(COMPANY);
        r.setSubjectId(v.getId());
        r.setStatus(com.courier.modules.approval.domain.ApprovalStatus.REJECTED);
        service.returned(r);
        assertThat(v.getStatus()).isEqualTo(RateCardStatus.DRAFT);
    }

    @Test
    void submitChecksTheCardBeforeRaisingTheApproval() {
        RateCard v = version(1, RateCardStatus.DRAFT, LocalDate.of(2027, 1, 1), null);
        v.setPartnerId(partner.getId());
        v.setPartnerRole(PartnerRole.VENDOR);
        v.setWeightType(WeightType.CHARGEABLE);
        when(cards.findForUpdate(v.getId(), COMPANY)).thenReturn(Optional.of(v));
        when(lines.findByCard(COMPANY, v.getId())).thenReturn(List.of());
        assertThatThrownBy(() -> service.submit(v.getId())).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("volumetric divisor").hasMessageContaining("Add at least one rate line.");
        verify(approvals, never()).raise(any(), any(), anyString());

        v.setWeightType(WeightType.ACTUAL);
        RateLine l = new RateLine();
        l.setId(UUID.randomUUID());
        l.setLeg(Leg.LAST_MILE);
        l.setBasis(com.courier.modules.vendorbilling.domain.RateBasis.PER_KG);
        l.setRate(BigDecimal.TEN);
        when(lines.findByCard(COMPANY, v.getId())).thenReturn(List.of(l));
        when(cards.findVersionsForUpdate(eq(COMPANY), any(), any())).thenReturn(List.of(v));
        service.submit(v.getId());
        assertThat(v.getStatus()).isEqualTo(RateCardStatus.PENDING_APPROVAL);
        verify(approvals).raise(ApprovalSubjectType.RATE_CARD, v.getId(),
                "Rate card v1 for Pune Express (vendor) from 1 Jan 2027: 1 line(s)");
    }

    @Test
    void approvedCardsCantBeEdited() {
        RateCard v = version(1, RateCardStatus.APPROVED, LocalDate.of(2027, 1, 1), null);
        when(cards.findForUpdate(v.getId(), COMPANY)).thenReturn(Optional.of(v));
        assertThatThrownBy(() -> service.update(v.getId(), cmd(PartnerRole.VENDOR, LocalDate.of(2027, 1, 1))))
                .hasMessage("An approved card can't be changed; start a new version.");
    }
}
