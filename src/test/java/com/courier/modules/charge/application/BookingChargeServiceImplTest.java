package com.courier.modules.charge.application;

import com.courier.modules.charge.application.BookingChargeService.Picked;
import com.courier.modules.charge.application.BookingChargeService.RateInput;
import com.courier.modules.charge.application.BookingChargeService.Resolved;
import com.courier.modules.charge.domain.BookingChargeCalc;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.charge.domain.BookingChargeRate;
import com.courier.modules.charge.domain.BookingChargeRateRepository;
import com.courier.modules.charge.domain.ShipmentBookingChargeRepository;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookingChargeServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();

    private final BookingChargeRateRepository rates = mock(BookingChargeRateRepository.class);
    private final List<BookingChargeRate> company = new ArrayList<>();
    private final List<BookingChargeRate> customer = new ArrayList<>();
    private final com.courier.modules.charge.domain.CustomerBookingSettingRepository settingRows =
            mock(com.courier.modules.charge.domain.CustomerBookingSettingRepository.class);
    private final List<com.courier.modules.charge.domain.CustomerBookingSetting> settingList = new ArrayList<>();
    private final CustomerPortalLookup customers = mock(CustomerPortalLookup.class);
    private BookingChargeServiceImpl service;

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private static BookingChargeRate rate(UUID customerId, BookingChargeCode code, BookingChargeCalc calc, String value,
                                          String min, boolean active) {
        BookingChargeRate r = BookingChargeRate.of(customerId, code);
        r.set(calc, d(value), min == null ? null : d(min), active);
        return r;
    }

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(rates.findCompanyRates(COMPANY)).thenReturn(company);
        when(rates.findCustomerRates(eq(COMPANY), eq(CUSTOMER))).thenReturn(customer);
        when(rates.save(any())).thenAnswer(i -> i.getArgument(0));
        when(settingRows.save(any())).thenAnswer(i -> i.getArgument(0));
        when(settingRows.findForCustomer(eq(COMPANY), eq(CUSTOMER))).thenReturn(settingList);
        service = new BookingChargeServiceImpl(rates, mock(ShipmentBookingChargeRepository.class), settingRows,
                customers, mock(AuditService.class), new com.fasterxml.jackson.databind.ObjectMapper());
        company.add(rate(null, BookingChargeCode.HANDLING, BookingChargeCalc.PER_KG, "5", "50", true));
        company.add(rate(null, BookingChargeCode.PICKUP, BookingChargeCalc.FIXED, "100", null, true));
        company.add(rate(null, BookingChargeCode.AWB, BookingChargeCalc.FIXED, "50", null, true));
        company.add(rate(null, BookingChargeCode.REVERSE_PICKUP, BookingChargeCalc.PERCENT_OF_FREIGHT, "10", "100", true));
        company.add(rate(null, BookingChargeCode.GREEN_TAX, BookingChargeCalc.FIXED, "20", null, false));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("each calculation, then the minimum: per kg rounds the weight up; % of freight; COD % or minimum")
    void amounts() {
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PER_KG, d("5"), d("50"), d("250"), d("12.2"), 1, null)).isEqualByComparingTo("65");
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PER_KG, d("5"), d("50"), d("250"), d("4"), 1, null)).isEqualByComparingTo("50");
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PER_PIECE, d("15"), null, null, null, 3, null)).isEqualByComparingTo("45");
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PERCENT_OF_FREIGHT, d("10"), d("100"), d("2500"), null, 1, null)).isEqualByComparingTo("250");
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PERCENT_OF_COD, d("2"), d("100"), null, null, 1, d("8000"))).isEqualByComparingTo("160");
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PERCENT_OF_COD, d("2"), d("100"), null, null, 1, d("1000"))).isEqualByComparingTo("100");
        assertThat(BookingChargeRate.amount(BookingChargeCalc.PERCENT_OF_COD, d("2"), d("100"), null, null, 1, null)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a company without a COD row keeps today's COD: 2% of the COD amount, at least 100")
    void codDefault() {
        Resolved r = service.resolve(null, null, null, null, d("250"), d("4"), 1, d("8000"), null);
        assertThat(r.codCharge()).isEqualByComparingTo("160");
        assertThat(r.othersTotal()).isEqualByComparingTo("0");
        assertThat(r.lines()).isEmpty();
    }

    @Test
    @DisplayName("the quote always lists the 8 booking charges (not set = inactive, 0, to type), the customer's override first")
    void quote() {
        customer.add(rate(CUSTOMER, BookingChargeCode.AWB, BookingChargeCalc.FIXED, "0", null, true));
        var lines = service.quote(CUSTOMER, null, null, d("250"), d("4"), 1, null, true, null).lines();
        assertThat(lines).extracting(BookingChargeService.QuoteLine::code).containsExactly(BookingChargeCode.HANDLING,
                BookingChargeCode.PICKUP, BookingChargeCode.DELIVERY, BookingChargeCode.AWB, BookingChargeCode.GREEN_TAX,
                BookingChargeCode.REVERSE_PICKUP, BookingChargeCode.REVERSE_PACKING, BookingChargeCode.COD, BookingChargeCode.OTHER);
        assertThat(lines.get(3).amount()).isEqualByComparingTo("0");
        assertThat(lines.get(3).customerRate()).isTrue();
        assertThat(lines.get(0).amount()).isEqualByComparingTo("50");
        assertThat(lines.get(0).active()).isTrue();
        assertThat(lines.get(2).active()).isFalse();             // Delivery: no row
        assertThat(lines.get(4).active()).isFalse();             // Green Tax: switched off
        assertThat(lines.get(4).amount()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("picked charges: amounts as calculated or as typed; COD only when picked and only on COD")
    void picked() {
        Resolved r = service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.HANDLING, null),
                new Picked(BookingChargeCode.PICKUP, d("80")), new Picked(BookingChargeCode.COD, d("1"))), d("250"), d("4"), 1, d("8000"), null);
        assertThat(r.othersTotal()).isEqualByComparingTo("130");
        assertThat(r.codCharge()).isEqualByComparingTo("160");
        assertThat(r.lines()).extracting(BookingChargeService.Line::amount).map(BigDecimal::toPlainString)
                .containsExactly("50.00", "80.00", "160.00");

        Resolved unticked = service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.PICKUP, null)), d("250"), d("4"), 1, d("8000"), null);
        assertThat(unticked.codCharge()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("an untyped charge not set in the master, one outside the 8, a repeat or COD-without-COD is refused; typed is kept")
    void refused() {
        assertThatThrownBy(() -> service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.GREEN_TAX, null)), d("1"), d("1"), 1, null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Type the amount for Green Tax");
        assertThatThrownBy(() -> service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.INSURANCE, d("10"))), d("1"), d("1"), 1, null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not active");
        Resolved typed = service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.GREEN_TAX, d("30")),
                new Picked(BookingChargeCode.DELIVERY, d("45.5"))), d("1"), d("1"), 1, null, null);
        assertThat(typed.othersTotal()).isEqualByComparingTo("75.5");
        assertThatThrownBy(() -> service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.AWB, null),
                new Picked(BookingChargeCode.AWB, null)), d("1"), d("1"), 1, null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("twice");
        assertThatThrownBy(() -> service.resolve(null, null, null, List.of(new Picked(BookingChargeCode.COD, null)), d("1"), d("1"), 1, null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Cash on Delivery");
    }

    @Test
    @DisplayName("COD must be a % of the COD amount, and nothing else may be")
    void codCalcRule() {
        assertThatThrownBy(() -> service.saveCompanyRate(BookingChargeCode.COD, new RateInput(BookingChargeCalc.FIXED, d("50"), null, true)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.saveCompanyRate(BookingChargeCode.AWB, new RateInput(BookingChargeCalc.PERCENT_OF_COD, d("2"), null, true)))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(service.saveCompanyRate(BookingChargeCode.COD, new RateInput(null, d("2.5"), d("120"), true)).calc())
                .isEqualTo(BookingChargeCalc.PERCENT_OF_COD);
    }

    private com.courier.modules.charge.domain.CustomerBookingSetting setting(UUID serviceTypeId) {
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, serviceTypeId, null);
        settingList.add(row);
        return row;
    }

    @Test
    @DisplayName("FOV is tiered: % up to the limit, the other % above it, at least the minimum; no rule = none (0.2%/100 applies)")
    void fovTiered() {
        var s = new BookingChargeService.Settings(null, null, d("0.2"), d("50000"), d("0.1"), d("100"), null, null, null, null);
        assertThat(BookingChargeServiceImpl.fovAmount(s, d("60000"))).isEqualByComparingTo("110");  // 100 + 10
        assertThat(BookingChargeServiceImpl.fovAmount(s, d("20000"))).isEqualByComparingTo("100");  // 40, minimum 100
        var flat = new BookingChargeService.Settings(null, null, d("2"), null, null, null, null, null, null, null);
        assertThat(BookingChargeServiceImpl.fovAmount(flat, d("1000"))).isEqualByComparingTo("20");
        assertThat(service.fov(CUSTOMER, null, null, d("60000"))).isNull();
    }

    @Test
    @DisplayName("Fuel: % of the total by default, or of freight only; none without a %")
    void fuel() {
        setting(null).setFuelPercent(d("20"));
        assertThat(service.fuel(CUSTOMER, null, null, d("1000"), d("2710"))).isEqualByComparingTo("542");
        settingList.get(0).setFuelOn("FREIGHT");
        assertThat(service.fuel(CUSTOMER, null, null, d("1000"), d("2710"))).isEqualByComparingTo("200");
        assertThat(service.fuel(null, null, null, d("1000"), d("2710"))).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("minimum chargeable weight: the service type's own, else All Modes; 0 there = no minimum; none for another customer")
    void minimumWeight() {
        UUID cargo = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        assertThat(service.minWeight(CUSTOMER, cargo, null)).isNull();
        setting(null).setMinChargeableWeight(d("5"));
        setting(cargo).setMinChargeableWeight(d("20"));
        setting(document).setMinChargeableWeight(d("0"));

        assertThat(service.minWeight(CUSTOMER, cargo, null)).isEqualByComparingTo("20");
        assertThat(service.minWeight(CUSTOMER, UUID.randomUUID(), null)).isEqualByComparingTo("5");
        assertThat(service.minWeight(CUSTOMER, null, null)).isEqualByComparingTo("5");
        assertThat(service.minWeight(CUSTOMER, document, null)).isNull();
        assertThat(service.minWeight(null, cargo, null)).isNull();
    }

    @Test
    @DisplayName("minimum chargeable weight: saved alone keeps the row, read back, and refused below 0 or above 10000 kg")
    void minimumWeightSaved() throws Exception {
        var alpha = business(CUSTOMER, "C1", "Alpha");
        when(customers.findActiveBusinessCustomer(COMPANY, CUSTOMER)).thenReturn(java.util.Optional.of(alpha));
        // As the web sends it.
        var in = new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue("{\"settings\":{\"minChargeableWeight\":10}}", BookingChargeService.ChargeRowInput.class);
        service.saveCustomerChargeRow(CUSTOMER, null, null, in);
        var saved = org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.CustomerBookingSetting.class);
        org.mockito.Mockito.verify(settingRows).save(saved.capture());
        assertThat(saved.getValue().isDeleted()).isFalse();
        assertThat(saved.getValue().getMinChargeableWeight()).isEqualByComparingTo("10");

        for (String bad : new String[]{"-1", "10001"}) {
            assertThatThrownBy(() -> BookingChargeServiceImpl.check(new BookingChargeService.Settings(null, null, null, null, null,
                    null, null, null, null, d(bad)))).isInstanceOf(BusinessRuleException.class).hasMessageContaining("minimum chargeable weight");
        }
    }

    @Test
    @DisplayName("a service type's own setting wins, field by field, over All Modes")
    void perServiceType() {
        UUID premium = UUID.randomUUID();
        var all = setting(null);
        all.setFuelPercent(d("10"));
        all.setFuelOn("TOTAL");
        all.setCftSurface(2700);
        all.setCftAir(5000);
        var own = setting(premium);
        own.setFuelPercent(d("20"));
        own.setCftAir(4500);
        var eff = service.effectiveSettings(CUSTOMER, premium, null);
        assertThat(eff.fuelPercent()).isEqualByComparingTo("20");
        assertThat(eff.cftSurface()).isEqualTo(2700);
        assertThat(eff.cftAir()).isEqualTo(4500);
        assertThat(service.cft(CUSTOMER, null, null, true)).isEqualTo(5000);
        assertThat(service.cft(CUSTOMER, UUID.randomUUID(), null, false)).isEqualTo(2700);
    }

    @Test
    @DisplayName("a charge overridden for one service type applies to that service type only")
    void chargePerServiceType() {
        UUID premium = UUID.randomUUID();
        customer.add(rate(CUSTOMER, BookingChargeCode.AWB, BookingChargeCalc.FIXED, "100", null, true));
        BookingChargeRate p = BookingChargeRate.of(CUSTOMER, premium, null, BookingChargeCode.AWB);
        p.set(BookingChargeCalc.FIXED, d("150"), null, true);
        customer.add(p);
        var picks = List.of(new Picked(BookingChargeCode.AWB, null));
        assertThat(service.resolve(CUSTOMER, premium, null, picks, d("1"), d("1"), 1, null, null).othersTotal()).isEqualByComparingTo("150");
        assertThat(service.resolve(CUSTOMER, UUID.randomUUID(), null, picks, d("1"), d("1"), 1, null, null).othersTotal()).isEqualByComparingTo("100");
        assertThat(service.resolve(null, premium, null, picks, d("1"), d("1"), 1, null, null).othersTotal()).isEqualByComparingTo("50");
    }

    @Test
    @DisplayName("COD slabs: the slab the COD amount falls in, the last one above them all; the COD minimum still applies")
    void codSlabs() {
        setting(null).setCodSlabs("[{\"from\":1,\"to\":100,\"percent\":10},{\"from\":100,\"to\":200,\"percent\":20},"
                + "{\"from\":200,\"to\":9999,\"percent\":30}]");
        company.add(rate(null, BookingChargeCode.COD, BookingChargeCalc.PERCENT_OF_COD, "2", "10", true));
        var cod = List.of(new Picked(BookingChargeCode.COD, null));
        assertThat(service.resolve(CUSTOMER, null, null, cod, d("1"), d("1"), 1, d("150"), null).codCharge()).isEqualByComparingTo("30");
        assertThat(service.resolve(CUSTOMER, null, null, cod, d("1"), d("1"), 1, d("50"), null).codCharge()).isEqualByComparingTo("10"); // 5, min 10
        assertThat(service.resolve(CUSTOMER, null, null, cod, d("1"), d("1"), 1, d("20000"), null).codCharge()).isEqualByComparingTo("6000");
        assertThat(service.resolve(null, null, null, cod, d("1"), d("1"), 1, d("150"), null).codCharge()).isEqualByComparingTo("10"); // 2% = 3, min 10
    }

    @Test
    @DisplayName("settings that cannot be applied are refused")
    void settingsChecked() {
        assertThatThrownBy(() -> BookingChargeServiceImpl.check(new BookingChargeService.Settings(d("120"), null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> BookingChargeServiceImpl.check(new BookingChargeService.Settings(null, null, null, null, null, d("100"), null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("FOV %");
        assertThatThrownBy(() -> BookingChargeServiceImpl.check(new BookingChargeService.Settings(null, null, null, null, null, null, 0, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("CFT");
        assertThatThrownBy(() -> BookingChargeServiceImpl.check(new BookingChargeService.Settings(null, null, null, null, null, null, null, null,
                List.of(new BookingChargeService.CodSlab(d("1"), d("200"), d("10")), new BookingChargeService.CodSlab(d("100"), d("300"), d("20"))), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("overlap");
    }

    @Test
    @DisplayName("credit booking: every charge with the customer's own active rate is added untouched by the clerk")
    void creditAddsCustomerCharges() {
        customer.add(rate(CUSTOMER, BookingChargeCode.REVERSE_PICKUP, BookingChargeCalc.FIXED, "300", null, true));
        customer.add(rate(CUSTOMER, BookingChargeCode.HANDLING, BookingChargeCalc.FIXED, "150", null, true));
        customer.add(rate(CUSTOMER, BookingChargeCode.GREEN_TAX, BookingChargeCalc.FIXED, "20", null, false));
        customer.add(rate(CUSTOMER, BookingChargeCode.TO_PAY, BookingChargeCalc.FIXED, "40", null, true));

        List<BookingChargeService.Picked> picks = service.withCustomerCharges(CUSTOMER, null, null,
                List.of(new BookingChargeService.Picked(BookingChargeCode.HANDLING, d("120"))), null, true);

        assertThat(picks).extracting(BookingChargeService.Picked::code)
                .containsExactlyInAnyOrder(BookingChargeCode.HANDLING, BookingChargeCode.REVERSE_PICKUP);
        assertThat(picks.stream().filter(p -> p.code() == BookingChargeCode.HANDLING).findFirst().orElseThrow().amount())
                .isEqualByComparingTo("120");   // the clerk's typed amount stays
        BookingChargeService.Resolved r = service.resolve(CUSTOMER, null, null, picks, d("1000"), d("10"), 1, null, null);
        assertThat(r.othersTotal()).isEqualByComparingTo("420");
    }

    @Test
    @DisplayName("reverse pick up and packing: only on a Reverse Shipment or the Reverse Pick Up service (owner, 2026-12-29)")
    void reverseChargesOnlyOnReversePickup() {
        customer.add(rate(CUSTOMER, BookingChargeCode.REVERSE_PICKUP, BookingChargeCalc.FIXED, "300", null, true));
        customer.add(rate(CUSTOMER, BookingChargeCode.REVERSE_PACKING, BookingChargeCalc.FIXED, "80", null, true));
        customer.add(rate(CUSTOMER, BookingChargeCode.HANDLING, BookingChargeCalc.FIXED, "150", null, true));

        assertThat(service.withCustomerCharges(CUSTOMER, null, null, List.of(), null, false)).extracting(BookingChargeService.Picked::code)
                .containsExactly(BookingChargeCode.HANDLING);
        // Sent by an older screen, or left on the booking from before: taken off.
        assertThat(service.withCustomerCharges(CUSTOMER, null, null, List.of(new BookingChargeService.Picked(BookingChargeCode.REVERSE_PICKUP, d("300"))),
                null, false)).extracting(BookingChargeService.Picked::code).containsExactly(BookingChargeCode.HANDLING);
        List<BookingChargeService.Picked> back = service.withCustomerCharges(CUSTOMER, null, null, List.of(), null, true);
        assertThat(service.resolve(CUSTOMER, null, null, back, d("1800"), d("5"), 1, null, null).othersTotal()).isEqualByComparingTo("530");

        // The booking screen is offered the same.
        assertThat(service.quote(CUSTOMER, null, null, d("1800"), d("5"), 1, null, false, null).lines()).extracting(BookingChargeService.QuoteLine::code)
                .doesNotContain(BookingChargeCode.REVERSE_PICKUP, BookingChargeCode.REVERSE_PACKING);
        assertThat(service.quote(CUSTOMER, null, null, d("1800"), d("5"), 1, null, true, null).lines()).extracting(BookingChargeService.QuoteLine::code)
                .contains(BookingChargeCode.REVERSE_PICKUP, BookingChargeCode.REVERSE_PACKING);
        assertThat(service.quote(null, null, null, d("1800"), d("5"), 1, null, false, null).lines()).extracting(BookingChargeService.QuoteLine::code)
                .contains(BookingChargeCode.REVERSE_PICKUP).doesNotContain(BookingChargeCode.REVERSE_PACKING);

        // The Reverse Pick Up service type is a reverse pickup by itself.
        com.courier.modules.master.domain.ServiceTypeRepository types = mock(com.courier.modules.master.domain.ServiceTypeRepository.class);
        com.courier.modules.master.domain.ServiceType rvsp = new com.courier.modules.master.domain.ServiceType();
        rvsp.setCode("RVSP");
        rvsp.setName("Reverse Pick Up");
        com.courier.modules.master.domain.ServiceType air = new com.courier.modules.master.domain.ServiceType();
        air.setCode("AIR");
        air.setName("Air");
        UUID rvspId = UUID.randomUUID();
        UUID airId = UUID.randomUUID();
        when(types.findByIdWithinCompany(rvspId, COMPANY)).thenReturn(java.util.Optional.of(rvsp));
        when(types.findByIdWithinCompany(airId, COMPANY)).thenReturn(java.util.Optional.of(air));
        service.setServiceTypes(types);
        assertThat(service.isReversePickup(false, rvspId)).isTrue();
        assertThat(service.isReversePickup(false, airId)).isFalse();
        assertThat(service.isReversePickup(true, airId)).isTrue();
    }

    @Test
    @DisplayName("credit booking: the customer's Appointment rate is added only when the clerk ticks it")
    void appointmentOnlyWhenTicked() {
        customer.add(rate(CUSTOMER, BookingChargeCode.APPOINTMENT, BookingChargeCalc.FIXED, "500", null, true));
        customer.add(rate(CUSTOMER, BookingChargeCode.HANDLING, BookingChargeCalc.FIXED, "150", null, true));

        assertThat(service.withCustomerCharges(CUSTOMER, null, null, List.of(), null, false)).extracting(BookingChargeService.Picked::code)
                .containsExactly(BookingChargeCode.HANDLING);
        assertThat(service.withCustomerCharges(CUSTOMER, null, null,
                List.of(new BookingChargeService.Picked(BookingChargeCode.APPOINTMENT, null)), null, false))
                .extracting(BookingChargeService.Picked::code)
                .containsExactlyInAnyOrder(BookingChargeCode.APPOINTMENT, BookingChargeCode.HANDLING);
    }

    @Test
    @DisplayName("credit booking from a screen without the Charges Master keeps its COD and adds the customer's charges")
    void creditWithoutPicksKeepsCod() {
        company.add(rate(null, BookingChargeCode.COD, BookingChargeCalc.PERCENT_OF_COD, "2", "100", true));
        customer.add(rate(CUSTOMER, BookingChargeCode.PICKUP, BookingChargeCalc.FIXED, "1500", null, true));

        assertThat(service.withCustomerCharges(CUSTOMER, null, null, null, d("5000"), false)).extracting(BookingChargeService.Picked::code)
                .containsExactlyInAnyOrder(BookingChargeCode.COD, BookingChargeCode.PICKUP);
        assertThat(service.withCustomerCharges(CUSTOMER, null, null, null, null, false)).extracting(BookingChargeService.Picked::code)
                .containsExactly(BookingChargeCode.PICKUP);
    }

    @Test
    @DisplayName("customer FOV rule: found for All Modes, none without one")
    void customerFov() {
        assertThat(service.hasCustomerFov(CUSTOMER, null, null)).isFalse();
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, null);
        row.setFovPercent(d("0.2"));
        settingList.add(row);
        assertThat(service.hasCustomerFov(CUSTOMER, UUID.randomUUID(), null)).isTrue();
        assertThat(service.hasCustomerFov(null, null, null)).isFalse();
    }

    private static com.courier.modules.customer.domain.Customer business(UUID id, String code, String name) {
        var c = mock(com.courier.modules.customer.domain.Customer.class);
        when(c.getId()).thenReturn(id);
        when(c.getCustomerCode()).thenReturn(code);
        when(c.displayName()).thenReturn(name);
        return c;
    }

    @Test
    @DisplayName("all customers in one table: All Modes always, a service type only when the customer has something of their own")
    void customerChargeRows() {
        UUID train = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var a = business(CUSTOMER, "C1", "Alpha");
        var b = business(other, "C2", "Beta");
        when(customers.activeBusinessCustomers(COMPANY)).thenReturn(List.of(a, b));
        BookingChargeRate pickup = BookingChargeRate.of(CUSTOMER, train, null, BookingChargeCode.PICKUP);
        pickup.set(BookingChargeCalc.FIXED, d("1500"), null, true);
        when(rates.findAllCustomerRates(COMPANY)).thenReturn(List.of(pickup));
        var fuel = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, null);
        fuel.setFuelPercent(d("20"));
        when(settingRows.findAllOfCompany(COMPANY)).thenReturn(List.of(fuel));

        var rows = service.customerChargeRows();

        assertThat(rows).extracting(BookingChargeService.ChargeRow::customerCode).containsExactly("C1", "C1", "C2");
        assertThat(rows.get(0).serviceTypeId()).isNull();
        assertThat(rows.get(0).settings().fuelPercent()).isEqualByComparingTo("20");
        assertThat(rows.get(0).charges()).isEmpty();
        assertThat(rows.get(1).serviceTypeId()).isEqualTo(train);
        assertThat(rows.get(1).settings()).isEqualTo(BookingChargeService.Settings.NONE);
        assertThat(rows.get(1).charges()).extracting(BookingChargeService.Rate::code).containsExactly(BookingChargeCode.PICKUP);
        assertThat(rows.get(2).settings()).isEqualTo(BookingChargeService.Settings.NONE);
    }

    @Test
    @DisplayName("saving a row: settings and charges together; a null charge is removed, one not sent is left alone")
    void saveCustomerChargeRow() {
        var alpha = business(CUSTOMER, "C1", "Alpha");
        when(customers.findActiveBusinessCustomer(COMPANY, CUSTOMER)).thenReturn(java.util.Optional.of(alpha));
        BookingChargeRate awb = rate(CUSTOMER, BookingChargeCode.AWB, BookingChargeCalc.FIXED, "50", null, true);
        BookingChargeRate handling = rate(CUSTOMER, BookingChargeCode.HANDLING, BookingChargeCalc.FIXED, "150", null, true);
        BookingChargeRate pickup = rate(CUSTOMER, BookingChargeCode.PICKUP, BookingChargeCalc.FIXED, "100", null, true);
        customer.addAll(List.of(awb, handling, pickup));
        var charges = new java.util.EnumMap<BookingChargeCode, RateInput>(BookingChargeCode.class);
        charges.put(BookingChargeCode.AWB, null);
        charges.put(BookingChargeCode.PICKUP, new RateInput(BookingChargeCalc.FIXED, d("1500"), null, true));
        var in = new BookingChargeService.Settings(d("10"), null, null, null, null, null, 2700, 5000, null, null);

        service.saveCustomerChargeRow(CUSTOMER, null, null, new BookingChargeService.ChargeRowInput(in, charges));

        assertThat(awb.isDeleted()).isTrue();
        assertThat(handling.isDeleted()).isFalse();
        assertThat(handling.getValue()).isEqualByComparingTo("150");
        assertThat(pickup.getValue()).isEqualByComparingTo("1500");
        var saved = org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.CustomerBookingSetting.class);
        org.mockito.Mockito.verify(settingRows).save(saved.capture());
        assertThat(saved.getValue().getFuelPercent()).isEqualByComparingTo("10");
        assertThat(saved.getValue().getFuelOn()).isEqualTo("TOTAL");
        assertThat(saved.getValue().getCftSurface()).isEqualTo(2700);
    }

    @Test
    @DisplayName("saving a row: emptied settings remove the row; nothing sent and a customer not active are refused")
    void saveCustomerChargeRowEdges() {
        var in = new BookingChargeService.ChargeRowInput(BookingChargeService.Settings.NONE, null);
        assertThatThrownBy(() -> service.saveCustomerChargeRow(CUSTOMER, null, null, in))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("active business customer");

        var alpha = business(CUSTOMER, "C1", "Alpha");
        when(customers.findActiveBusinessCustomer(COMPANY, CUSTOMER)).thenReturn(java.util.Optional.of(alpha));
        assertThatThrownBy(() -> service.saveCustomerChargeRow(CUSTOMER, null, null, new BookingChargeService.ChargeRowInput(null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Nothing to save");

        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, null);
        row.setFuelPercent(d("20"));
        settingList.add(row);
        service.saveCustomerChargeRow(CUSTOMER, null, null, in);
        assertThat(row.isDeleted()).isTrue();
    }

    private BookingChargeRate own(UUID serviceTypeId, UUID packageTypeId, BookingChargeCode code, String value) {
        BookingChargeRate r = BookingChargeRate.of(CUSTOMER, serviceTypeId, packageTypeId, code);
        r.set(BookingChargeCalc.FIXED, d(value), null, true);
        customer.add(r);
        return r;
    }

    private String awb(UUID serviceTypeId, UUID packageTypeId) {
        return service.quote(CUSTOMER, serviceTypeId, packageTypeId, d("250"), d("4"), 1, null, false, null).lines().stream()
                .filter(l -> l.code() == BookingChargeCode.AWB).findFirst().orElseThrow().amount().toPlainString();
    }

    @Test
    @DisplayName("V306: a charge comes from service + package type, else the service type, else the package type, else All Modes, else the company")
    void chargePerPackageType() {
        UUID air = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        UUID parcel = UUID.randomUUID();
        assertThat(awb(air, document)).isEqualTo("50.00");   // the company's
        own(null, null, BookingChargeCode.AWB, "40");
        assertThat(awb(air, document)).isEqualTo("40.00");
        own(null, document, BookingChargeCode.AWB, "30");
        assertThat(awb(air, document)).isEqualTo("30.00");
        assertThat(awb(air, parcel)).isEqualTo("40.00");
        own(air, null, BookingChargeCode.AWB, "20");
        assertThat(awb(air, document)).isEqualTo("20.00");
        assertThat(awb(UUID.randomUUID(), document)).isEqualTo("30.00");
        own(air, document, BookingChargeCode.AWB, "10");
        assertThat(awb(air, document)).isEqualTo("10.00");
        assertThat(awb(air, parcel)).isEqualTo("20.00");
        assertThat(awb(air, null)).isEqualTo("20.00");       // a booking without a package type

        // The clerk does not tick it: a credit booking takes it at the same amount.
        var picked = service.withCustomerCharges(CUSTOMER, air, document, List.of(), null, false);
        assertThat(service.resolve(CUSTOMER, air, document, picked, d("250"), d("4"), 1, null, null).othersTotal()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("V306: settings of several scopes are put together field by field; fuel and FOV each from one scope")
    void settingsPerPackageType() {
        UUID air = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        var all = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, null);
        all.setFuelPercent(d("10"));
        all.setFuelOn("TOTAL");
        all.setCftSurface(2700);
        all.setFovPercent(d("0.5"));
        all.setFovMin(d("100"));
        var papers = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, document);
        papers.setFovPercent(d("0"));
        papers.setMinChargeableWeight(d("2"));
        var airPapers = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, air, document);
        airPapers.setFuelPercent(d("25"));
        airPapers.setFuelOn("FREIGHT");
        settingList.addAll(List.of(airPapers, papers, all));

        var s = service.effectiveSettings(CUSTOMER, air, document);
        assertThat(s.fuelPercent()).isEqualByComparingTo("25");
        assertThat(s.fuelOn()).isEqualTo("FREIGHT");
        assertThat(s.fovPercent()).isEqualByComparingTo("0");
        assertThat(s.fovMin()).isNull();
        assertThat(s.minChargeableWeight()).isEqualByComparingTo("2");
        assertThat(s.cftSurface()).isEqualTo(2700);
        assertThat(service.effectiveSettings(CUSTOMER, air, UUID.randomUUID()).fuelPercent()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("V306: saving, resetting and listing one package type leaves the other rows alone")
    void savePerPackageType() {
        UUID air = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        var alpha = business(CUSTOMER, "C1", "Alpha");
        when(customers.findActiveBusinessCustomer(COMPANY, CUSTOMER)).thenReturn(java.util.Optional.of(alpha));
        when(customers.activeBusinessCustomers(COMPANY)).thenReturn(List.of(alpha));
        BookingChargeRate airAll = own(air, null, BookingChargeCode.AWB, "20");

        service.saveCustomerRate(CUSTOMER, air, document, BookingChargeCode.AWB, new RateInput(BookingChargeCalc.FIXED, d("10"), null, true));
        var saved = org.mockito.ArgumentCaptor.forClass(BookingChargeRate.class);
        org.mockito.Mockito.verify(rates).save(saved.capture());
        assertThat(saved.getValue()).isNotSameAs(airAll);
        assertThat(saved.getValue().getPackageTypeId()).isEqualTo(document);
        assertThat(airAll.getValue()).isEqualByComparingTo("20");
        customer.add(saved.getValue());

        // The setup screen: what applies without this package type's own value is the service type's.
        var row = service.customerRates(CUSTOMER, air, document).stream().filter(r -> r.code() == BookingChargeCode.AWB).findFirst().orElseThrow();
        assertThat(row.company().value()).isEqualByComparingTo("20");
        assertThat(row.override().value()).isEqualByComparingTo("10");

        when(rates.findAllCustomerRates(COMPANY)).thenReturn(customer);
        assertThat(service.customerChargeRows()).extracting(BookingChargeService.ChargeRow::packageTypeId).containsExactly(null, null, document);

        service.resetCustomerRate(CUSTOMER, air, document, BookingChargeCode.AWB);
        assertThat(saved.getValue().isDeleted()).isTrue();
        assertThat(airAll.isDeleted()).isFalse();
    }

    private com.courier.modules.customer.domain.Customer business(UUID id, String name) {
        var c = mock(com.courier.modules.customer.domain.Customer.class);
        when(c.displayName()).thenReturn(name);
        when(customers.findActiveBusinessCustomer(COMPANY, id)).thenReturn(java.util.Optional.of(c));
        return c;
    }

    @Test
    @DisplayName("charges copied to several customers; one with charges of their own only when replacing is confirmed")
    void copyToOthers() {
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        business(CUSTOMER, "Alpha");
        business(beta, "Beta");
        business(gamma, "Gamma");
        assertThatThrownBy(() -> service.copyCustomerCharges(CUSTOMER, List.of(beta), false)).hasMessageContaining("no charges");
        UUID air = UUID.randomUUID();
        customer.add(rate(CUSTOMER, BookingChargeCode.AWB, BookingChargeCalc.FIXED, "75", null, true));
        BookingChargeRate pickup = BookingChargeRate.of(CUSTOMER, air, null, BookingChargeCode.PICKUP);
        pickup.set(BookingChargeCalc.PER_KG, d("30"), d("300"), true);
        customer.add(pickup);
        customer.add(insurance(null, "0.5", "50000", "0.3", "200"));
        BookingChargeRate old = rate(gamma, BookingChargeCode.HANDLING, BookingChargeCalc.FIXED, "9", null, true);
        when(rates.findCustomerRates(COMPANY, gamma)).thenReturn(List.of(old));

        assertThatThrownBy(() -> service.copyCustomerCharges(CUSTOMER, List.of(), false)).hasMessageContaining("at least one");
        assertThatThrownBy(() -> service.copyCustomerCharges(CUSTOMER, List.of(beta, CUSTOMER), true)).hasMessageContaining("different");
        assertThatThrownBy(() -> service.copyCustomerCharges(CUSTOMER, List.of(beta, gamma), false))
                .hasMessage("Already have their own charges: Gamma. Confirm to replace them.");
        org.mockito.Mockito.verify(rates, org.mockito.Mockito.never()).saveAllAndFlush(any());

        assertThat(service.copyCustomerCharges(CUSTOMER, List.of(beta, gamma, beta), true)).isEqualTo(2);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Iterable<BookingChargeRate>> saved = org.mockito.ArgumentCaptor.forClass(Iterable.class);
        org.mockito.Mockito.verify(rates, org.mockito.Mockito.times(4)).saveAllAndFlush(saved.capture());
        assertThat(saved.getAllValues().get(3)).hasSize(3).allSatisfy(r -> assertThat(r.getCustomerId()).isEqualTo(gamma))
                .anySatisfy(r -> {
                    assertThat(r.getServiceTypeId()).isEqualTo(air);
                    assertThat(r.getValue()).isEqualByComparingTo("30");
                    assertThat(r.getMinAmount()).isEqualByComparingTo("300");
                })
                .anySatisfy(r -> {
                    assertThat(r.getCode()).isEqualTo(BookingChargeCode.INSURANCE);
                    assertThat(r.getValueLimit()).isEqualByComparingTo("50000");
                    assertThat(r.getPercentAbove()).isEqualByComparingTo("0.3");
                });
        assertThat(old.isDeleted()).isTrue();
    }

    // ---- insurance: % of the shipment value ------------------------------------------------------------------------

    private BookingChargeRate insurance(UUID serviceTypeId, String percent, String limit, String above, String min) {
        BookingChargeRate r = BookingChargeRate.of(CUSTOMER, serviceTypeId, null, BookingChargeCode.INSURANCE);
        r.set(BookingChargeCalc.PERCENT_OF_VALUE, d(percent), min == null ? null : d(min), limit == null ? null : d(limit),
                above == null ? null : d(above), true);
        return r;
    }

    private BigDecimal insuranceOn(UUID serviceTypeId, String value) {
        List<Picked> picks = service.withCustomerCharges(CUSTOMER, serviceTypeId, null, List.of(), null, false);
        return service.resolve(CUSTOMER, serviceTypeId, null, picks, d("100"), d("1"), 1, null, value == null ? null : d(value)).othersTotal();
    }

    @Test
    void insuranceIsAPercentOfTheValueWithALimitAPercentAboveAndAMinimum() {
        UUID air = UUID.randomUUID();
        customer.add(insurance(null, "0.5", "50000", "0.3", "200"));
        customer.add(insurance(air, "1", null, null, null));

        assertThat(insuranceOn(null, "60000")).isEqualByComparingTo("280");   // 250 + 30
        assertThat(insuranceOn(null, "50000")).isEqualByComparingTo("250");
        assertThat(insuranceOn(null, "10000")).isEqualByComparingTo("200");   // 50, min 200
        assertThat(insuranceOn(null, null)).isEqualByComparingTo("200");
        assertThat(insuranceOn(air, "60000")).isEqualByComparingTo("600");    // the service type's own rule, taken whole
        assertThat(insuranceOn(air, null)).isEqualByComparingTo("0");

        var line = service.quote(CUSTOMER, null, null, d("100"), d("1"), 1, null, false, d("60000")).lines().stream()
                .filter(l -> l.code() == BookingChargeCode.INSURANCE).findFirst().orElseThrow();
        assertThat(line.amount()).isEqualByComparingTo("280");
        assertThat(line.customerRate()).isTrue();
        assertThat(line.valueLimit()).isEqualByComparingTo("50000");
        assertThat(line.percentAbove()).isEqualByComparingTo("0.3");
        assertThat(service.fov(CUSTOMER, null, null, d("60000"))).isNull();   // FOV is a rule of its own
    }

    @Test
    void aPercentOfTheValueIsRefusedWhereItCannotApply() {
        BookingChargeRate awb = BookingChargeRate.of(CUSTOMER, BookingChargeCode.AWB);
        assertThatThrownBy(() -> awb.set(BookingChargeCalc.PERCENT_OF_VALUE, d("1"), null, true)).hasMessageContaining("Only Insurance");
        assertThatThrownBy(() -> awb.set(BookingChargeCalc.FIXED, d("1"), null, d("100"), null, true)).hasMessageContaining("value limit");
        assertThatThrownBy(() -> insurance(null, "101", null, null, null)).hasMessageContaining("100%");
        assertThatThrownBy(() -> insurance(null, "1", "100", "101", null)).hasMessageContaining("100%");
        assertThatThrownBy(() -> insurance(null, "1", null, "0.5", null)).hasMessageContaining("Set the value limit");
    }

    @Test
    @DisplayName("a document package type has no FOV, whatever the customer's settings say; fuel and a parcel's FOV stay")
    void documentHasNoFov() {
        UUID document = UUID.randomUUID();
        UUID parcel = UUID.randomUUID();
        var packageTypes = mock(com.courier.modules.master.domain.PackageTypeRepository.class);
        var papers = new com.courier.modules.master.domain.PackageType();
        papers.setDocumentType(true);
        when(packageTypes.findByIdWithinCompany(document, COMPANY)).thenReturn(java.util.Optional.of(papers));
        when(packageTypes.findByIdWithinCompany(parcel, COMPANY))
                .thenReturn(java.util.Optional.of(new com.courier.modules.master.domain.PackageType()));
        service.setPackageTypes(packageTypes);
        var all = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, null);
        all.setFuelPercent(d("10"));
        all.setFovPercent(d("0.5"));
        all.setFovMin(d("100"));
        var own = com.courier.modules.charge.domain.CustomerBookingSetting.of(CUSTOMER, null, document);
        own.setFovPercent(d("1"));
        settingList.addAll(List.of(all, own));

        assertThat(service.hasCustomerFov(CUSTOMER, null, document)).isFalse();
        assertThat(service.fov(CUSTOMER, null, document, d("50000"))).isEqualByComparingTo("0");
        assertThat(service.effectiveSettings(CUSTOMER, null, document).fovPercent()).isNull();
        assertThat(service.effectiveSettings(CUSTOMER, null, document).fuelPercent()).isEqualByComparingTo("10");
        assertThat(service.hasCustomerFov(CUSTOMER, null, parcel)).isTrue();
        assertThat(service.fov(CUSTOMER, null, parcel, d("50000"))).isEqualByComparingTo("250");
    }
}
