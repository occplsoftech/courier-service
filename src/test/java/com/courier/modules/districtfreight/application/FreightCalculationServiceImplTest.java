package com.courier.modules.districtfreight.application;

import com.courier.modules.customerpricing.application.PricingZoneService;
import com.courier.modules.customerpricing.application.PricingZoneView;
import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.courier.modules.districtfreight.domain.DistrictLevelFreight;
import com.courier.modules.districtfreight.domain.DistrictLevelFreightRepository;
import com.courier.modules.districtfreight.domain.NetworkCoveragePort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.districtfreight.domain.ZoneTariffPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Mirrors {@code DistrictLevelFreightServiceImplTest}'s own fixture shape — same
 *  ICHALKARANJI -&gt; PUNE lane the brief's own worked examples use. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FreightCalculationServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID DISTRICT = UUID.randomUUID();
    private static final UUID PINCODE = UUID.randomUUID();
    private static final String DESTINATION_PINCODE = "411001";

    @Mock private DistrictLevelFreightRepository repository;
    @Mock private BranchLookupPort branchLookup;
    @Mock private PincodeCoverageLookupPort coverageLookup;
    @Mock private PricingZoneService zoneService;
    @Mock private ZoneRateService zoneRateService;
    @Mock private ZoneTariffPort zoneTariff;

    private FreightCalculationServiceImpl service;

    private static final BranchLookupPort.BranchRef ACTIVE_BRANCH =
            new BranchLookupPort.BranchRef(BRANCH, "ICHALKARANJI", "Ichalkaranji", true);
    private static final PincodeCoverageLookupPort.CoverageRef SERVICEABLE_NON_ODA =
            new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, false,
                    DISTRICT, "PUNE", "Pune", true, "Pune", null);
    private static final PincodeCoverageLookupPort.CoverageRef SERVICEABLE_ODA =
            new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, true,
                    DISTRICT, "PUNE", "Pune", true, "Pune", null);

    @BeforeEach
    void setUp() {
        service = new FreightCalculationServiceImpl(repository, branchLookup, coverageLookup,
                zoneService, zoneRateService, zoneTariff);
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY))).thenReturn(Optional.of(ACTIVE_BRANCH));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private DistrictLevelFreight row() {
        DistrictLevelFreight f = new DistrictLevelFreight();
        f.setId(UUID.randomUUID());
        f.setBranchId(BRANCH);
        f.setDistrictId(DISTRICT);
        f.setRate1To15(new BigDecimal("10.00"));
        f.setRate16To50(new BigDecimal("8.50"));
        f.setRate51To100(new BigDecimal("8.00"));
        f.setRate101To1000(new BigDecimal("7.50"));
        f.setRate1001To1500(new BigDecimal("6.00"));
        f.setRate1501To2000(new BigDecimal("6.00"));
        f.setOdaApplicable(true);
        f.setOdaCharge(new BigDecimal("250.00"));
        f.setStatus(DistrictFreightStatus.ACTIVE);
        return f;
    }

    @Test
    @DisplayName("ICHALKARANJI -> PUNE, 20 KG -> the 16-50 KG slab's rate, base freight 170.00 before ODA")
    void workedExample20Kg() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.weightSlabLabel()).isEqualTo("16-50 KG");
        assertThat(result.ratePerKg()).isEqualByComparingTo("8.50");
        assertThat(result.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(result.odaApplicable()).isFalse();
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(result.totalFreight()).isEqualByComparingTo("170.00");
    }

    @Test
    @DisplayName("a chosen destination Area routes through findByPincodeAndArea instead of "
            + "the pincode's legacy single area — resolves District/ODA off that exact link")
    void destinationAreaRoutesThroughAreaSpecificCoverageLookup() {
        UUID areaId = UUID.randomUUID();
        when(coverageLookup.findByPincodeAndArea(DESTINATION_PINCODE, areaId))
                .thenReturn(Optional.of(SERVICEABLE_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, areaId, new BigDecimal("20"));

        assertThat(result.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(result.odaApplicable()).isTrue();
        verify(coverageLookup, never()).findByPincode(any());
    }

    @Test
    @DisplayName("ICHALKARANJI -> PUNE, 60 KG -> the 51-100 KG slab's rate, base freight 480.00")
    void workedExample60Kg() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("60"));

        assertThat(result.weightSlabLabel()).isEqualTo("51-100 KG");
        assertThat(result.baseFreight()).isEqualByComparingTo("480.00");
    }

    @ParameterizedTest(name = "{0} KG matches slab {1} at rate {2}")
    @DisplayName("every slab boundary from 1 to 2000 KG matches its own slab, never a progressive split")
    @CsvSource({
            "1, 1-15 KG, 10.00",
            "15, 1-15 KG, 10.00",
            "16, 16-50 KG, 8.50",
            "50, 16-50 KG, 8.50",
            "51, 51-100 KG, 8.00",
            "100, 51-100 KG, 8.00",
            "101, 101-1000 KG, 7.50",
            "1000, 101-1000 KG, 7.50",
            "1001, 1001-1500 KG, 6.00",
            "2000, 1501-2000 KG, 6.00"
    })
    void everyBoundaryWeightMatchesOneSlab(String weight, String slabLabel, String ratePerKg) {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal(weight));

        assertThat(result.weightSlabLabel()).isEqualTo(slabLabel);
        assertThat(result.ratePerKg()).isEqualByComparingTo(ratePerKg);
        assertThat(result.baseFreight())
                .isEqualByComparingTo(new BigDecimal(weight).multiply(new BigDecimal(ratePerKg)));
    }

    @Test
    @DisplayName("2001 KG (past the configured maximum) is rejected, not floored to the highest slab")
    void aboveMaximumWeightRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("2001")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside the configured");
    }

    @Test
    @DisplayName("zero weight is rejected before any lookup runs")
    void zeroWeightRejected() {
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, BigDecimal.ZERO))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
    }

    @Test
    @DisplayName("negative weight is rejected before any lookup runs")
    void negativeWeightRejected() {
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("-5")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
    }

    @Test
    @DisplayName("the booking's service network decides: refused where it does not deliver, its own ODA flag otherwise")
    void networkCoverageDecides() {
        NetworkCoveragePort network = org.mockito.Mockito.mock(NetworkCoveragePort.class);
        service.setNetworkCoverage(network);
        com.courier.modules.master.application.PincodeDemandLog demand =
                org.mockito.Mockito.mock(com.courier.modules.master.application.PincodeDemandLog.class);
        service.setDemand(demand);
        UUID serviceType = UUID.randomUUID();
        UUID packageType = UUID.randomUUID();
        FreightCalculationService.TariffInput tariff = new FreightCalculationService.TariffInput(serviceType, packageType, 1, null);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));

        when(network.coverage(DESTINATION_PINCODE, serviceType, packageType))
                .thenReturn(Optional.of(new NetworkCoveragePort.NetworkCoverageRef("Air", false, null, null)));
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), null, null, tariff))
                .hasMessageContaining("Air service does not deliver to pincode " + DESTINATION_PINCODE);
        org.mockito.Mockito.verify(demand).missed(DESTINATION_PINCODE, null,
                com.courier.modules.master.domain.ServiceNetwork.AIR, null, BRANCH);

        // the pincode itself is not ODA, but the surface network reaches it as ODA
        when(network.coverage(DESTINATION_PINCODE, serviceType, packageType))
                .thenReturn(Optional.of(new NetworkCoveragePort.NetworkCoverageRef("Surface", true, true, 96)));
        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), null, null, tariff);
        assertThat(result.odaApplicable()).isTrue();
        assertThat(result.odaCharge()).isEqualByComparingTo("250.00");
        assertThat(result.tatHours()).isEqualTo(96);
    }

    @Test
    @DisplayName("an ODA destination adds the row's own configured ODA charge, never a hardcoded 250")
    void odaDestinationAddsConfiguredCharge() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        DistrictLevelFreight configured = row();
        configured.setOdaCharge(new BigDecimal("375.50"));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(configured));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isTrue();
        assertThat(result.odaCharge()).isEqualByComparingTo("375.50");
        assertThat(result.totalFreight()).isEqualByComparingTo(result.baseFreight().add(new BigDecimal("375.50")));
    }

    @Test
    @DisplayName("a non-ODA destination adds no ODA charge even though the row allows ODA")
    void nonOdaDestinationAddsNoCharge() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isFalse();
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(result.totalFreight()).isEqualByComparingTo(result.baseFreight());
    }

    @Test
    @DisplayName("the row's own odaApplicable=false wins even when the destination itself is ODA")
    void rowOdaDisabledWinsOverDestinationOda() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        DistrictLevelFreight configured = row();
        configured.setOdaApplicable(false);
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(configured));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isFalse();
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("no District Level Freight configuration for this From Station + District is a clear, blocking error")
    void missingConfigurationRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No District Level Freight configuration exists");
    }

    @Test
    @DisplayName("an INACTIVE configuration row is treated the same as no configuration at all")
    void inactiveConfigurationRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        DistrictLevelFreight inactive = row();
        inactive.setStatus(DistrictFreightStatus.INACTIVE);
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No District Level Freight configuration exists");
    }

    @Test
    @DisplayName("a pincode not on file / with no resolvable district is a clear, blocking error")
    void unresolvableDestinationRejected() {
        com.courier.modules.master.application.PincodeDemandLog demand =
                org.mockito.Mockito.mock(com.courier.modules.master.application.PincodeDemandLog.class);
        service.setDemand(demand);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not on file");
        org.mockito.Mockito.verify(demand).missed(DESTINATION_PINCODE, null, null, null, BRANCH);
    }

    @Test
    @DisplayName("a not-serviceable pincode is rejected even though it resolves to a district")
    void notServiceableDestinationRejected() {
        PincodeCoverageLookupPort.CoverageRef notServiceable =
                new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, false, false,
                        DISTRICT, "PUNE", "Pune", true, "Pune", null);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(notServiceable));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not serviceable");
    }

    @Test
    @DisplayName("the pincode's own coverage record picks a single correct district even when other "
            + "pincodes/areas exist in the same city, since the lookup is keyed by the exact pincode")
    void correctDistrictSelectedFromCoverage() {
        UUID otherDistrict = UUID.randomUUID();
        PincodeCoverageLookupPort.CoverageRef thisPincode =
                new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, false,
                        DISTRICT, "PUNE", "Pune", true, "Pune", null);
        // A different pincode elsewhere resolving to a different district must never be consulted —
        // findByPincode is only ever stubbed for DESTINATION_PINCODE, so any lookup by another code
        // would return an unstubbed (empty) result and fail this test with a different exception.
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(thisPincode));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, otherDistrict))
                .thenReturn(Optional.empty());

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.districtId()).isEqualTo(DISTRICT);
        assertThat(result.districtCode()).isEqualTo("PUNE");
    }

    @Test
    @DisplayName("an inactive booking branch is refused as a From Station")
    void inactiveBranchRejected() {
        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY)))
                .thenReturn(Optional.of(new BranchLookupPort.BranchRef(BRANCH, "ICHALKARANJI", "Ichalkaranji", false)));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("inactive");
    }

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID CITY = UUID.randomUUID();

    private PincodeCoverageLookupPort.CoverageRef withCity() {
        return new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, true,
                DISTRICT, "PUNE", "Pune", true, "Pune", CITY);
    }

    @Test
    @DisplayName("a business customer whose zone covers the destination is priced from the zone rate card, not District Level Freight")
    void customerZonePricesFreight() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                new BigDecimal("50.00"), new BigDecimal("30.00"), new BigDecimal("10.00"), new BigDecimal("80.00"),
                new BigDecimal("12.00"), new BigDecimal("5.00"), new BigDecimal("307.00")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, new BigDecimal("1000"));

        assertThat(r.customerZoneName()).isEqualTo("Zone A");
        assertThat(r.ratePerKg()).isEqualByComparingTo("6.00");
        assertThat(r.baseFreight()).isEqualByComparingTo("120.00");
        assertThat(r.odaCharge()).isEqualByComparingTo("80.00");
        assertThat(r.customerExtraCharges()).isEqualByComparingTo("107.00");
        verify(repository, never()).findByCompanyIdAndBranchIdAndDistrictId(any(), any(), any());
    }

    @Test
    @DisplayName("the booking's package count is sent to the customer's zone card (a per-package card prices by it)")
    void customerZoneGetsThePackageCount() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("18.75"), new BigDecimal("375.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("375.00"), false, BigDecimal.ZERO, false, false, new BigDecimal("125"), 3));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, new BigDecimal("1000"), new FreightCalculationService.TariffInput(null, null, 3, null));

        var cap = org.mockito.ArgumentCaptor.forClass(ZoneRateService.QuoteCommand.class);
        verify(zoneRateService).calculate(cap.capture());
        assertThat(cap.getValue().packages()).isEqualTo(3);
        assertThat(r.baseFreight()).isEqualByComparingTo("375.00");
    }

    @Test
    @DisplayName("a business customer with no zone for the destination falls back to District Level Freight")
    void customerWithoutZoneFallsBack() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.empty());
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null);

        assertThat(r.customerZoneName()).isNull();
        assertThat(r.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(r.customerExtraCharges()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("an ordinary booking never consults customer zones")
    void ordinaryBookingSkipsZones() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        org.mockito.Mockito.verifyNoInteractions(zoneService, zoneRateService);
    }

    // ------------------------------------------------------------- zone tariff

    private static final UUID SERVICE = UUID.randomUUID();
    private static final UUID PACKAGE = UUID.randomUUID();
    private static final FreightCalculationService.TariffInput TARIFF_INPUT =
            new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 2, java.time.LocalDate.of(2025, 6, 1));

    @Test
    @DisplayName("a zone tariff covering the branch's pincode prices the freight; its charges become required Other Charges")
    void zoneTariffPrices() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("416115"));
        when(zoneTariff.price("416115", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("2.3"), 2, null,
                java.time.LocalDate.of(2025, 6, 1), null))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff PUNE_CASH: PUNE → CENTRAL",
                        "200 up to 1 kg + 2 × 200 per extra kg", new BigDecimal("600"), new BigDecimal("80"))));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("2.3"),
                null, null, TARIFF_INPUT);

        assertThat(result.baseFreight()).isEqualByComparingTo("600.00");
        assertThat(result.totalFreight()).isEqualByComparingTo("600.00");
        assertThat(result.customerExtraCharges()).isEqualByComparingTo("80.00");
        assertThat(result.customerZoneName()).isEqualTo("Zone tariff PUNE_CASH: PUNE → CENTRAL");
        assertThat(result.weightSlabLabel()).isEqualTo("200 up to 1 kg + 2 × 200 per extra kg");
        assertThat(result.ratePerKg()).isEqualByComparingTo("260.87");
        assertThat(result.matchedFreightId()).isNull();
    }

    @Test
    @DisplayName("no zone tariff for the branch (or no service/package type given): District Level Freight as before")
    void zoneTariffNotApplicable() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("416115"));
        when(zoneTariff.price(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThat(service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), null, null, TARIFF_INPUT)
                .baseFreight()).isEqualByComparingTo("170.00");
        assertThat(service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"))
                .baseFreight()).isEqualByComparingTo("170.00");
        org.mockito.Mockito.verify(zoneTariff, org.mockito.Mockito.times(1))
                .price(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("credit client: priced from the sender pincode, not the booking branch's (a Pune card booked at Latur)")
    void customerPricedFromSenderPincode() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(zoneTariff.price("412303", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-OCCPL0054-PUNE: PUNE → X_MAHARASHTRA",
                        "23 up to 1 kg + 4 × 23 per extra kg", new BigDecimal("115"), BigDecimal.ZERO)));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, " 412303 "));

        assertThat(result.baseFreight()).isEqualByComparingTo("115.00");
    }

    @Test
    @DisplayName("credit client whose card does not cover the sender's region: priced from the booking branch's pincode")
    void customerFallsBackToBranchWhenSenderNotCovered() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price("412303", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.empty());
        when(zoneTariff.price("411030", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("x", "y", new BigDecimal("115"), BigDecimal.ZERO)));

        assertThat(service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, "412303")).baseFreight())
                .isEqualByComparingTo("115.00");
    }

    @Test
    @DisplayName("credit client: a card that applies at the sender but has no rate for the lane is the answer; no fallback to the branch")
    void customerRefusalAtSenderIsTheAnswer() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price("400059", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenThrow(new BusinessRuleException("Rate card CUST-OCCPL0011-MAHARASH has no SRF NON-DOC rate to zone VIDHARBHA."));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("5"), CUSTOMER, null, new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, "400059")))
                .hasMessageContaining("no SRF NON-DOC rate to zone VIDHARBHA");
        org.mockito.Mockito.verify(zoneTariff, org.mockito.Mockito.never())
                .price(org.mockito.ArgumentMatchers.eq("411030"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("credit client without a usable sender pincode: priced from the booking branch's pincode")
    void customerWithoutSenderPincodeUsesBranch() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price("411030", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("x", "y", new BigDecimal("115"), BigDecimal.ZERO)));

        assertThat(service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, "4123")).baseFreight())
                .isEqualByComparingTo("115.00");
    }

    // ------------------------------------------------------------- booking without a rate (V302)

    private void bookingWithoutRate(boolean allowed) {
        var settings = org.mockito.Mockito.mock(com.courier.modules.company.application.CompanySettingsService.class);
        when(settings.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .allowBookingWithoutRate(allowed).build());
        service.setCompanySettings(settings);
    }

    @Test
    @DisplayName("no rate: rate pending for a business customer when the company allows it; refused when off, and always for cash")
    void noRateIsPendingOnlyWhenAllowed() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.empty());
        BigDecimal kg = new BigDecimal("5");

        bookingWithoutRate(false);
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, kg, CUSTOMER, null))
                .isInstanceOf(com.courier.shared.exception.RateNotFoundException.class);

        bookingWithoutRate(true);
        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, kg, CUSTOMER, null);
        assertThat(r.ratePending()).isTrue();
        assertThat(r.ratePendingReason()).contains("No District Level Freight configuration");
        assertThat(r.totalFreight()).isEqualByComparingTo("0");
        assertThat(r.destinationCityName()).isEqualTo("Pune");
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, kg))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("no rate: a service that does not deliver to the pincode is still refused, never rate pending")
    void undeliverableIsNeverPending() {
        bookingWithoutRate(true);
        NetworkCoveragePort coverage = org.mockito.Mockito.mock(NetworkCoveragePort.class);
        service.setNetworkCoverage(coverage);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(coverage.coverage(any(), any(), any())).thenReturn(Optional.of(
                new NetworkCoveragePort.NetworkCoverageRef("Air", false, null, null)));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("does not deliver");
    }

    @Test
    @DisplayName("no rate: the customer's zone without a rate is rate pending; a customer with a rate is priced as before")
    void customerZoneWithoutARate() {
        bookingWithoutRate(true);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(zoneTariff.price(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new com.courier.shared.exception.RateNotFoundException("Rate card A has no rate."));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        var in = new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null);
        assertThat(service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null, in)
                .ratePendingReason()).isEqualTo("Rate card A has no rate.");

        org.mockito.Mockito.reset(zoneTariff);
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));
        assertThat(service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null).ratePending()).isFalse();
    }

    // ------------------------------------------------------------- default rate (V276)

    @Test
    @DisplayName("default rate: a credit customer priced from their own imported rate structure is not marked")
    void ownRateStructureIsNotDefaultRate() {
        var structure = org.mockito.Mockito.mock(
                com.courier.modules.customerpricing.application.CustomerRateStructureService.class);
        service.setRateStructure(structure);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(structure.quote(CUSTOMER, SERVICE, "411030", DESTINATION_PINCODE, new BigDecimal("5")))
                .thenReturn(Optional.of(new com.courier.modules.customerpricing.application.CustomerRateStructureService.Quote(
                        new BigDecimal("20.00"), new BigDecimal("5"), new BigDecimal("100.00"), "Rate structure")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null));

        assertThat(r.baseFreight()).isEqualByComparingTo("100.00");
        assertThat(r.defaultRate()).isFalse();
        verify(zoneTariff, never()).price(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("default rate: a credit customer priced from their own zone rates is not marked")
    void ownZoneRateIsNotDefaultRate() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("120.00")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null, TARIFF_INPUT);

        assertThat(r.customerZoneName()).isEqualTo("Zone A");
        assertThat(r.defaultRate()).isFalse();
    }

    @Test
    @DisplayName("default rate: a credit customer with no rate of their own, priced from the company's zone tariff card, is marked")
    void companyZoneTariffIsDefaultRateForCustomer() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.empty());
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price("411030", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff PUNE_CASH", "y", new BigDecimal("115"),
                        BigDecimal.ZERO)));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null));

        assertThat(r.baseFreight()).isEqualByComparingTo("115.00");
        assertThat(r.defaultRate()).isTrue();
    }

    @Test
    @DisplayName("default rate: a credit customer priced from their own zone tariff card (V183) is not marked")
    void customerOwnTariffCardIsNotDefaultRate() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.empty());
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price("411030", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-OCCPL0054-PUNE", "y",
                        new BigDecimal("115"), BigDecimal.ZERO, true)));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null));

        assertThat(r.baseFreight()).isEqualByComparingTo("115.00");
        assertThat(r.defaultRate()).isFalse();
    }

    @Test
    @DisplayName("default rate: a credit customer with no rate of their own, priced from District Level Freight, is marked")
    void districtLevelFreightIsDefaultRateForCustomer() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.empty());
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null, TARIFF_INPUT);

        assertThat(r.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(r.defaultRate()).isTrue();
        assertThat(r.withTatHours(48).defaultRate()).isTrue();
    }

    @Test
    @DisplayName("default rate: a cash booking (no customer) is never marked, priced from the zone tariff or District Level Freight")
    void cashBookingIsNeverDefaultRate() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("416115"));
        when(zoneTariff.price("416115", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("2.3"), 2, null,
                java.time.LocalDate.of(2025, 6, 1), null))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff PUNE_CASH", "y", new BigDecimal("600"),
                        BigDecimal.ZERO)));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));

        FreightCalculationResult tariffPriced = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("2.3"),
                null, null, TARIFF_INPUT);
        FreightCalculationResult dlfPriced = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(tariffPriced.baseFreight()).isEqualByComparingTo("600.00");
        assertThat(tariffPriced.defaultRate()).isFalse();
        assertThat(dlfPriced.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(dlfPriced.defaultRate()).isFalse();
    }

    @Test
    @DisplayName("credit client: their own card at the booking branch wins over the company's cash card at the sender")
    void customerOwnCardBeatsCashCardAtSender() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.price("411030", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-OCCPL0054-PUNE", "y",
                        new BigDecimal("115"), BigDecimal.ZERO, true)));
        org.mockito.Mockito.lenient().when(zoneTariff.price("400069", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff MUMBAI_WEST_CASH", "y",
                        new BigDecimal("310"), BigDecimal.ZERO)));
        when(zoneTariff.hasCustomerCard("400069", null, CUSTOMER)).thenReturn(false);
        when(zoneTariff.hasCustomerCard("411030", null, CUSTOMER)).thenReturn(true);
        FreightCalculationService.TariffInput fromMumbai = new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, "400069");

        FreightCalculationResult own = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null, fromMumbai);
        assertThat(own.baseFreight()).isEqualByComparingTo("115.00");
        assertThat(own.defaultRate()).isFalse();

        // No card of their own anywhere: the sender's cash card, as the default rate.
        when(zoneTariff.hasCustomerCard("411030", null, CUSTOMER)).thenReturn(false);
        FreightCalculationResult cash = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null, fromMumbai);
        assertThat(cash.baseFreight()).isEqualByComparingTo("310.00");
        assertThat(cash.defaultRate()).isTrue();
    }

    @Test
    @DisplayName("reverse pickup their card prices backwards: priced from the sender, not from the booking branch's local lane")
    void reversePickupStaysWithTheSender() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.hasCustomerCard("490006", null, CUSTOMER)).thenReturn(false);
        when(zoneTariff.hasCustomerCard("411030", null, CUSTOMER)).thenReturn(true);
        when(zoneTariff.hasReverseCard("490006", DESTINATION_PINCODE, null, CUSTOMER)).thenReturn(true);
        when(zoneTariff.price("490006", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-PUNE", "y", new BigDecimal("1800"),
                        BigDecimal.ZERO, true)));

        FreightCalculationResult back = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), CUSTOMER, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, "490006"));
        assertThat(back.baseFreight()).isEqualByComparingTo("1800.00");
        assertThat(back.defaultRate()).isFalse();
    }

    private static final PincodeCoverageLookupPort.CoverageRef DURG = new PincodeCoverageLookupPort.CoverageRef(UUID.randomUUID(),
            "490006", true, false, UUID.randomUUID(), "DRG", "Durg", true, "Durg", UUID.randomUUID());

    private FreightCalculationResult reverseFromDurg(UUID customer) {
        return service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"), customer, null,
                new FreightCalculationService.TariffInput(SERVICE, PACKAGE, 1, null, "490006", true));
    }

    @Test
    @DisplayName("Reverse Shipment: asks the tariff for the way back, for a customer with or without a card of their own")
    void reverseShipmentOnTheTariff() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(coverageLookup.findByPincode("490006")).thenReturn(Optional.of(DURG));
        when(branchLookup.findPostalCode(BRANCH, COMPANY)).thenReturn(Optional.of("411030"));
        when(zoneTariff.priceReversePickup("490006", DESTINATION_PINCODE, SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff PUNE_CASH", "y", new BigDecimal("550"), BigDecimal.ZERO)));

        FreightCalculationResult back = reverseFromDurg(CUSTOMER);
        assertThat(back.baseFreight()).isEqualByComparingTo("550.00");
        assertThat(back.defaultRate()).isTrue();
        assertThat(back.destinationPincode()).isEqualTo(DESTINATION_PINCODE);

        // Only the booking branch is where their card starts, as on the way out: that card, backwards.
        when(zoneTariff.hasReverseCard("490006", "411030", null, CUSTOMER)).thenReturn(true);
        when(zoneTariff.priceReversePickup("490006", "411030", SERVICE, PACKAGE, new BigDecimal("5"), 1, null, null, CUSTOMER))
                .thenReturn(Optional.of(new ZoneTariffPort.TariffPrice("Zone tariff CUST-PUNE", "y", new BigDecimal("1800"), BigDecimal.ZERO, true)));
        assertThat(reverseFromDurg(CUSTOMER).baseFreight()).isEqualByComparingTo("1800.00");
    }

    @Test
    @DisplayName("Reverse Shipment: the customer's rate structure and pricing zone are read for the pickup place")
    void reverseShipmentOnTheCustomersOtherRates() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(coverageLookup.findByPincode("490006")).thenReturn(Optional.of(DURG));
        var structure = org.mockito.Mockito.mock(com.courier.modules.customerpricing.application.CustomerRateStructureService.class);
        service.setRateStructure(structure);
        when(structure.quote(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        reverseOrRefused();
        verify(structure).quote(CUSTOMER, SERVICE, DESTINATION_PINCODE, "490006", new BigDecimal("5"));
        verify(zoneService).resolve(CUSTOMER, DURG.districtId(), DURG.cityId());
        verify(repository).findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DURG.districtId());
    }

    private void reverseOrRefused() {
        try {
            reverseFromDurg(CUSTOMER);
        } catch (BusinessRuleException noRate) {
            assertThat(noRate.getMessage()).contains("Durg");
        }
    }

    @Test
    @DisplayName("ODA rates by distance and weight set the ODA charge; the reverse flag and pickup pincode are passed on")
    void odaRates() {
        var oda = org.mockito.Mockito.mock(com.courier.modules.oda.application.OdaChargeService.class);
        service.setOdaCharges(oda);
        UUID serviceType = UUID.randomUUID();
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));
        when(oda.charge(any())).thenReturn(Optional.of(new com.courier.modules.oda.application.OdaChargeService.OdaCharge(true, DESTINATION_PINCODE, 60,
                new BigDecimal("300.00"), "60 km")));
        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), null, null,
                new FreightCalculationService.TariffInput(serviceType, null, 1, null, "411045", true));
        assertThat(r.odaApplicable()).isTrue();
        assertThat(r.odaCharge()).isEqualByComparingTo("300");
        assertThat(r.odaNote()).isEqualTo("60 km");
        assertThat(r.totalFreight()).isEqualByComparingTo(r.baseFreight().add(new BigDecimal("300")));
        org.mockito.Mockito.verify(oda).charge(org.mockito.ArgumentMatchers.argThat(s -> s.returnPickup() && "411045".equals(s.fromPincode())
                && serviceType.equals(s.serviceTypeId())));
    }

    @Test
    @DisplayName("a document is priced without the customer zone card's FOV and ODA; a parcel with them")
    void documentOnACustomerZone() {
        var oda = org.mockito.Mockito.mock(com.courier.modules.oda.application.OdaChargeService.class);
        service.setOdaCharges(oda);
        UUID document = UUID.randomUUID();
        UUID parcel = UUID.randomUUID();
        when(oda.isDocument(document)).thenReturn(true);
        PincodeCoverageLookupPort.CoverageRef c = withCity();
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(new PincodeCoverageLookupPort.CoverageRef(
                c.pincodeId(), c.pincodeCode(), true, true, c.districtId(), c.districtCode(), c.districtName(), true, c.cityName(), c.cityId())));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("1"), new BigDecimal("1"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("120.00")));

        for (UUID type : java.util.List.of(document, parcel)) {
            service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("1"), CUSTOMER, new BigDecimal("1000"),
                    new FreightCalculationService.TariffInput(null, type, 1, null));
        }

        var asked = org.mockito.ArgumentCaptor.forClass(ZoneRateService.QuoteCommand.class);
        verify(zoneRateService, org.mockito.Mockito.times(2)).calculate(asked.capture());
        assertThat(asked.getAllValues().get(0).declaredValue()).isNull();   // no value: no FOV
        assertThat(asked.getAllValues().get(0).odaApplicable()).isFalse();
        assertThat(asked.getAllValues().get(1).declaredValue()).isEqualByComparingTo("1000");
        assertThat(asked.getAllValues().get(1).odaApplicable()).isTrue();
    }

    @Test
    @DisplayName("a document has no District Level Freight ODA charge")
    void documentWithoutDistrictOda() {
        var oda = org.mockito.Mockito.mock(com.courier.modules.oda.application.OdaChargeService.class);
        service.setOdaCharges(oda);
        UUID document = UUID.randomUUID();
        when(oda.isDocument(document)).thenReturn(true);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(row()));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), null, null,
                new FreightCalculationService.TariffInput(null, document, 1, null));

        assertThat(r.odaApplicable()).isFalse();
        assertThat(r.odaCharge()).isEqualByComparingTo("0");
    }
}
