package com.courier.modules.forwarding.carrierquote;

import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.customerportal.rates.application.MarkupCalculator.Markup;
import com.courier.modules.customerportal.rates.application.MarkupRuleService;
import com.courier.modules.customerportal.rates.application.RateComparisonService;
import com.courier.modules.customerportal.rates.domain.ChargeComponent;
import com.courier.modules.customerportal.rates.domain.ChargeLine;
import com.courier.modules.customerportal.rates.domain.ProviderRate;
import com.courier.modules.customerportal.rates.domain.ProviderResult;
import com.courier.modules.customerportal.rates.domain.RateRequest;
import com.courier.modules.districtfreight.domain.NetworkCoveragePort;
import com.courier.modules.forwarding.carrierquote.application.CarrierQuoteService;
import com.courier.modules.forwarding.carrierquote.application.CarrierQuoteService.Options;
import com.courier.modules.forwarding.carrierquote.application.CarrierQuoteService.Parcel;
import com.courier.modules.forwarding.carrierquote.application.CarrierQuoteService.Query;
import com.courier.modules.forwarding.carrierquote.application.CarrierQuotes;
import com.courier.modules.forwarding.carrierquote.domain.CarrierQuote;
import com.courier.modules.forwarding.carrierquote.domain.CarrierQuoteRepository;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.application.ServiceabilityService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.master.domain.UnserviceableRequest.Reason;
import com.courier.modules.shipment.domain.PartnerCarrierPort.Booking;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CarrierQuoteServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID AREA = UUID.randomUUID();
    private static final String PIN = "744101";

    private final Map<UUID, CarrierQuote> stored = new HashMap<>();
    private final CarrierQuoteRepository quotes = mock(CarrierQuoteRepository.class);
    private final ServiceabilityService serviceability = mock(ServiceabilityService.class);
    private final NetworkCoveragePort coverage = mock(NetworkCoveragePort.class);
    private final ServiceTypeRepository serviceTypes = mock(ServiceTypeRepository.class);
    private final PaymentModeRepository paymentModes = mock(PaymentModeRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final PincodeService pincodes = mock(PincodeService.class);
    private final RateComparisonService comparison = mock(RateComparisonService.class);
    private final MarkupRuleService markups = mock(MarkupRuleService.class);
    private final CompanySettingsService settings = mock(CompanySettingsService.class);
    private final CarrierQuoteService service = new CarrierQuoteService(quotes, serviceability, coverage, serviceTypes, paymentModes,
            branches, pincodes, comparison, markups, settings);
    private final CarrierQuotes port = new CarrierQuotes(quotes);
    private Branch branch;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(quotes.save(any())).thenAnswer(i -> {
            CarrierQuote q = i.getArgument(0);
            if (q.getId() == null) {
                q.setId(UUID.randomUUID());
            }
            stored.put(q.getId(), q);
            return q;
        });
        when(quotes.findWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> Optional.ofNullable(stored.get(i.<UUID>getArgument(0))));
        served(Reason.PINCODE_OFF);
        branch = Branch.builder().branchName("Pune Hub").postalCode("411016").build();
        when(branches.findByIdWithinCompany(BRANCH, COMPANY)).thenReturn(Optional.of(branch));
        when(pincodes.geography(PIN, AREA)).thenReturn(Optional.of(new PincodeGeography("PB", "Port Blair", "Port Blair", "SA", "AN")));
        when(markups.resolve(any(), any(), any(), any())).thenReturn(
                new Markup(null, true, BigDecimal.TEN, EnumSet.of(ChargeComponent.FREIGHT), new BigDecimal("18")));
        when(settings.get()).thenReturn(CompanySettings.builder().gstPercentage(new BigDecimal("18"))
                .forwardMinProfitPercent(BigDecimal.ZERO).build());
        when(comparison.askExternalForForwarding(any())).thenReturn(List.of(
                ProviderResult.available("DELHIVERY", "Delhivery", List.of(rate("AIR", "Delhivery Air", "500", "90"),
                        rate("SURFACE", "Delhivery Surface", "200", "36"))),
                ProviderResult.unavailable("SHIPROCKET", "Shiprocket", "Shiprocket is not connected yet.")));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private void served(Reason reason) {
        when(serviceability.evaluate(PIN, AREA)).thenReturn(new ServiceabilityService.Check(PIN, AREA, "Port Blair", "Port Blair",
                reason == null, reason, reason == null ? null : "Service unavailable."));
    }

    private static ProviderRate rate(String code, String name, String freight, String tax) {
        return new ProviderRate(code, name, "SURFACE", 5, 8, new BigDecimal("2"), List.of(
                new ChargeLine("FREIGHT", "Freight", ChargeComponent.FREIGHT, new BigDecimal(freight)),
                new ChargeLine("TAX", "GST", ChargeComponent.TAX, new BigDecimal(tax))), null, null);
    }

    private static Query query(UUID mode, String cod) {
        return new Query(BRANCH, PIN, AREA, null, mode, cod == null ? null : new BigDecimal(cod), null, new BigDecimal("1500"), 3,
                List.of(new Parcel(new BigDecimal("1.5"), new BigDecimal("20"), new BigDecimal("10"), new BigDecimal("10"), 2),
                        new Parcel(new BigDecimal("0.5"), new BigDecimal("30"), new BigDecimal("20"), new BigDecimal("10"), 1)));
    }

    private UUID mode(boolean cod, boolean atDelivery) {
        PaymentMode m = new PaymentMode();
        m.setCashOnDelivery(cod);
        m.setCollectAtDelivery(atDelivery);
        UUID id = UUID.randomUUID();
        when(paymentModes.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(m));
        return id;
    }

    @Test
    @DisplayName("an unserved PIN code gets the carriers, cheapest first, at the courier's price before tax plus the markup")
    void pricesCarriers() {
        Options o = service.options(query(null, null));

        assertThat(o.blocker()).isNull();
        assertThat(o.options()).extracting(CarrierQuoteService.Option::serviceName).containsExactly("Delhivery Surface", "Delhivery Air");
        assertThat(o.options().get(0).freight()).isEqualByComparingTo("220");   // 200 + 10%; our GST goes on top at booking
        assertThat(o.options().get(0).note()).contains("no pickup location");
        assertThat(o.unavailable()).extracting(CarrierQuoteService.Unavailable::providerName).containsExactly("Shiprocket");
        ArgumentCaptor<RateRequest> asked = ArgumentCaptor.forClass(RateRequest.class);
        verify(comparison).askExternalForForwarding(asked.capture());
        assertThat(asked.getValue().pickupPincode()).isEqualTo("411016");
        assertThat(asked.getValue().actualWeightKg()).isEqualByComparingTo("2");
        assertThat(asked.getValue().packageCount()).isEqualTo(3);
        assertThat(asked.getValue().lengthCm()).isEqualByComparingTo("30");     // the largest parcel
        assertThat(asked.getValue().paymentMode()).isEqualTo(RateRequest.PaymentMode.PREPAID);
        assertThat(stored.get(o.options().get(0).quoteId()).getCourierCost()).isEqualByComparingTo("236");
    }

    @Test
    @DisplayName("the price always leaves the profit set in Settings")
    void keepsMinimumProfit() {
        when(settings.get()).thenReturn(CompanySettings.builder().gstPercentage(new BigDecimal("18"))
                .forwardMinProfitPercent(new BigDecimal("20")).build());

        BigDecimal freight = service.options(query(null, null)).options().get(0).freight();

        assertThat(freight).isEqualByComparingTo("250");    // 250 + 18% = 295; less 20% = 236, the courier's price
    }

    @Test
    @DisplayName("our own network comes first: no carrier is asked for a PIN code we deliver to")
    void ownNetworkFirst() {
        served(null);
        ServiceType air = serviceType();
        ServiceType surface = serviceType();
        when(serviceTypes.findAll()).thenReturn(List.of(air, surface));
        when(coverage.coverage(PIN, air.getId(), null)).thenReturn(Optional.of(new NetworkCoveragePort.NetworkCoverageRef("Air", false, null, null)));
        when(coverage.coverage(PIN, surface.getId(), null)).thenReturn(Optional.of(new NetworkCoveragePort.NetworkCoverageRef("Surface", true, null, null)));

        assertThat(service.options(query(null, null)).blocker()).contains("Our own network delivers to 744101");
        verify(comparison, never()).askExternalForForwarding(any());

        when(coverage.coverage(PIN, surface.getId(), null)).thenReturn(Optional.of(new NetworkCoveragePort.NetworkCoverageRef("Surface", false, null, null)));
        assertThat(service.options(query(null, null)).options()).hasSize(2);    // on file and on, but no service goes there
    }

    private static ServiceType serviceType() {
        ServiceType t = mock(ServiceType.class);
        when(t.getId()).thenReturn(UUID.randomUUID());
        when(t.getCompanyId()).thenReturn(COMPANY);
        when(t.isActive()).thenReturn(true);
        return t;
    }

    @Test
    @DisplayName("a PIN code that is not in Masters, To Pay and COD without an amount say what is wrong")
    void blockers() {
        assertThat(service.options(query(mode(false, true), null)).blocker()).startsWith("To Pay is not possible");
        assertThat(service.options(query(mode(true, true), null)).blocker()).startsWith("Enter the COD amount");
        branch.setPostalCode(null);
        assertThat(service.options(query(null, null)).blocker()).startsWith("Set the PIN code of Pune Hub");
        served(Reason.NOT_ON_FILE);
        assertThat(service.options(query(null, null)).blocker()).contains("Masters → Pincode");
        verify(comparison, never()).askExternalForForwarding(any());
    }

    @Test
    @DisplayName("COD is asked as COD for the amount to collect")
    void codIsAskedAsCod() {
        service.options(query(mode(true, true), "900"));

        ArgumentCaptor<RateRequest> asked = ArgumentCaptor.forClass(RateRequest.class);
        verify(comparison).askExternalForForwarding(asked.capture());
        assertThat(asked.getValue().collectAmount()).isEqualByComparingTo("900");
    }

    @Test
    @DisplayName("a quote is good for exactly what was priced, until it expires")
    void quoteIsForTheSameBooking() {
        UUID id = service.options(query(null, null)).options().get(0).quoteId();
        BigDecimal volume = new BigDecimal("10000");    // 2 x 2000 + 6000

        assertThat(port.require(id, booking("2.000", volume, 3, null)).freight()).isEqualByComparingTo("220");
        assertThat(port.require(id, booking("2.000", volume, 3, null)).city()).isEqualTo("Port Blair");
        assertThatThrownBy(() -> port.require(id, booking("2.500", volume, 3, null))).hasMessageContaining("booking changed");
        assertThatThrownBy(() -> port.require(id, booking("2", new BigDecimal("20000"), 3, null))).hasMessageContaining("booking changed");
        assertThatThrownBy(() -> port.require(id, booking("2", volume, 4, null))).hasMessageContaining("booking changed");
        assertThatThrownBy(() -> port.require(id, booking("2", volume, 3, "500"))).hasMessageContaining("booking changed");
        assertThatThrownBy(() -> port.require(UUID.randomUUID(), booking("2", volume, 3, null))).isInstanceOf(BusinessRuleException.class);

        stored.get(id).setExpiresAt(Instant.now().minusSeconds(1));
        assertThatThrownBy(() -> port.require(id, booking("2", volume, 3, null))).hasMessageContaining("expired");

        port.booked(id);
        assertThat(stored.get(id).isBooked()).isTrue();
    }

    private static Booking booking(String weight, BigDecimal volume, int pieces, String cod) {
        return new Booking(BRANCH, PIN, AREA, null, new BigDecimal(weight), volume, pieces, cod == null ? null : new BigDecimal(cod));
    }
}
