package com.courier.modules.districtfreight.application;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.customerpricing.application.CustomerRateStructureService;
import com.courier.modules.customerpricing.application.PricingZoneService;
import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.modules.districtfreight.domain.NetworkCoveragePort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.districtfreight.domain.ZoneTariffPort;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AllRateCalculatorServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();

    @Mock private ServiceTypeRepository serviceTypes;
    @Mock private PackageTypeRepository packageTypes;
    @Mock private PincodeCoverageLookupPort coverageLookup;
    @Mock private NetworkCoveragePort networkCoverage;
    @Mock private ZoneTariffPort zoneTariff;
    @Mock private PricingZoneService zoneService;
    @Mock private ZoneRateService zoneRateService;
    @Mock private CustomerRateStructureService rateStructure;
    @Mock private CompanySettingsService companySettings;
    @InjectMocks private AllRateCalculatorService service;

    private ServiceType cargo;
    private ServiceType air;
    private ServiceType premium;
    private PackageType parcel;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        cargo = service("CARGO", "Cargo", 1);
        air = service("AIR", "By Air", 2);
        premium = service("PREMIUM", "Premium", 3);
        when(serviceTypes.findAll(any(Specification.class))).thenReturn(List.of(premium, air, cargo));
        parcel = new PackageType();
        parcel.setId(UUID.randomUUID());
        parcel.setName("Non-document");
        when(packageTypes.findAll(any(Specification.class))).thenReturn(List.of(parcel));
        when(coverageLookup.findByPincode("560052")).thenReturn(Optional.of(new PincodeCoverageLookupPort.CoverageRef(
                UUID.randomUUID(), "560052", true, false, UUID.randomUUID(), "BLR", "Bangalore", true, "Bangalore", UUID.randomUUID())));
        CompanySettings settings = new CompanySettings();
        settings.setGstPercentage(new BigDecimal("18"));
        when(companySettings.get()).thenReturn(settings);
        when(networkCoverage.coverage(eq("560052"), any(), any())).thenReturn(Optional.empty());
        when(zoneService.resolve(any(), any(), any())).thenReturn(Optional.empty());
        when(zoneTariff.price(any(), any(), any(), any(), any(), anyInt(), any(), any(), any())).thenReturn(Optional.empty());
        when(rateStructure.quote(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(zoneTariff.priceReversePickup(any(), any(), any(), any(), any(), anyInt(), any(), any(), any())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("a customer's minimum chargeable weight for the service prices a lighter parcel; not without a customer")
    void customerMinimumWeight() {
        BookingChargeService charges = org.mockito.Mockito.mock(BookingChargeService.class);
        service.setBookingCharges(charges);
        when(charges.minWeight(CUSTOMER, air.getId(), parcel.getId())).thenReturn(new BigDecimal("10"));
        when(charges.resolve(any(), any(), any(), any(), any(), any(), anyInt(), any(), any())).thenReturn(
                new BookingChargeService.Resolved(BigDecimal.ZERO, BigDecimal.ZERO, List.of()));
        when(zoneTariff.price(any(), any(), eq(air.getId()), any(), any(), anyInt(), any(), any(), any()))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Card", "Fixed", new BigDecimal("100"), BigDecimal.ZERO, true)));

        assertThat(service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("2.3"), null, CUSTOMER, null))
                .rows().get(1).chargeableWeight()).isEqualByComparingTo("10");
        assertThat(service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("12"), null, CUSTOMER, null))
                .rows().get(1).chargeableWeight()).isEqualByComparingTo("12");
        assertThat(service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("2.3"), null, null, null))
                .rows().get(1).chargeableWeight()).isEqualByComparingTo("3");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("a customer's own charges (pick up, delivery, FOV, fuel) are added, on a reverse pickup too; none without a customer")
    void customerChargesAdded() {
        BookingChargeService charges = org.mockito.Mockito.mock(BookingChargeService.class);
        service.setBookingCharges(charges);
        when(zoneTariff.price(any(), any(), eq(air.getId()), any(), any(), anyInt(), any(), any(), any()))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-PUNE", "Fixed", new BigDecimal("1800"), BigDecimal.ZERO, true)));
        List<BookingChargeService.Picked> picked = List.of(new BookingChargeService.Picked(BookingChargeCode.PICKUP, null),
                new BookingChargeService.Picked(BookingChargeCode.DELIVERY, null));
        when(charges.withCustomerCharges(CUSTOMER, air.getId(), parcel.getId(), List.of(), null, true)).thenReturn(picked);
        when(charges.resolve(eq(CUSTOMER), eq(air.getId()), eq(parcel.getId()), eq(picked), any(), any(), eq(1), any(),
                eq(new BigDecimal("10000")))).thenReturn(
                new BookingChargeService.Resolved(BigDecimal.ZERO, new BigDecimal("150"), List.of(
                        new BookingChargeService.Line(BookingChargeCode.PICKUP, "Pick up Charges", new BigDecimal("50")),
                        new BookingChargeService.Line(BookingChargeCode.DELIVERY, "Delivery Charges", new BigDecimal("100")))));
        when(charges.fov(CUSTOMER, air.getId(), parcel.getId(), new BigDecimal("10000"))).thenReturn(new BigDecimal("50"));
        // Fuel comes last, on everything before it: 1800 + 150 + 50.
        when(charges.fuel(eq(CUSTOMER), eq(air.getId()), eq(parcel.getId()), any(), org.mockito.ArgumentMatchers.argThat(t -> t != null && t.compareTo(new BigDecimal("2000")) == 0)))
                .thenReturn(new BigDecimal("200"));

        var row = service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("5"), null, CUSTOMER,
                new BigDecimal("10000"), true)).rows().get(1);
        assertThat(row.customerCharges()).extracting(AllRateCalculatorService.ChargeAmount::name)
                .containsExactly("Pick up Charges", "Delivery Charges", "FOV", "Fuel Surcharge");
        assertThat(row.otherCharges()).isEqualByComparingTo("400");
        assertThat(row.gst()).isEqualByComparingTo("396");
        assertThat(row.total()).isEqualByComparingTo("2596");

        var cash = service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("5"), null, null, null)).rows().get(1);
        assertThat(cash.customerCharges()).isEmpty();
        assertThat(cash.otherCharges()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Reverse pickup: every rate source is asked for the way back")
    void reversePickupPricedTheOtherWay() {
        var durg = new PincodeCoverageLookupPort.CoverageRef(UUID.randomUUID(), "490006", true, false, UUID.randomUUID(), "DRG", "Durg",
                true, "Durg", UUID.randomUUID());
        when(coverageLookup.findByPincode("490006")).thenReturn(Optional.of(durg));
        when(zoneTariff.priceReversePickup(eq("490006"), eq("560052"), eq(air.getId()), any(), any(), anyInt(), any(), any(), eq(CUSTOMER)))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-PUNE", "Fixed", new BigDecimal("1800"), BigDecimal.ZERO, true)));

        var r = service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("5"), null, CUSTOMER, null, true));
        assertThat(r.rows().get(1).freight()).isEqualByComparingTo("1800");
        org.mockito.Mockito.verify(rateStructure).quote(eq(CUSTOMER), eq(air.getId()), eq("560052"), eq("490006"), any());
        org.mockito.Mockito.verify(zoneService, org.mockito.Mockito.atLeastOnce()).resolve(CUSTOMER, durg.districtId(), durg.cityId());

        var plain = service.calculate(new AllRateCalculatorService.Input("490006", "560052", new BigDecimal("5"), null, CUSTOMER, null));
        assertThat(plain.rows().get(1).error()).isNotNull();
    }

    @Test
    @DisplayName("every service gets a row, in display order: the structure first, Zone Tariff next, else why not")
    void everyServicePriced() {
        when(rateStructure.quote(eq(CUSTOMER), eq(cargo.getId()), eq("411001"), eq("560052"), any())).thenReturn(Optional.of(
                new CustomerRateStructureService.Quote(new BigDecimal("25"), new BigDecimal("20"), new BigDecimal("500"),
                        "Rate structure: West → Rest of India")));
        when(zoneTariff.price(eq("411001"), eq("560052"), eq(air.getId()), any(), any(), anyInt(), any(), any(), any()))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff PUNE_CASH: PUNE → REST_OF_INDIA",
                        "200 up to 1 kg", new BigDecimal("200"), new BigDecimal("20"))));
        when(networkCoverage.coverage("560052", premium.getId(), parcel.getId())).thenReturn(Optional.of(
                new NetworkCoveragePort.NetworkCoverageRef("Air", false, null, null)));

        var r = service.calculate(new AllRateCalculatorService.Input("411001", "560052", new BigDecimal("12"), null, CUSTOMER, null));

        assertThat(r.rows()).extracting(AllRateCalculatorService.Row::serviceTypeCode).containsExactly("CARGO", "AIR", "PREMIUM");
        var c = r.rows().get(0);
        assertThat(c.source()).isEqualTo("Customer rate structure");
        assertThat(c.freight()).isEqualByComparingTo("500");
        assertThat(c.gst()).isEqualByComparingTo("90");
        assertThat(c.total()).isEqualByComparingTo("590");
        var a = r.rows().get(1);
        assertThat(a.source()).isEqualTo("Zone Tariff");
        assertThat(a.total()).isEqualByComparingTo("259.60");
        assertThat(r.rows().get(2).error()).contains("Air service does not deliver to pincode 560052");
    }

    @Test
    @DisplayName("a refusal on one service is that row's error; the others still price")
    void refusalStaysOnItsRow() {
        when(rateStructure.quote(eq(CUSTOMER), eq(cargo.getId()), any(), any(), any()))
                .thenThrow(new BusinessRuleException("This customer's cargo rates have no row for shipments starting in CENTRAL."));
        var r = service.calculate(new AllRateCalculatorService.Input("482001", "560052", BigDecimal.ONE, null, CUSTOMER, null));
        assertThat(r.rows().get(0).error()).contains("CENTRAL");
        assertThat(r.rows().get(1).error()).isEqualTo("No rate for this route on this service.");
    }

    @Test
    @DisplayName("bad input is refused up front")
    void badInput() {
        assertThatThrownBy(() -> service.calculate(new AllRateCalculatorService.Input("41100", "560052", BigDecimal.ONE, null, null, null)))
                .hasMessageContaining("6-digit from pincode");
        assertThatThrownBy(() -> service.calculate(new AllRateCalculatorService.Input("411001", "560052", BigDecimal.ZERO, null, null, null)))
                .hasMessageContaining("weight");
    }

    private static ServiceType service(String code, String name, int order) {
        ServiceType s = new ServiceType();
        s.setId(UUID.randomUUID());
        s.setCode(code);
        s.setName(name);
        s.setDisplayOrder(order);
        return s;
    }

    @Test
    @DisplayName("the ODA rates' charge is one of the other charges, taxed, on the calculator too")
    void odaRates() {
        var oda = org.mockito.Mockito.mock(com.courier.modules.oda.application.OdaChargeService.class);
        service.setOdaCharges(oda);
        when(oda.charge(any())).thenReturn(Optional.of(new com.courier.modules.oda.application.OdaChargeService.OdaCharge(true, "560052", 60,
                new BigDecimal("300"), "60 km")));
        when(zoneTariff.price(any(), any(), eq(air.getId()), any(), any(), anyInt(), any(), any(), any()))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff", "Fixed", new BigDecimal("200"), new BigDecimal("20"))));
        var row = service.calculate(new AllRateCalculatorService.Input("411001", "560052", new BigDecimal("12"), null, null, null)).rows().get(1);
        assertThat(row.customerCharges()).extracting(AllRateCalculatorService.ChargeAmount::name).containsExactly("ODA Charge");
        assertThat(row.otherCharges()).isEqualByComparingTo("320");
        assertThat(row.gst()).isEqualByComparingTo("93.60");
        assertThat(row.total()).isEqualByComparingTo("613.60");
    }

    @Test
    @DisplayName("a document is priced without the customer zone card's FOV and ODA")
    void documentOnACustomerZone() {
        parcel.setDocumentType(true);
        when(coverageLookup.findByPincode("560052")).thenReturn(Optional.of(new PincodeCoverageLookupPort.CoverageRef(
                UUID.randomUUID(), "560052", true, true, UUID.randomUUID(), "BLR", "Bangalore", true, "Bangalore", UUID.randomUUID())));
        when(zoneService.resolve(eq(CUSTOMER), any(), any())).thenReturn(Optional.of(
                new com.courier.modules.customerpricing.application.PricingZoneView(null, "Acme", List.of(), true)));
        when(zoneRateService.calculate(any())).thenThrow(new BusinessRuleException("no slab"));

        service.calculate(new AllRateCalculatorService.Input("411001", "560052", BigDecimal.ONE, null, CUSTOMER, new BigDecimal("9000")));

        var asked = org.mockito.ArgumentCaptor.forClass(ZoneRateService.QuoteCommand.class);
        org.mockito.Mockito.verify(zoneRateService, org.mockito.Mockito.atLeastOnce()).calculate(asked.capture());
        assertThat(asked.getValue().declaredValue()).isNull();
        assertThat(asked.getValue().odaApplicable()).isFalse();
    }
}
