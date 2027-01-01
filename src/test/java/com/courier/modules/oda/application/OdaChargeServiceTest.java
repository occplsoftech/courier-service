package com.courier.modules.oda.application;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.NetworkCoverage;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.master.domain.ServiceNetwork;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.oda.application.OdaChargeService.OdaCharge;
import com.courier.modules.oda.application.OdaChargeService.Shipment;
import com.courier.modules.oda.domain.OdaRateCard;
import com.courier.modules.oda.domain.OdaRateCardRepository;
import com.courier.modules.oda.domain.OdaRateMode;
import com.courier.shared.company.CompanyContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which ODA rates price a shipment, and when it is not charged. */
class OdaChargeServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID SURFACE = UUID.randomUUID();
    private static final UUID AIR = UUID.randomUUID();

    private final OdaRateCardRepository cards = mock(OdaRateCardRepository.class);
    private final PincodeRepository pincodes = mock(PincodeRepository.class);
    private final ServiceTypeRepository serviceTypes = mock(ServiceTypeRepository.class);
    private final BookingChargeService bookingCharges = mock(BookingChargeService.class);
    private final OdaChargeService service = new OdaChargeService(cards, pincodes, serviceTypes, mock(PackageTypeRepository.class),
            bookingCharges, mock(EntityManager.class), new ObjectMapper());
    private final List<OdaRateCard> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(cards.findFor(eq(COMPANY), any())).thenReturn(saved);
        service(SURFACE, ServiceNetwork.SURFACE);
        service(AIR, ServiceNetwork.AIR);
        // ODA by surface only, 382 km away.
        pincode("496001", 382, true, false);
        pincode("411045", null, false, false);
        pincode("415605", null, true, true);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private void service(UUID id, ServiceNetwork network) {
        ServiceType t = new ServiceType();
        t.setNetwork(network);
        when(serviceTypes.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(t));
    }

    private void pincode(String code, Integer km, boolean surface, boolean air) {
        Pincode p = new Pincode();
        p.setCode(code);
        p.setDistanceKm(km);
        p.setCoverage(ServiceNetwork.SURFACE, new NetworkCoverage(true, surface, 48));
        p.setCoverage(ServiceNetwork.AIR, new NetworkCoverage(true, air, 48));
        when(pincodes.findByCodeWithinCompany(code, GlobalMasters.PLATFORM_COMPANY_ID)).thenReturn(Optional.of(p));
    }

    /** A table charging {@code amount} at any distance and weight. */
    private void flat(UUID customer, UUID serviceType, String amount) {
        card(customer, serviceType, OdaRateMode.TABLE, null, "{\"distances\":[null],\"weights\":[null],\"rates\":[[\"" + amount + "\"]]}");
    }

    private void card(UUID customer, UUID serviceType, OdaRateMode mode, String percent, String rates) {
        OdaRateCard c = OdaRateCard.of(customer, serviceType);
        c.set(mode, percent == null ? null : new BigDecimal(percent), rates);
        saved.add(c);
    }

    private Optional<OdaCharge> charge(UUID customer, UUID serviceType, String to) {
        return service.charge(new Shipment(customer, serviceType, false, "411045", to, new BigDecimal("25"), false));
    }

    private BigDecimal amount(UUID customer, UUID serviceType) {
        return charge(customer, serviceType, "496001").orElseThrow().amount();
    }

    @Test
    @DisplayName("nothing set up: the rate card's own ODA charge is left alone")
    void nothingSetUp() {
        assertThat(charge(CUSTOMER, SURFACE, "496001")).isEmpty();
        // A percentage of company rates that do not exist is nothing set up either.
        card(CUSTOMER, null, OdaRateMode.PERCENT, "10", null);
        assertThat(charge(CUSTOMER, SURFACE, "496001")).isEmpty();
    }

    @Test
    @DisplayName("customer for the service, then customer for all, then company for the service, then company for all")
    void order() {
        flat(null, null, "100");
        assertThat(amount(CUSTOMER, SURFACE)).isEqualByComparingTo("100");
        flat(null, SURFACE, "200");
        assertThat(amount(CUSTOMER, SURFACE)).isEqualByComparingTo("200");
        flat(CUSTOMER, null, "300");
        assertThat(amount(CUSTOMER, SURFACE)).isEqualByComparingTo("300");
        flat(CUSTOMER, SURFACE, "400");
        assertThat(amount(CUSTOMER, SURFACE)).isEqualByComparingTo("400");
        assertThat(amount(null, SURFACE)).isEqualByComparingTo("200");
    }

    @Test
    @DisplayName("percent goes on the company's rate for the service; same as company skips the customer's all-services rates; none is zero")
    void modes() {
        flat(null, null, "100");
        flat(null, SURFACE, "250");
        card(CUSTOMER, null, OdaRateMode.PERCENT, "-20", null);
        assertThat(amount(CUSTOMER, SURFACE)).isEqualByComparingTo("200");
        card(CUSTOMER, SURFACE, OdaRateMode.COMPANY, null, null);
        assertThat(amount(CUSTOMER, SURFACE)).isEqualByComparingTo("250");
        saved.removeLast();
        card(CUSTOMER, SURFACE, OdaRateMode.NONE, null, null);
        OdaCharge none = charge(CUSTOMER, SURFACE, "496001").orElseThrow();
        assertThat(none.oda()).isTrue();
        assertThat(none.amount()).isEqualByComparingTo("0");
        assertThat(none.note()).contains("not charged ODA");
    }

    @Test
    @DisplayName("not ODA for the service, or a document: no charge")
    void notOda() {
        flat(null, null, "100");
        assertThat(charge(null, AIR, "496001").orElseThrow().oda()).isFalse();
        assertThat(charge(null, AIR, "496001").orElseThrow().amount()).isEqualByComparingTo("0");
        assertThat(charge(null, SURFACE, "411045").orElseThrow().oda()).isFalse();
        assertThat(service.charge(new Shipment(null, SURFACE, true, null, "496001", BigDecimal.ONE, false)).orElseThrow().amount())
                .isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a document is never charged ODA, also when no ODA rates are set up (the rate card's own is then dropped)")
    void documentNever() {
        assertThat(service.charge(new Shipment(CUSTOMER, SURFACE, true, null, "496001", BigDecimal.ONE, false)).orElseThrow().amount())
                .isEqualByComparingTo("0");
        assertThat(charge(CUSTOMER, SURFACE, "496001")).isEmpty();
    }

    @Test
    @DisplayName("an ODA pincode without a distance is charged nothing and says why")
    void noDistance() {
        flat(null, null, "100");
        OdaCharge c = charge(null, SURFACE, "415605").orElseThrow();
        assertThat(c.oda()).isTrue();
        assertThat(c.amount()).isEqualByComparingTo("0");
        assertThat(c.note()).contains("415605").contains("no distance");
    }

    @Test
    @DisplayName("a reverse pickup goes by where it is picked up")
    void reversePickup() {
        flat(null, null, "100");
        when(bookingCharges.isReversePickup(eq(true), any())).thenReturn(true);
        assertThat(service.charge(new Shipment(null, SURFACE, false, "496001", "411045", BigDecimal.TEN, true)).orElseThrow().amount())
                .isEqualByComparingTo("100");
        assertThat(service.charge(new Shipment(null, SURFACE, false, "496001", "411045", BigDecimal.TEN, false)).orElseThrow().amount())
                .isEqualByComparingTo("0");
        when(bookingCharges.isReversePickup(anyBoolean(), any())).thenReturn(false);
    }
}
