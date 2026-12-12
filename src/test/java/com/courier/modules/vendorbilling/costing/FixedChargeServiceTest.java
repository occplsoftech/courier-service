package com.courier.modules.vendorbilling.costing;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.vendorbilling.application.RateCardService;
import com.courier.modules.vendorbilling.application.RateCardService.Loaded;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.CostUnitType;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateCardRepository;
import com.courier.modules.vendorbilling.domain.RateFixedCustomer;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FixedChargeServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final YearMonth NOV = YearMonth.of(2026, 11);

    private final RateCardRepository cards = mock(RateCardRepository.class);
    private final RateCardService rateCards = mock(RateCardService.class);
    private final CostLineRepository lines = mock(CostLineRepository.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final FixedChargeService service = new FixedChargeService(cards, rateCards, lines, partners, customers);
    private final List<CostLine> saved = new ArrayList<>();
    private final RateCard card = new RateCard();
    private final BillingPartner partner = new BillingPartner();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        partner.setId(UUID.randomUUID());
        partner.setVendorBranchId(UUID.randomUUID());
        card.setId(UUID.randomUUID());
        card.setCompanyId(COMPANY);
        card.setPartnerId(partner.getId());
        card.setPartnerRole(PartnerRole.VENDOR);
        card.setCardVersion(2);
        card.setValidFrom(LocalDate.of(2026, 4, 1));
        card.setGstType(GstType.FORWARD);
        card.setGstRate(new BigDecimal("18"));
        when(cards.findApprovedBetween(COMPANY, NOV.atDay(1), NOV.atEndOfMonth(), null)).thenReturn(List.of(card));
        when(partners.findWithinCompany(partner.getId(), COMPANY)).thenReturn(Optional.of(partner));
        when(lines.findUnit(any(), any(), any(), any(), any(), anyInt())).thenReturn(Optional.empty());
        when(lines.save(any())).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return i.getArgument(0);
        });
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private RateLine line(FixedMode mode) {
        RateLine l = new RateLine();
        l.setId(UUID.randomUUID());
        l.setLeg(Leg.LAST_MILE);
        l.setBasis(RateBasis.MONTHLY_FIXED);
        l.setFixedMode(mode);
        return l;
    }

    private RateFixedCustomer ticked(RateLine l, String name, String amount, LocalDate from, boolean prorate, int lrs) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setCompanyName(name);
        c.setFirstName(name);
        when(customers.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(Optional.of(c));
        RateFixedCustomer f = new RateFixedCustomer();
        f.setLineId(l.getId());
        f.setCustomerId(c.getId());
        f.setMonthlyAmount(amount == null ? null : new BigDecimal(amount));
        f.setCoveredFrom(from);
        f.setProrate(prorate);
        when(lines.countFixedLrs(eq(COMPANY), eq(l.getId()), eq(c.getId()), any(), any())).thenReturn((long) lrs);
        return f;
    }

    private void cardHolds(RateLine l, List<RateFixedCustomer> fs) {
        when(rateCards.loaded(card)).thenReturn(new Loaded(card, List.of(l), Map.of(), List.of(), List.of(), Map.of(l.getId(), fs)));
    }

    @Test
    void oneLinePerCustomerForTheMonthThatIsOver() {
        RateLine l = line(FixedMode.PER_CUSTOMER);
        RateFixedCustomer apex = ticked(l, "Apex Pharma", "15000", LocalDate.of(2026, 1, 1), false, 14);
        apex.setLrCap(10);
        apex.setOverCapRate(new BigDecimal("120"));
        RateFixedCustomer kiran = ticked(l, "Kiran Textiles", "8000", LocalDate.of(2026, 11, 16), true, 3);
        RateFixedCustomer vardhan = ticked(l, "Vardhan Auto Parts", "10000", LocalDate.of(2026, 1, 1), true, 0);
        cardHolds(l, List.of(apex, kiran, vardhan));

        List<CostLine> out = service.generate(NOV, null);

        assertThat(out).extracting(CostLine::getTaxable).satisfiesExactly(
                t -> assertThat(t).isEqualByComparingTo("15480"), t -> assertThat(t).isEqualByComparingTo("4000"),
                t -> assertThat(t).isEqualByComparingTo("10000"));
        CostLine a = out.get(0);
        assertThat(a.getUnitType()).isEqualTo(CostUnitType.CUSTOMER);
        assertThat(a.getUnitRef()).isEqualTo("Apex Pharma");
        assertThat(a.getSourceType()).isEqualTo(CostSourceType.MONTHLY_FIXED);
        assertThat(a.getStatus()).isEqualTo(CostLineStatus.PRICED);
        assertThat(a.getEventDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(a.getFixedLrs()).isEqualTo(14);
        assertThat(a.getFixedDays()).isEqualTo(30);
        assertThat(a.getFreight()).isEqualByComparingTo("15000");
        assertThat(a.getAddonsTotal()).isEqualByComparingTo("480");
        assertThat(a.getGstAmount()).isEqualByComparingTo("2786.40");
        assertThat(a.getVendorBranchId()).isEqualTo(partner.getVendorBranchId());
        assertThat(a.getLaneLabel()).isEqualTo("Monthly fixed · Nov 2026");
        assertThat(out.get(1).getFixedDays()).isEqualTo(15);
        assertThat(out.get(2).getFixedLrs()).isZero();
        assertThat(out.get(2).getWorking()).contains("0 LR(s) in the month");
    }

    @Test
    void aGroupIsOneLineAndAMonthIsWrittenOnce() {
        RateLine l = line(FixedMode.GROUP);
        l.setGroupAmount(new BigDecimal("25000"));
        l.setGroupProrate(true);
        l.setGroupLrCap(15);
        l.setGroupOverCapRate(new BigDecimal("120"));
        cardHolds(l, List.of(ticked(l, "Apex Pharma", null, LocalDate.of(2026, 1, 1), true, 14),
                ticked(l, "Kiran Textiles", null, LocalDate.of(2026, 1, 1), true, 6),
                ticked(l, "Vardhan Auto Parts", null, LocalDate.of(2026, 1, 1), true, 0)));

        CostLine g = service.generate(NOV, null).get(0);
        assertThat(g.getUnitType()).isEqualTo(CostUnitType.GROUP);
        assertThat(g.getTaxable()).isEqualByComparingTo("25600");
        assertThat(g.getFixedLrs()).isEqualTo(20);
        assertThat(g.getUnitRef()).isEqualTo("Group of 3 customer(s)");
        assertThat(g.getWorking()).contains("Kiran Textiles: 6 LR(s), covered 1 Nov to 30 Nov");

        when(lines.findUnit(eq(COMPANY), eq(Leg.LAST_MILE), eq(CostUnitType.GROUP), eq(l.getId()),
                eq(FixedChargeService.segment(l.getId(), l.getId(), NOV)), eq(1))).thenReturn(Optional.of(g));
        assertThat(service.generate(NOV, null)).isEmpty();
    }

    @Test
    void aFullMonthIsChargedOnlyByTheVersionInForceAtTheEndAndPartMonthsSplitByDays() {
        card.setValidTo(LocalDate.of(2026, 11, 15));
        RateLine l = line(FixedMode.PER_CUSTOMER);
        cardHolds(l, List.of(ticked(l, "Apex Pharma", "15000", LocalDate.of(2026, 1, 1), false, 5),
                ticked(l, "Kiran Textiles", "9000", LocalDate.of(2026, 1, 1), true, 2)));
        List<CostLine> out = service.generate(NOV, null);
        assertThat(out).singleElement().satisfies(x -> {
            assertThat(x.getUnitRef()).isEqualTo("Kiran Textiles");
            assertThat(x.getTaxable()).isEqualByComparingTo("4500");
            assertThat(x.getEventDate()).isEqualTo(LocalDate.of(2026, 11, 15));
        });
    }
}
