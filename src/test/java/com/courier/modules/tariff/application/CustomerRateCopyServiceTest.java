package com.courier.modules.tariff.application;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.application.CustomerRateSourceService;
import com.courier.modules.customerpricing.application.ZonedRateCopyService;
import com.courier.modules.tariff.application.CustomerRateCopyService.CopyCommand;
import com.courier.modules.tariff.domain.ChargeCalcMethod;
import com.courier.modules.tariff.domain.SlabRateType;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.domain.TariffZoneRepository;
import com.courier.modules.tariff.domain.ZoneUsage;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerRateCopyServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    private final TariffRateCardRepository cards = mock(TariffRateCardRepository.class);
    private final TariffRateSlabRepository slabs = mock(TariffRateSlabRepository.class);
    private final TariffChargeRuleRepository charges = mock(TariffChargeRuleRepository.class);
    private final TariffZoneRepository zones = mock(TariffZoneRepository.class);
    private final CustomerPortalLookup customers = mock(CustomerPortalLookup.class);
    private final CustomerRateSourceService rateSource = mock(CustomerRateSourceService.class);
    private final ZonedRateCopyService zoned = mock(ZonedRateCopyService.class);
    private final BookingChargeService bookingCharges = mock(BookingChargeService.class);
    private final CustomerRateCopyService service = new CustomerRateCopyService(cards, slabs, charges, zones, customers, rateSource,
            zoned, bookingCharges, mock(AuditService.class));

    private final TariffZone pune = TariffZone.builder().code("PUNE").name("Pune").zoneUsage(ZoneUsage.BOTH).build();
    private final Customer from = customer("Alpha Ltd", "CUSTA");
    private final Customer to = customer("Beta Ltd", "CUSTB");
    private final List<TariffRateCard> created = new ArrayList<>();
    private final List<TariffRateSlab> newSlabs = new ArrayList<>();
    private final List<TariffChargeRule> newRules = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        from.setUseBusinessRates(true);
        when(zones.findByIdWithinCompany(pune.getId(), COMPANY)).thenReturn(Optional.of(pune));
        when(zoned.count(any(), any())).thenReturn(new ZonedRateCopyService.Counts(0, 0));
        when(cards.saveAndFlush(any())).thenAnswer(i -> { created.add(i.getArgument(0)); return i.getArgument(0); });
        when(slabs.saveAll(anyIterable())).thenAnswer(i -> { i.<Iterable<TariffRateSlab>>getArgument(0).forEach(newSlabs::add); return newSlabs; });
        when(charges.saveAll(anyIterable())).thenAnswer(i -> { i.<Iterable<TariffChargeRule>>getArgument(0).forEach(newRules::add); return newRules; });
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void copiesTheCardWithItsRatesChargesAndSettings() {
        TariffRateCard card = card(from, "CUST-A-PUNE", TODAY.minusDays(100), null);
        card.setVolumetricDivisor(4500);
        have(from, card);
        TariffRateSlab slab = TariffRateSlab.builder().rateCardId(card.getId()).toZoneId(UUID.randomUUID()).serviceTypeId(UUID.randomUUID())
                .packageTypeId(UUID.randomUUID()).weightFromKg(BigDecimal.ZERO).weightToKg(BigDecimal.TEN)
                .rateType(SlabRateType.PER_EXTRA_KG).rate(new BigDecimal("12.50")).stepKg(BigDecimal.ONE).build();
        when(slabs.findByCard(COMPANY, card.getId())).thenReturn(List.of(slab));
        when(charges.findByCard(COMPANY, card.getId())).thenReturn(List.of(TariffChargeRule.builder().rateCardId(card.getId())
                .chargeCode("FUEL").chargeName("Fuel").calcMethod(ChargeCalcMethod.values()[0]).chargeValue(new BigDecimal("18"))
                .taxable(false).displayOrder(3).status(TariffStatus.INACTIVE).build()));

        service.copy(to.getId(), new CopyCommand(from.getId(), TODAY.minusDays(5), null, false));

        TariffRateCard copy = created.get(0);
        assertThat(copy.getId()).isNotEqualTo(card.getId());
        assertThat(copy.getCustomerId()).isEqualTo(to.getId());
        assertThat(copy.getCode()).isEqualTo("CUST-CUSTB-PUNE");
        assertThat(copy.getName()).isEqualTo("Beta Ltd rates");
        assertThat(copy.getEffectiveFrom()).isEqualTo(TODAY.minusDays(5));
        assertThat(copy.getVolumetricDivisor()).isEqualTo(4500);
        assertThat(copy.isActive()).isTrue();
        assertThat(newSlabs).singleElement().usingRecursiveComparison()
                .comparingOnlyFields("toZoneId", "serviceTypeId", "packageTypeId", "weightFromKg", "weightToKg", "rateType", "rate", "stepKg")
                .isEqualTo(slab);
        assertThat(newSlabs.get(0).getRateCardId()).isEqualTo(copy.getId());
        assertThat(newRules).singleElement().satisfies(r -> {
            assertThat(r.getRateCardId()).isEqualTo(copy.getId());
            assertThat(r.getChargeValue()).isEqualByComparingTo("18");
            assertThat(r.isTaxable()).isFalse();
            assertThat(r.getStatus()).isEqualTo(TariffStatus.INACTIVE);
        });
        verify(zoned).replace(COMPANY, from.getId(), to.getId());
        verify(bookingCharges).copyCustomerCharges(from.getId(), to.getId());
        verify(rateSource).set(to.getId(), true);
    }

    @Test
    void skipsEndedCardsAndKeepsTheDateOfOneThatStartsLater() {
        have(from, card(from, "ENDED", TODAY.minusDays(200), TODAY.minusDays(1)), card(from, "NOW", TODAY.minusDays(20), TODAY.plusDays(9)),
                card(from, "NEXT", TODAY.plusDays(10), null));
        service.copy(to.getId(), new CopyCommand(from.getId(), null, false, false));
        assertThat(created).extracting(TariffRateCard::getEffectiveFrom).containsExactly(TODAY, TODAY.plusDays(10));
        assertThat(created).extracting(TariffRateCard::getEffectiveTo).containsExactly(TODAY.plusDays(9), null);
        verify(bookingCharges, never()).copyCustomerCharges(any(), any());
    }

    @Test
    void replacesOwnRatesOnlyWhenTold() {
        have(from, card(from, "A", TODAY.minusDays(100), null));
        TariffRateCard running = card(to, "B1", TODAY.minusDays(30), null);
        TariffRateCard later = card(to, "B2", TODAY.plusDays(3), null);
        have(to, running, later);
        assertThatThrownBy(() -> service.copy(to.getId(), new CopyCommand(from.getId(), null, true, false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Beta Ltd already has rates");
        assertThat(created).isEmpty();
        assertThat(running.getEffectiveTo()).isNull();

        service.copy(to.getId(), new CopyCommand(from.getId(), null, true, true));
        assertThat(running.isActive()).isTrue();
        assertThat(running.getEffectiveTo()).isEqualTo(TODAY.minusDays(1));
        assertThat(later.isActive()).isFalse();
        assertThat(created).hasSize(1);
    }

    @Test
    void ownExtraChargesNeedAYesOnlyWhenTheyWouldBeReplaced() {
        have(from, card(from, "A", TODAY.minusDays(100), null));
        when(bookingCharges.customerChargeCount(to.getId())).thenReturn(2);
        assertThatThrownBy(() -> service.copy(to.getId(), new CopyCommand(from.getId(), null, true, false)))
                .isInstanceOf(BusinessRuleException.class);
        service.copy(to.getId(), new CopyCommand(from.getId(), null, false, false));
        assertThat(created).hasSize(1);
    }

    @Test
    void refusesWhatCannotBeCopied() {
        refused(new CopyCommand(from.getId(), null, true, true), "no rates of their own");
        have(from, card(from, "A", TODAY.minusDays(100), null));
        refused(new CopyCommand(to.getId(), null, true, true), "two different");
        refused(new CopyCommand(from.getId(), TODAY.plusDays(1), true, true), "up to today");
        refused(new CopyCommand(null, null, true, true), "Choose the customer");
        refused(new CopyCommand(UUID.randomUUID(), null, true, true), "active business customers");
        from.setUseBusinessRates(false);
        refused(new CopyCommand(from.getId(), null, true, true), "company's rates");
        assertThat(service.preview(to.getId(), from.getId()).problem()).contains("company's rates");
        assertThat(created).isEmpty();
    }

    private void refused(CopyCommand c, String message) {
        assertThatThrownBy(() -> service.copy(to.getId(), c)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(message);
    }

    private void have(Customer c, TariffRateCard... list) {
        when(cards.findByCustomer(eq(COMPANY), eq(c.getId()), any(), eq(TariffStatus.ACTIVE))).thenReturn(List.of(list));
    }

    private TariffRateCard card(Customer c, String code, LocalDate start, LocalDate end) {
        return TariffRateCard.builder().customerId(c.getId()).code(code).name(code).fromZoneId(pune.getId()).effectiveFrom(start)
                .effectiveTo(end).status(TariffStatus.ACTIVE).build();
    }

    private Customer customer(String name, String code) {
        Customer c = Customer.builder().customerType(CustomerType.BUSINESS).companyName(name).customerCode(code).build();
        when(customers.findActiveBusinessCustomer(COMPANY, c.getId())).thenReturn(Optional.of(c));
        return c;
    }
}
