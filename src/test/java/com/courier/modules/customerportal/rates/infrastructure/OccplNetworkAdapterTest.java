package com.courier.modules.customerportal.rates.infrastructure;

import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.ChargeComponent;
import com.courier.modules.customerportal.rates.domain.ChargeLine;
import com.courier.modules.customerportal.rates.domain.ProviderResult;
import com.courier.modules.customerportal.rates.domain.RateRequest;
import com.courier.modules.customerportal.rates.domain.ShipmentRef;
import com.courier.modules.customerportal.rates.domain.TrackingEvent;
import com.courier.modules.customerportal.rates.domain.TrackingResult;
import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.modules.master.application.PincodeLocation;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.pickup.application.PickupService;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupStatus;
import com.courier.modules.shipment.application.ShipmentPortalQueries;
import com.courier.modules.tariff.application.TariffQuoteService;
import com.courier.modules.tariff.domain.TariffPriceCalculator;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.application.TariffZoneService;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OccplNetworkAdapterTest {

    @Mock private PincodeService pincodes;
    @Mock private ZoneRateService zoneRates;
    @Mock private PickupService pickups;
    @Mock private ShipmentPortalQueries shipments;
    @Mock private TariffQuoteService tariff;
    @Mock private com.courier.modules.shipment.application.ShipmentService shipmentService;
    @Mock private com.courier.modules.company.application.BranchPincodeMappingService branchMappings;
    @Mock private com.courier.modules.customer.application.CustomerPortalLookup customers;
    @Mock private org.springframework.beans.factory.ObjectProvider<List<com.courier.modules.customerportal.rates.domain.CourierProviderAdapter>> allAdapters;
    @InjectMocks private OccplNetworkAdapter adapter;

    private static final UUID DISTRICT = UUID.randomUUID();

    private RateRequest request() {
        return new RateRequest(UUID.randomUUID(), UUID.randomUUID(), "411016", "110001", new BigDecimal("12"),
                new BigDecimal("30"), new BigDecimal("20"), new BigDecimal("10"), 1, new BigDecimal("5000"),
                RateRequest.PaymentMode.PREPAID);
    }

    private void served() {
        Pincode pickup = mock(Pincode.class);
        when(pickup.isServiceable()).thenReturn(true);
        when(pickup.isPickupAvailable()).thenReturn(true);
        when(pincodes.findByCode("411016")).thenReturn(pickup);
        when(pincodes.location("110001")).thenReturn(Optional.of(
                new PincodeLocation(UUID.randomUUID(), UUID.randomUUID(), null, DISTRICT, true, true, false)));
    }

    private static ZoneRateService.Quote quote(String total) {
        return new ZoneRateService.Quote(UUID.randomUUID(), "North", new BigDecimal("12"), new BigDecimal("12"), new BigDecimal("40"),
                new BigDecimal("480.00"), new BigDecimal("50"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("48.00"),
                new BigDecimal("10.00"), new BigDecimal(total));
    }

    @Test
    @DisplayName("a rate card per service type gives one option per type, marked as the customer's business rate")
    void rateCardPerServiceType() {
        served();
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(
                new ZoneRateService.ServiceQuote(UUID.randomUUID(), "AIR", "Air", quote("900.00")),
                new ZoneRateService.ServiceQuote(UUID.randomUUID(), "SRF", "Surface", quote("588.00"))));
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.eq(false))).thenReturn(List.of());

        ProviderResult result = adapter.getRates(request());

        assertThat(result.rates()).extracting(r -> r.serviceCode()).containsExactly("OCCPL_AIR", "OCCPL_SRF");
        assertThat(result.rates()).extracting(r -> r.serviceName()).containsExactly("OCCPL Air", "OCCPL Surface");
        // the mode label is the type's name, not its code: the portal shows and filters by it
        assertThat(result.rates()).extracting(r -> r.transportMode()).containsExactly("AIR", "SURFACE");
        assertThat(result.rates()).extracting(r -> r.providerQuoteRef()).containsOnly(OccplNetworkAdapter.BUSINESS_REFERENCE);
    }

    @Test
    @DisplayName("the parcel's package count goes to the rate card, so a per-package card prices packages x rate")
    void packageCountReachesTheRateCard() {
        served();
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(new ZoneRateService.ServiceQuote(null, null, null, quote("588.00"))));
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.eq(false))).thenReturn(List.of());

        RateRequest r = request();
        adapter.getRates(r);

        var cap = org.mockito.ArgumentCaptor.forClass(ZoneRateService.QuoteCommand.class);
        org.mockito.Mockito.verify(zoneRates).calculateEach(cap.capture(), any());
        assertThat(cap.getValue().packages()).isEqualTo(r.packageCount());
    }

    @Test
    @DisplayName("a document is priced without the zone card's FOV and ODA; a parcel with its declared value")
    void documentWithoutFovAndOda() {
        served();
        when(pincodes.location("110001")).thenReturn(Optional.of(
                new PincodeLocation(UUID.randomUUID(), UUID.randomUUID(), null, DISTRICT, true, true, true)));
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(new ZoneRateService.ServiceQuote(null, null, null, quote("588.00"))));
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(List.of());

        adapter.getRates(document(request()));
        adapter.getRates(request());

        var asked = org.mockito.ArgumentCaptor.forClass(ZoneRateService.QuoteCommand.class);
        org.mockito.Mockito.verify(zoneRates, org.mockito.Mockito.times(2)).calculateEach(asked.capture(), any());
        assertThat(asked.getAllValues().get(0).declaredValue()).isNull();
        assertThat(asked.getAllValues().get(0).odaApplicable()).isFalse();
        assertThat(asked.getAllValues().get(1).declaredValue()).isEqualByComparingTo("5000");
        assertThat(asked.getAllValues().get(1).odaApplicable()).isTrue();
    }

    private static RateRequest document(RateRequest r) {
        try {
            var parts = RateRequest.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = parts[i].getName().equals("document") ? Boolean.TRUE : parts[i].getAccessor().invoke(r);
                types[i] = parts[i].getType();
            }
            return RateRequest.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("a return pickup is priced the other way: the customer's zone of the pickup place, and the tariff's reverse pickup rate")
    void returnPickupPricedTheOtherWay() {
        served();
        UUID pickupDistrict = UUID.randomUUID();
        when(pincodes.location("411016")).thenReturn(Optional.of(
                new PincodeLocation(UUID.randomUUID(), UUID.randomUUID(), null, pickupDistrict, true, true, false)));
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of());
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.eq(false))).thenReturn(List.of());

        RateRequest r = request();
        adapter.getRates(r);
        adapter.getRates(new RateRequest(r.companyId(), r.customerId(), r.pickupPincode(), r.deliveryPincode(), r.actualWeightKg(),
                r.lengthCm(), r.breadthCm(), r.heightCm(), 1, r.declaredValue(), r.paymentMode(), null, false, true));

        var zone = org.mockito.ArgumentCaptor.forClass(ZoneRateService.QuoteCommand.class);
        org.mockito.Mockito.verify(zoneRates, org.mockito.Mockito.times(2)).calculateEach(zone.capture(), any());
        assertThat(zone.getAllValues()).extracting(ZoneRateService.QuoteCommand::districtId).containsExactly(DISTRICT, pickupDistrict);
        var card = org.mockito.ArgumentCaptor.forClass(TariffQuoteService.QuoteInput.class);
        org.mockito.Mockito.verify(tariff, org.mockito.Mockito.times(2)).quoteOptions(card.capture(), org.mockito.ArgumentMatchers.eq(false));
        assertThat(card.getAllValues()).extracting(TariffQuoteService.QuoteInput::reversePickup).containsExactly(false, true);
    }

    @Test
    @DisplayName("a card with a minimum chargeable weight above 1 kg carries a note saying so, whatever the parcel weighs")
    void minimumChargeableWeightNote() {
        served();
        ZoneRateService.Quote cargo = new ZoneRateService.Quote(UUID.randomUUID(), "North", new BigDecimal("25"), new BigDecimal("25"),
                new BigDecimal("35"), new BigDecimal("875"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("875"), false, new BigDecimal("20"));
        ZoneRateService.Quote surface = new ZoneRateService.Quote(UUID.randomUUID(), "North", new BigDecimal("25"), new BigDecimal("25"),
                new BigDecimal("40"), new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1000"), false, BigDecimal.ONE);
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(
                new ZoneRateService.ServiceQuote(UUID.randomUUID(), "CRG", "Cargo", cargo),
                new ZoneRateService.ServiceQuote(UUID.randomUUID(), "SRF", "Surface", surface)));
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.eq(false))).thenReturn(List.of());

        ProviderResult result = adapter.getRates(request());

        assertThat(result.rates().get(0).note()).isEqualTo("Minimum chargeable weight 20 kg");
        assertThat(result.rates().get(1).note()).isNull();
    }

    @Test
    @DisplayName("a service type with no card of its own is priced at the company's rates, an all-services card covers every type")
    void typesWithoutACardUseCompanyRates() {
        served();
        TariffPriceCalculator.Price price = new TariffPriceCalculator.Price(new BigDecimal("12"), null, new BigDecimal("12"),
                new TariffPriceCalculator.Freight(new BigDecimal("1200.00"), null, null, 0, "Fixed"), List.of(),
                new BigDecimal("1200.00"), List.of(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1200.00"));
        TariffZoneService.Resolution where = new TariffZoneService.Resolution(TariffZone.builder().code("PUNE").name("Pune").build(), null, null);
        TariffRateCard card = TariffRateCard.builder().code("PUNE_CASH").build();
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.eq(false))).thenReturn(List.of(
                new TariffQuoteService.Quote(card, where, where, UUID.randomUUID(), "AIR", "Air", 2, UUID.randomUUID(), "NONDOC", false, price),
                new TariffQuoteService.Quote(card, where, where, UUID.randomUUID(), "CARGO", "Cargo", 5, UUID.randomUUID(), "NONDOC", false, price)));

        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(new ZoneRateService.ServiceQuote(UUID.randomUUID(), "AIR", "Air", quote("900.00"))));
        assertThat(adapter.getRates(request()).rates()).extracting(r -> r.serviceCode()).containsExactly("OCCPL_AIR", "OCCPL_CARGO");
        assertThat(adapter.getRates(request()).rates().get(1).providerQuoteRef()).isNotEqualTo(OccplNetworkAdapter.BUSINESS_REFERENCE);

        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(new ZoneRateService.ServiceQuote(null, null, null, quote("588.00"))));
        assertThat(adapter.getRates(request()).rates()).extracting(r -> r.serviceCode()).containsExactly(OccplNetworkAdapter.BUSINESS_SERVICE_CODE);
    }

    @Test
    @DisplayName("prices from the customer's own rate card, one line per charge, no zero lines")
    void pricesFromRateCard() {
        served();
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of(new ZoneRateService.ServiceQuote(null, null, null, quote("588.00"))));

        ProviderResult result = adapter.getRates(request());

        assertThat(result.available()).isTrue();
        assertThat(result.rates().get(0).providerTotal()).isEqualByComparingTo("588.00");
        assertThat(result.rates().get(0).charges()).extracting(l -> l.component()).containsExactly(
                ChargeComponent.FREIGHT, ChargeComponent.HANDLING, ChargeComponent.FUEL_SURCHARGE, ChargeComponent.INSURANCE);
    }

    @Test
    @DisplayName("no zone/rate for the destination means unavailable, not an error")
    void noRateCard() {
        served();
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of());

        ProviderResult result = adapter.getRates(request());

        assertThat(result.available()).isFalse();
        assertThat(result.reason()).contains("No OCCPL network rate");
    }

    @Test
    @DisplayName("no contract rate: the company's zone tariff, one option per service type, with its charges and GST")
    void zoneTariffFallback() {
        served();
        when(zoneRates.calculateEach(any(), any())).thenReturn(List.of());
        TariffPriceCalculator.Price price = new TariffPriceCalculator.Price(new BigDecimal("12"), null, new BigDecimal("12"),
                new TariffPriceCalculator.Freight(new BigDecimal("1200.00"), null, null, 0, "Fixed"),
                List.of(new TariffPriceCalculator.ChargeLine("FUEL", "Fuel surcharge", new BigDecimal("120.00"), true, "10% of freight", null)),
                new BigDecimal("1320.00"),
                List.of(new TariffPriceCalculator.TaxLine("IGST", new BigDecimal("18"), new BigDecimal("237.60"))),
                new BigDecimal("237.60"), BigDecimal.ZERO, new BigDecimal("0.40"), new BigDecimal("1558.00"));
        TariffZone zone = TariffZone.builder().code("PUNE").name("Pune").build();
        TariffZoneService.Resolution where = new TariffZoneService.Resolution(zone, null, null);
        TariffRateCard card = TariffRateCard.builder().code("PUNE_CASH").build();
        when(tariff.quoteOptions(any(), org.mockito.ArgumentMatchers.eq(false))).thenReturn(List.of(
                new TariffQuoteService.Quote(card, where, where, UUID.randomUUID(), "SURFACE", "Surface", 4,
                        UUID.randomUUID(), "NONDOC", false, price)));

        ProviderResult result = adapter.getRates(request());

        assertThat(result.available()).isTrue();
        assertThat(result.rates()).singleElement().satisfies(r -> {
            assertThat(r.serviceCode()).isEqualTo("OCCPL_SURFACE");
            assertThat(r.etaMaxDays()).isEqualTo(4);
            assertThat(r.providerTotal()).isEqualByComparingTo("1557.60");
            assertThat(r.charges()).extracting(ChargeLine::component).containsExactly(
                    ChargeComponent.FREIGHT, ChargeComponent.FUEL_SURCHARGE, ChargeComponent.TAX);
        });
    }

    @Test
    @DisplayName("a delivery pincode outside the network is refused before pricing")
    void notServed() {
        served();
        when(pincodes.location("110001")).thenReturn(Optional.empty());

        assertThat(adapter.getRates(request()).available()).isFalse();
    }

    @Test
    @DisplayName("booking creates a pickup request for the customer, with delivery details for the booking clerk")
    void booksAsPickup() {
        served();
        when(pickups.createFromCustomerPortal(any())).thenAnswer(i -> {
            PickupService.SaveCommand c = i.getArgument(0);
            assertThat(c.remarks()).contains("Deliver to Ravi").contains("Quoted total INR 111.80");
            assertThat(c.remarks().length()).isLessThanOrEqualTo(500);
            return PickupRequest.builder().pickupNo("PU-0001").build();
        });

        BookingOutcome o = adapter.book(ShiprocketAdapterTest.booking());

        assertThat(o.result()).isEqualTo(BookingOutcome.Result.BOOKED);
        assertThat(o.providerOrderRef()).isEqualTo("PU-0001");
        assertThat(o.awbNumber()).isNull();
    }

    @Test
    @DisplayName("a return pickup tells the pickup team to collect from the buyer and bring it back")
    void returnPickupRemarks() {
        var b = booking();
        var ret = new com.courier.modules.customerportal.rates.domain.BookingRequest(b.companyId(), b.customerId(), b.reference(),
                b.serviceCode(), b.rate(), b.pickup(), b.delivery(), b.contents(), b.customerTotal(), b.charges(), b.chargeableWeightKg(),
                null, UUID.randomUUID());
        assertThat(OccplNetworkAdapter.remarks(ret)).startsWith("RETURN PICKUP: collect from the buyer and bring back to the customer.");
        assertThat(OccplNetworkAdapter.remarks(b)).doesNotContain("RETURN PICKUP");
    }

    @Test
    @DisplayName("a refused pickup is a definite failure (nothing was created)")
    void pickupRefused() {
        served();
        when(pickups.createFromCustomerPortal(any())).thenThrow(new BusinessRuleException("A valid contact mobile is required."));

        assertThat(adapter.book(ShiprocketAdapterTest.booking()).result()).isEqualTo(BookingOutcome.Result.REJECTED);
    }

    @Test
    @DisplayName("tracking: pickup steps, then the branch-booked shipment's history, newest first")
    void tracksPickupThenShipment() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-10-20T04:00:00Z");
        PickupRequest p = mock(PickupRequest.class);
        when(p.getPickupNo()).thenReturn("PU-7");
        when(p.getStatus()).thenReturn(PickupStatus.BOOKED);
        when(p.getCreatedAt()).thenReturn(t0);
        when(p.getPickedUpAt()).thenReturn(t0.plusSeconds(3600));
        when(p.getShipmentId()).thenReturn(shipmentId);
        when(pickups.findByNumberForCustomer("PU-7", customer)).thenReturn(Optional.of(p));
        when(shipments.timelineOfPickupShipment(company, shipmentId)).thenReturn(Optional.of(new ShipmentPortalQueries.PortalTimeline(
                new ShipmentPortalQueries.PortalShipment(shipmentId, "SH-1", "TRK-1", LocalDate.now(), ShipmentStatus.DISPATCHED,
                        "Ravi", 1, BigDecimal.ONE, null, t0),
                List.of(new ShipmentPortalQueries.PortalStep(ShipmentStatus.BOOKED, t0.plusSeconds(7200), "Pune Branch"),
                        new ShipmentPortalQueries.PortalStep(ShipmentStatus.DISPATCHED, t0.plusSeconds(9000), "Pune Branch")))));

        TrackingResult t = adapter.track(new ShipmentRef(company, customer, "b-1", "PU-7", null, null));

        assertThat(t.available()).isTrue();
        assertThat(t.trackingNumber()).isEqualTo("SH-1");   // customers see the shipment number
        assertThat(t.status()).isEqualTo("Dispatched");
        assertThat(t.currentLocation()).isEqualTo("Pune Branch");
        assertThat(t.events()).extracting(TrackingEvent::status)
                .containsExactly("Dispatched", "Booked", "Picked up", "Pickup requested");
    }

    @Test
    @DisplayName("tracking a self drop: Received at branch with the branch's name, never Picked up")
    void tracksASelfDrop() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-12-20T04:00:00Z");
        PickupRequest p = mock(PickupRequest.class);
        when(p.getPickupNo()).thenReturn("PU-8");
        when(p.getStatus()).thenReturn(PickupStatus.BOOKED);
        when(p.isSelfDrop()).thenReturn(true);
        when(p.getCreatedAt()).thenReturn(t0);
        when(p.getPickedUpAt()).thenReturn(t0.plusSeconds(3600));
        when(p.getShipmentId()).thenReturn(shipmentId);
        when(pickups.findByNumberForCustomer("PU-8", customer)).thenReturn(Optional.of(p));
        when(shipments.timelineOfPickupShipment(company, shipmentId)).thenReturn(Optional.of(new ShipmentPortalQueries.PortalTimeline(
                new ShipmentPortalQueries.PortalShipment(shipmentId, "1300046", "TRK-2", LocalDate.now(), ShipmentStatus.BOOKED,
                        "Ravi", 1, BigDecimal.ONE, null, t0),
                List.of(new ShipmentPortalQueries.PortalStep(ShipmentStatus.BOOKED, t0.plusSeconds(1), null),
                        new ShipmentPortalQueries.PortalStep(ShipmentStatus.BOOKED, t0.plusSeconds(3600), "HO PUNE")))));

        TrackingResult t = adapter.track(new ShipmentRef(company, customer, "b-2", "PU-8", null, null));

        assertThat(t.currentLocation()).isEqualTo("HO PUNE");
        assertThat(t.events()).extracting(TrackingEvent::status).containsExactly("Received at branch", "Booked", "Pickup requested");
        assertThat(t.events().get(0).location()).isEqualTo("HO PUNE");
    }

    @Test
    @DisplayName("cancelBooking: cancels the issued shipment, then the pickup, while the parcel is not collected")
    void cancelsShipmentThenPickup() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        PickupRequest p = mock(PickupRequest.class);
        when(p.getShipmentId()).thenReturn(shipmentId);
        when(pickups.findByNumberForCustomer("PU-9", customer)).thenReturn(Optional.of(p));
        when(pickups.isCancellableForCustomer("PU-9", customer)).thenReturn(true);

        var out = adapter.cancelBooking(company, customer, "PU-9", "wrong address");

        assertThat(out.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.CANCELLED);
        var order = org.mockito.Mockito.inOrder(shipmentService, pickups);
        order.verify(shipmentService).cancelFromPortal(shipmentId, "wrong address");
        order.verify(pickups).cancelForCustomer("PU-9", customer, "wrong address");
        assertThat(adapter.canCancelBooking(company, customer, "PU-9")).isTrue();
    }

    @Test
    @DisplayName("pickupSchedule and reschedulePickup read and change the pickup's preferred date and slot")
    void readsAndChangesThePickupSchedule() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        LocalDate day = LocalDate.now().plusDays(1);
        PickupRequest p = mock(PickupRequest.class);
        when(p.getPreferredDate()).thenReturn(day);
        when(p.getPreferredSlot()).thenReturn("Evening (4-8)");
        when(pickups.findByNumberForCustomer("PU-3", customer)).thenReturn(Optional.of(p));

        var schedule = adapter.pickupSchedule(company, customer, "PU-3");
        assertThat(schedule.date()).isEqualTo(day);
        assertThat(schedule.slot()).isEqualTo("Evening (4-8)");

        var out = adapter.reschedulePickup(company, customer, "PU-3", day.plusDays(1), null);
        assertThat(out.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.CANCELLED);
        org.mockito.Mockito.verify(pickups).rescheduleForCustomer("PU-3", customer, day.plusDays(1), null);

        assertThat(adapter.reschedulePickup(company, customer, "PU-404", day, null).result())
                .isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.NOT_FOUND);
        assertThat(adapter.pickupSchedule(company, customer, null).date()).isNull();
    }

    @Test
    @DisplayName("chooseDelivery passes the customer's choice to the shipment; an unknown choice or a refusal comes back as a reason")
    void passesTheDeliveryChoice() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        PickupRequest p = mock(PickupRequest.class);
        when(p.getShipmentId()).thenReturn(shipmentId);
        when(pickups.findByNumberForCustomer("PU-5", customer)).thenReturn(Optional.of(p));
        LocalDate day = LocalDate.now().plusDays(1);

        assertThat(adapter.chooseDelivery(company, customer, "PU-5", "reattempt", day, null, null).result())
                .isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.CANCELLED);
        org.mockito.Mockito.verify(shipmentService).recordDeliveryChoice(shipmentId,
                com.courier.modules.shipment.domain.DeliveryChoice.REATTEMPT, day, null, null);

        assertThat(adapter.chooseDelivery(company, customer, "PU-5", "teleport", null, null, null).result())
                .isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.FAILED);
        when(shipmentService.recordDeliveryChoice(any(), any(), any(), any(), any()))
                .thenThrow(new com.courier.shared.exception.BusinessRuleException("There is no failed delivery waiting"));
        var refused = adapter.chooseDelivery(company, customer, "PU-5", "RETURN", null, null, null);
        assertThat(refused.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.FAILED);
        assertThat(refused.message()).contains("no failed delivery");
    }

    @Test
    @DisplayName("cancelBooking: a collected parcel is refused before anything is cancelled")
    void refusesACollectedParcel() {
        UUID customer = UUID.randomUUID();
        PickupRequest p = mock(PickupRequest.class);
        when(pickups.findByNumberForCustomer("PU-9", customer)).thenReturn(Optional.of(p));
        when(pickups.isCancellableForCustomer("PU-9", customer)).thenReturn(false);

        var out = adapter.cancelBooking(UUID.randomUUID(), customer, "PU-9", "x");

        assertThat(out.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.CancelOutcome.Result.FAILED);
        assertThat(out.message()).contains("already been collected");
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).cancelFromPortal(any(), any());
    }

    @Test
    @DisplayName("tracking a shipment the hub handed to a courier follows that courier too, and the customer keeps the OCCPL number")
    void tracksAForwardedShipmentThroughItsCourier() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-11-04T04:00:00Z");
        PickupRequest p = mock(PickupRequest.class);
        when(p.getPickupNo()).thenReturn("PU-8");
        when(p.getStatus()).thenReturn(PickupStatus.BOOKED);
        when(p.getCreatedAt()).thenReturn(t0);
        when(p.getShipmentId()).thenReturn(shipmentId);
        when(pickups.findByNumberForCustomer("PU-8", customer)).thenReturn(Optional.of(p));
        when(shipments.timelineOfPickupShipment(company, shipmentId)).thenReturn(Optional.of(new ShipmentPortalQueries.PortalTimeline(
                new ShipmentPortalQueries.PortalShipment(shipmentId, "SH-2", "TRK-2", LocalDate.now(), ShipmentStatus.FORWARDED,
                        "Ravi", 1, BigDecimal.ONE, null, t0),
                List.of(new ShipmentPortalQueries.PortalStep(ShipmentStatus.BOOKED, t0.plusSeconds(60), null),
                        new ShipmentPortalQueries.PortalStep(ShipmentStatus.FORWARDED, t0.plusSeconds(7200), "Pune Hub")),
                new ShipmentPortalQueries.Forwarded("DELHIVERY", "ORD-1", "DL123", null, t0.plusSeconds(7200)))));
        var delhivery = mock(com.courier.modules.customerportal.rates.domain.CourierProviderAdapter.class);
        when(delhivery.code()).thenReturn("DELHIVERY");
        when(delhivery.displayName()).thenReturn("Delhivery");
        when(delhivery.track(any(ShipmentRef.class))).thenReturn(TrackingResult.of("In Transit", "DL123", "Nagpur Hub",
                List.of(new TrackingEvent(t0.plusSeconds(20000), "In Transit", "Nagpur Hub", "Reached hub"))));
        when(allAdapters.getObject()).thenReturn(List.of(delhivery));

        TrackingResult t = adapter.track(new ShipmentRef(company, customer, "b-2", "PU-8", null, null));

        assertThat(t.available()).isTrue();
        assertThat(t.trackingNumber()).isEqualTo("SH-2");
        assertThat(t.status()).isEqualTo("In Transit");
        assertThat(t.currentLocation()).isEqualTo("Nagpur Hub");
        assertThat(t.events()).extracting(TrackingEvent::status).contains("In Transit", "Handed to Delhivery", "Forwarded");
        org.mockito.ArgumentCaptor<ShipmentRef> asked = org.mockito.ArgumentCaptor.forClass(ShipmentRef.class);
        org.mockito.Mockito.verify(delhivery).track(asked.capture());
        assertThat(asked.getValue().awbNumber()).isEqualTo("DL123");
        assertThat(asked.getValue().providerOrderRef()).isEqualTo("ORD-1");
    }

    @Test
    @DisplayName("tracking a forwarded shipment still answers when the courier cannot be reached: it says it was handed over")
    void forwardedShipmentWhenTheCourierIsSilent() {
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-11-04T04:00:00Z");
        PickupRequest p = mock(PickupRequest.class);
        when(p.getPickupNo()).thenReturn("PU-9");
        when(p.getStatus()).thenReturn(PickupStatus.BOOKED);
        when(p.getCreatedAt()).thenReturn(t0);
        when(p.getShipmentId()).thenReturn(shipmentId);
        when(pickups.findByNumberForCustomer("PU-9", customer)).thenReturn(Optional.of(p));
        when(shipments.timelineOfPickupShipment(company, shipmentId)).thenReturn(Optional.of(new ShipmentPortalQueries.PortalTimeline(
                new ShipmentPortalQueries.PortalShipment(shipmentId, "SH-3", "TRK-3", LocalDate.now(), ShipmentStatus.FORWARDED,
                        "Ravi", 1, BigDecimal.ONE, null, t0),
                List.of(new ShipmentPortalQueries.PortalStep(ShipmentStatus.FORWARDED, t0.plusSeconds(7200), "Pune Hub")),
                new ShipmentPortalQueries.Forwarded("DELHIVERY", "ORD-2", "DL9", null, t0.plusSeconds(7200)))));
        var delhivery = mock(com.courier.modules.customerportal.rates.domain.CourierProviderAdapter.class);
        when(delhivery.code()).thenReturn("DELHIVERY");
        when(delhivery.displayName()).thenReturn("Delhivery");
        when(delhivery.track(any(ShipmentRef.class))).thenReturn(TrackingResult.unavailable("down"));
        when(allAdapters.getObject()).thenReturn(List.of(delhivery));

        TrackingResult t = adapter.track(new ShipmentRef(company, customer, "b-3", "PU-9", null, null));

        assertThat(t.available()).isTrue();
        assertThat(t.status()).isEqualTo("Handed to Delhivery");
        assertThat(t.trackingNumber()).isEqualTo("SH-3");
    }

    @Test
    @DisplayName("tracking: another customer's pickup number finds nothing")
    void foreignPickup() {
        when(pickups.findByNumberForCustomer(any(), any())).thenReturn(Optional.empty());

        TrackingResult t = adapter.track(new ShipmentRef(UUID.randomUUID(), UUID.randomUUID(), "b-1", "PU-7", null, null));

        assertThat(t.available()).isFalse();
    }

    private com.courier.modules.customerportal.rates.domain.BookingRequest booking() {
        var party = new com.courier.modules.customerportal.rates.domain.BookingRequest.Party("Acme", "9800000001", "12 MG Road", "411016", "Pune", "MH");
        var to = new com.courier.modules.customerportal.rates.domain.BookingRequest.Party("Ravi", "9800000002", "5 Park St", "110001", "Delhi", "DL");
        return new com.courier.modules.customerportal.rates.domain.BookingRequest(UUID.randomUUID(), UUID.randomUUID(), "ref-1", "OCCPL_BUSINESS_RATE",
                request(), party, to, "Garments", new BigDecimal("295"), java.util.List.of(
                new com.courier.modules.customerportal.rates.domain.ChargeLine("f", "Freight", com.courier.modules.customerportal.rates.domain.ChargeComponent.FREIGHT, new BigDecimal("250")),
                new com.courier.modules.customerportal.rates.domain.ChargeLine("t", "GST", com.courier.modules.customerportal.rates.domain.ChargeComponent.TAX, new BigDecimal("45"))), new BigDecimal("2"));
    }

    @Test
    @DisplayName("booking issues the shipment and returns its tracking number at once, when the pickup pincode has a branch")
    void bookingIssuesTheShipment() {
        UUID pincodeId = UUID.randomUUID();
        when(pincodes.location("411016")).thenReturn(Optional.of(new PincodeLocation(pincodeId, null, null, DISTRICT, true, true, false)));
        PickupRequest pickup = PickupRequest.builder().pickupNo("PU-1").build();
        pickup.setId(UUID.randomUUID());
        when(pickups.createFromCustomerPortal(any())).thenReturn(pickup);
        var branch = com.courier.modules.company.domain.Branch.builder().branchCode("PUN").branchName("Pune HQ")
                .branchType(com.courier.modules.company.domain.BranchType.BRANCH).build();
        branch.setId(UUID.randomUUID());
        when(branchMappings.findBranchForPincode(pincodeId)).thenReturn(Optional.of(branch));
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("PUN-000001").trackingNumber("261000000042").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        var outcome = adapter.book(booking());

        assertThat(outcome.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.BOOKED);
        assertThat(outcome.awbNumber()).isEqualTo("PUN-000001");   // the shipment number, not the tracking number
        var cmd = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.command.PortalShipmentCommand.class);
        org.mockito.Mockito.verify(shipmentService).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().chargeableWeight()).isEqualByComparingTo("2");
        assertThat(cmd.getValue().freight()).isEqualByComparingTo("250");
        assertThat(cmd.getValue().gst()).isEqualByComparingTo("45");
        assertThat(cmd.getValue().total()).isEqualByComparingTo("295");
        assertThat(cmd.getValue().paymentKind()).isEqualTo("PAID");
        assertThat(cmd.getValue().installationRequired()).isFalse();
        org.mockito.Mockito.verify(pickups).attachPortalShipment(pickup.getId(), shipment.getId(), "PUN-000001", branch.getId());

        // a booking with installation issues a shipment that needs it
        var b = booking();
        adapter.book(new com.courier.modules.customerportal.rates.domain.BookingRequest(b.companyId(), b.customerId(), b.reference(),
                b.serviceCode(), b.rate(), b.pickup(), b.delivery(), b.contents(), b.customerTotal(), b.charges(), b.chargeableWeightKg(),
                null, null, null, true));
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.times(2)).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().installationRequired()).isTrue();
    }

    @Test
    @DisplayName("a shipment number of the customer's own is passed to the shipment, and a number in use refuses the booking")
    void ownShipmentNumber() {
        UUID pincodeId = UUID.randomUUID();
        when(pincodes.location("411016")).thenReturn(Optional.of(new PincodeLocation(pincodeId, null, null, DISTRICT, true, true, false)));
        PickupRequest pickup = PickupRequest.builder().pickupNo("PU-1").build();
        pickup.setId(UUID.randomUUID());
        when(pickups.createFromCustomerPortal(any())).thenReturn(pickup);
        var branch = com.courier.modules.company.domain.Branch.builder().branchCode("PUN").branchName("Pune HQ")
                .branchType(com.courier.modules.company.domain.BranchType.BRANCH).build();
        branch.setId(UUID.randomUUID());
        when(branchMappings.findBranchForPincode(pincodeId)).thenReturn(Optional.of(branch));
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("VIWA/0001").trackingNumber("261000000043").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);
        var b = booking();
        var own = new com.courier.modules.customerportal.rates.domain.BookingRequest(b.companyId(), b.customerId(), b.reference(),
                b.serviceCode(), b.rate(), b.pickup(), b.delivery(), b.contents(), b.customerTotal(), b.charges(), b.chargeableWeightKg(),
                null, null, null, false, "VIWA/0001");

        var outcome = adapter.book(own);

        assertThat(outcome.awbNumber()).isEqualTo("VIWA/0001");
        var cmd = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.command.PortalShipmentCommand.class);
        org.mockito.Mockito.verify(shipmentService).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().shipmentNumber()).isEqualTo("VIWA/0001");
        assertThat(OccplNetworkAdapter.remarks(own)).startsWith("USE SHIPMENT NO VIWA/0001.");

        when(shipmentService.isShipmentNumberInUse(own.companyId(), "VIWA/0001")).thenReturn(true);
        var refused = adapter.book(own);
        assertThat(refused.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.REJECTED);
        assertThat(refused.message()).contains("already in use");
        org.mockito.Mockito.verify(pickups, org.mockito.Mockito.times(1)).createFromCustomerPortal(any());
    }

    @Test
    @DisplayName("booking falls back to a plain pickup when no branch is mapped to the pickup pincode")
    void bookingWithoutBranchIsPickupOnly() {
        UUID pincodeId = UUID.randomUUID();
        when(pincodes.location("411016")).thenReturn(Optional.of(new PincodeLocation(pincodeId, null, null, DISTRICT, true, true, false)));
        PickupRequest pickup = PickupRequest.builder().pickupNo("PU-2").build();
        pickup.setId(UUID.randomUUID());
        when(pickups.createFromCustomerPortal(any())).thenReturn(pickup);
        when(branchMappings.findBranchForPincode(pincodeId)).thenReturn(Optional.empty());

        var outcome = adapter.book(booking());

        assertThat(outcome.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.BOOKED);
        assertThat(outcome.awbNumber()).isNull();
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).createFromPortalBooking(any());
    }

    @Test
    @DisplayName("booking still succeeds as a plain pickup if issuing the shipment fails")
    void shipmentFailureKeepsThePickup() {
        UUID pincodeId = UUID.randomUUID();
        when(pincodes.location("411016")).thenReturn(Optional.of(new PincodeLocation(pincodeId, null, null, DISTRICT, true, true, false)));
        PickupRequest pickup = PickupRequest.builder().pickupNo("PU-3").build();
        pickup.setId(UUID.randomUUID());
        when(pickups.createFromCustomerPortal(any())).thenReturn(pickup);
        var branch = com.courier.modules.company.domain.Branch.builder().branchCode("PUN").branchName("Pune HQ")
                .branchType(com.courier.modules.company.domain.BranchType.BRANCH).build();
        branch.setId(UUID.randomUUID());
        when(branchMappings.findBranchForPincode(pincodeId)).thenReturn(Optional.of(branch));
        when(shipmentService.createFromPortalBooking(any())).thenThrow(new IllegalStateException("no payment mode"));

        var outcome = adapter.book(booking());

        assertThat(outcome.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.BOOKED);
        assertThat(outcome.awbNumber()).isNull();
    }

    // ------------------------------------------------------------------ where the shipment is issued (home-branch fallback)

    private static com.courier.modules.company.domain.Branch branch(String code, String name) {
        var b = com.courier.modules.company.domain.Branch.builder().branchCode(code).branchName(name)
                .branchType(com.courier.modules.company.domain.BranchType.BRANCH).build();
        b.setId(UUID.randomUUID());
        return b;
    }

    private UUID pickupPincodeMapped(Optional<com.courier.modules.company.domain.Branch> mapped) {
        UUID pincodeId = UUID.randomUUID();
        when(pincodes.location("411016")).thenReturn(Optional.of(new PincodeLocation(pincodeId, null, null, DISTRICT, true, true, false)));
        when(branchMappings.findBranchForPincode(pincodeId)).thenReturn(mapped);
        return pincodeId;
    }

    private void homeBranch(com.courier.modules.company.domain.Branch home) {
        var c = new com.courier.modules.customer.domain.Customer();
        c.setHomeBranchId(home == null ? null : home.getId());
        when(customers.findActiveBusinessCustomer(any(), any())).thenReturn(Optional.of(c));
        if (home != null) {
            when(branchMappings.findBranchInCompany(home.getId())).thenReturn(Optional.of(home));
        }
    }

    private PickupRequest pickup(String no) {
        PickupRequest p = PickupRequest.builder().pickupNo(no).build();
        p.setId(UUID.randomUUID());
        when(pickups.createFromCustomerPortal(any())).thenReturn(p);
        return p;
    }

    @Test
    @DisplayName("no branch at the pickup pincode: the shipment is issued at the customer's home branch")
    void homeBranchWhenPickupPincodeUnmapped() {
        pickupPincodeMapped(Optional.empty());
        var home = branch("BAR", "Baramati");
        homeBranch(home);
        PickupRequest p = pickup("PU-4");
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("OCCPL00130001").trackingNumber("261").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        var outcome = adapter.book(booking());

        assertThat(outcome.awbNumber()).isEqualTo("OCCPL00130001");
        assertThat(outcome.message()).contains("Baramati");
        var cmd = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.command.PortalShipmentCommand.class);
        org.mockito.Mockito.verify(shipmentService).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().bookingBranchId()).isEqualTo(home.getId());
        org.mockito.Mockito.verify(pickups).attachPortalShipment(p.getId(), shipment.getId(), "OCCPL00130001", home.getId());
    }

    @Test
    @DisplayName("a mapped branch not taking bookings also falls back to the home branch")
    void homeBranchWhenMappedBranchClosed() {
        var closed = branch("PDP", "Partner");
        closed.setAllowBooking(false);
        pickupPincodeMapped(Optional.of(closed));
        var home = branch("BAR", "Baramati");
        homeBranch(home);
        pickup("PU-5");
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("BAR-000009").trackingNumber("262").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        assertThat(adapter.book(booking()).awbNumber()).isEqualTo("BAR-000009");
    }

    @Test
    @DisplayName("neither branch: a pickup request whose message says why there is no shipment number")
    void noBranchSaysWhy() {
        pickupPincodeMapped(Optional.empty());
        homeBranch(null);
        pickup("PU-6");

        var outcome = adapter.book(booking());

        assertThat(outcome.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.BOOKED);
        assertThat(outcome.awbNumber()).isNull();
        assertThat(outcome.message()).contains("PU-6").contains("no shipment number yet")
                .contains("pickup pincode 411016 is not mapped to a branch").contains("no home branch is set");
    }

    @Test
    @DisplayName("a refused shipment keeps the pickup and tells the customer the refusal")
    void refusalReasonInMessage() {
        pickupPincodeMapped(Optional.of(branch("PUN", "Pune HQ")));
        homeBranch(null);
        pickup("PU-7");
        when(shipmentService.createFromPortalBooking(any()))
                .thenThrow(new com.courier.shared.exception.BusinessRuleException("No CREDIT payment mode is set up for this company."));

        var outcome = adapter.book(booking());

        assertThat(outcome.awbNumber()).isNull();
        assertThat(outcome.message()).contains("No CREDIT payment mode is set up");
    }

    @Test
    @DisplayName("the preview check: no reason when a branch and the set-up are there; the reason otherwise")
    void whyNoShipmentNumber() {
        UUID company = UUID.randomUUID(), customer = UUID.randomUUID();
        pickupPincodeMapped(Optional.of(branch("PUN", "Pune HQ")));
        homeBranch(null);
        when(shipmentService.portalBookingSetupProblem(any(), any())).thenReturn(Optional.empty());
        assertThat(adapter.whyNoShipmentNumber(company, customer, "411016", "PREPAID", null)).isEmpty();

        when(shipmentService.portalBookingSetupProblem("COD", null)).thenReturn(Optional.of("No COD payment mode is set up for this company."));
        assertThat(adapter.whyNoShipmentNumber(company, customer, "411016", "COD", null)).contains("No COD payment mode is set up for this company.");

        pickupPincodeMapped(Optional.empty());
        assertThat(adapter.whyNoShipmentNumber(company, customer, "411016", "PREPAID", null)).get().asString()
                .contains("not mapped to a branch");
    }

    @Test
    @DisplayName("the preview check uses the payment kind booking uses: a credit customer's PREPAID / TBB row is CREDIT")
    void whyNoShipmentNumberCredit() {
        pickupPincodeMapped(Optional.of(branch("PUN", "Pune HQ")));
        var c = new com.courier.modules.customer.domain.Customer();
        c.setDefaultPaymentMode(com.courier.modules.customer.domain.CustomerPaymentMode.CREDIT);
        when(customers.findActiveBusinessCustomer(any(), any())).thenReturn(Optional.of(c));
        when(shipmentService.portalBookingSetupProblem(any(), any())).thenReturn(Optional.empty());

        adapter.whyNoShipmentNumber(UUID.randomUUID(), UUID.randomUUID(), "411016", "TBB", null);
        adapter.whyNoShipmentNumber(UUID.randomUUID(), UUID.randomUUID(), "411016", "TOPAY", null);

        org.mockito.Mockito.verify(shipmentService).portalBookingSetupProblem("CREDIT", null);
        org.mockito.Mockito.verify(shipmentService).portalBookingSetupProblem("TOPAY", null);
    }

    // ------------------------------------------------------------------ issuing an existing pickup's shipment (temporary backfill)

    private PickupRequest openPickup(String no, String reserved, com.courier.modules.pickup.domain.PickupStatus status) {
        PickupRequest p = PickupRequest.builder().pickupNo(no).shipmentNo(reserved).status(status).build();
        p.setId(UUID.randomUUID());
        when(pickups.findByNumberForCustomer(org.mockito.ArgumentMatchers.eq(no), any())).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    @DisplayName("an open pickup gets its shipment with the number it reserved, at the home branch when the pincode has none")
    void issueForPickupUsesReservedNumber() {
        pickupPincodeMapped(Optional.empty());
        var home = branch("BAR", "Baramati");
        homeBranch(home);
        PickupRequest p = openPickup("PU-8", "OCCPL00130007", com.courier.modules.pickup.domain.PickupStatus.REQUESTED);
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("OCCPL00130007").trackingNumber("263").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        var outcome = adapter.issueForPickup(booking(), "PU-8");

        assertThat(outcome.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.BOOKED);
        assertThat(outcome.awbNumber()).isEqualTo("OCCPL00130007");
        var cmd = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.command.PortalShipmentCommand.class);
        org.mockito.Mockito.verify(shipmentService).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().shipmentNumber()).isEqualTo("OCCPL00130007");
        assertThat(cmd.getValue().bookingBranchId()).isEqualTo(home.getId());
        org.mockito.Mockito.verify(pickups).attachPortalShipment(p.getId(), shipment.getId(), "OCCPL00130007", home.getId());
        org.mockito.Mockito.verify(pickups, org.mockito.Mockito.never()).createFromCustomerPortal(any());
    }

    @Test
    @DisplayName("a pickup that already has a shipment reports it; a closed one, a taken number or no branch is refused unchanged")
    void issueForPickupRefusals() {
        PickupRequest done = openPickup("PU-9", "PUN-000004", com.courier.modules.pickup.domain.PickupStatus.BOOKED);
        done.setShipmentId(UUID.randomUUID());
        var already = adapter.issueForPickup(booking(), "PU-9");
        assertThat(already.awbNumber()).isEqualTo("PUN-000004");

        openPickup("PU-10", null, com.courier.modules.pickup.domain.PickupStatus.CANCELLED);
        assertThat(adapter.issueForPickup(booking(), "PU-10").message()).contains("cancelled");

        openPickup("PU-11", "OCCPL00130002", com.courier.modules.pickup.domain.PickupStatus.REQUESTED);
        when(shipmentService.isShipmentNumberInUse(any(), org.mockito.ArgumentMatchers.eq("OCCPL00130002"))).thenReturn(true);
        assertThat(adapter.issueForPickup(booking(), "PU-11").message()).contains("already used");

        pickupPincodeMapped(Optional.empty());
        homeBranch(null);
        openPickup("PU-12", null, com.courier.modules.pickup.domain.PickupStatus.ASSIGNED);
        var none = adapter.issueForPickup(booking(), "PU-12");
        assertThat(none.result()).isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.REJECTED);
        assertThat(none.message()).contains("not mapped to a branch").contains("no home branch");

        assertThat(adapter.issueForPickup(booking(), "PU-404").message()).contains("not found");
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).createFromPortalBooking(any());
    }

    // ------------------------------------------------------------------ the customer's own series for every portal booking

    private com.courier.modules.customerportal.rates.domain.BookingRequest portalBooking() {
        var b = booking();
        return new com.courier.modules.customerportal.rates.domain.BookingRequest(b.companyId(), b.customerId(), b.reference(),
                b.serviceCode(), b.rate(), b.pickup(), b.delivery(), b.contents(), b.customerTotal(), b.charges(), b.chargeableWeightKg(),
                null, null, null, false, null, true);
    }

    private void customerCode(String code) {
        var c = new com.courier.modules.customer.domain.Customer();
        c.setCustomerCode(code);
        when(customers.findActiveBusinessCustomer(any(), any())).thenReturn(Optional.of(c));
    }

    @Test
    @DisplayName("a portal booking without a number of its own is numbered from the customer's series (OCCPL00131)")
    void portalBookingUsesCustomerSeries() {
        pickupPincodeMapped(Optional.of(branch("PUN", "Pune HQ")));
        customerCode("OCCPL0013");
        when(shipmentService.nextCustomerShipmentNumber(any(), any(), org.mockito.ArgumentMatchers.eq("OCCPL0013"))).thenReturn("OCCPL00131");
        pickup("PU-20");
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("OCCPL00131").trackingNumber("270").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        assertThat(adapter.book(portalBooking()).awbNumber()).isEqualTo("OCCPL00131");
        var cmd = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.command.PortalShipmentCommand.class);
        org.mockito.Mockito.verify(shipmentService).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().shipmentNumber()).isEqualTo("OCCPL00131");
    }

    @Test
    @DisplayName("a Shipment No entered on the bulk sheet is the shipment number; the customer's series is not used")
    void sheetShipmentNoWinsOverSeries() {
        pickupPincodeMapped(Optional.of(branch("PUN", "Pune HQ")));
        customerCode("OCCPL0013");
        PickupRequest p = pickup("PU-30");
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("ABC12345").trackingNumber("280").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);
        var typed = portalBooking().withShipmentNumber("ABC12345");   // a portal booking (series on) with the sheet's own number

        var outcome = adapter.book(typed);

        assertThat(outcome.awbNumber()).isEqualTo("ABC12345");
        var cmd = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.command.PortalShipmentCommand.class);
        org.mockito.Mockito.verify(shipmentService).createFromPortalBooking(cmd.capture());
        assertThat(cmd.getValue().shipmentNumber()).isEqualTo("ABC12345");
        org.mockito.Mockito.verify(pickups).reserveShipmentNo(p.getId(), "ABC12345");
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).nextCustomerShipmentNumber(any(), any(), any());
    }

    @Test
    @DisplayName("an entered Shipment No with no branch yet stays reserved on the pickup; the series is still not used")
    void sheetShipmentNoKeptOnPickupWithoutBranch() {
        pickupPincodeMapped(Optional.empty());
        homeBranch(null);
        PickupRequest p = pickup("PU-31");

        var outcome = adapter.book(portalBooking().withShipmentNumber("ABC12346"));

        assertThat(outcome.awbNumber()).isNull();
        assertThat(outcome.message()).contains("books it as shipment ABC12346");
        org.mockito.Mockito.verify(pickups).reserveShipmentNo(p.getId(), "ABC12346");
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).nextCustomerShipmentNumber(any(), any(), any());
    }

    @Test
    @DisplayName("a staff-side request (customerSeries false) keeps the branch's own number")
    void staffRequestKeepsBranchNumber() {
        pickupPincodeMapped(Optional.of(branch("PUN", "Pune HQ")));
        customerCode("OCCPL0013");
        pickup("PU-21");
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("PUN-000010").trackingNumber("271").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        adapter.book(booking());

        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).nextCustomerShipmentNumber(any(), any(), any());
    }

    @Test
    @DisplayName("an old pickup without a reserved number takes the series when issued, and none is used up while there is no branch")
    void issueForPickupTakesSeriesOnlyWithABranch() {
        pickupPincodeMapped(Optional.empty());
        var c = new com.courier.modules.customer.domain.Customer();
        c.setCustomerCode("OCCPL0013");
        when(customers.findActiveBusinessCustomer(any(), any())).thenReturn(Optional.of(c));
        openPickup("PU-22", null, com.courier.modules.pickup.domain.PickupStatus.REQUESTED);

        assertThat(adapter.issueForPickup(portalBooking(), "PU-22").result())
                .isEqualTo(com.courier.modules.customerportal.rates.domain.BookingOutcome.Result.REJECTED);
        org.mockito.Mockito.verify(shipmentService, org.mockito.Mockito.never()).nextCustomerShipmentNumber(any(), any(), any());

        var home = branch("BAR", "Baramati");
        c.setHomeBranchId(home.getId());
        when(branchMappings.findBranchInCompany(home.getId())).thenReturn(Optional.of(home));
        when(shipmentService.nextCustomerShipmentNumber(any(), any(), org.mockito.ArgumentMatchers.eq("OCCPL0013"))).thenReturn("OCCPL00132");
        var shipment = com.courier.modules.shipment.domain.Shipment.builder().shipmentNumber("OCCPL00132").trackingNumber("272").build();
        shipment.setId(UUID.randomUUID());
        when(shipmentService.createFromPortalBooking(any())).thenReturn(shipment);

        assertThat(adapter.issueForPickup(portalBooking(), "PU-22").awbNumber()).isEqualTo("OCCPL00132");
    }

    @Test
    @DisplayName("labels are never downloaded from OCCPL; the portal prints them")
    void noLabels() {
        assertThat(adapter.label(new ShipmentRef(null, null, null, "PU-7", null, null)).available()).isFalse();
        assertThat(adapter.labelHosts()).isEmpty();
    }

    @Test
    @DisplayName("volumetric weight for the customer's card: every package, by the customer's CFT, else the service type's divisor, else 5000")
    void volumetricForTheRateCard() {
        RateRequest r = new RateRequest(UUID.randomUUID(), UUID.randomUUID(), "411016", "110001", new BigDecimal("2"),
                new BigDecimal("40"), new BigDecimal("40"), new BigDecimal("40"), 2, new BigDecimal("5000"), RateRequest.PaymentMode.PREPAID);
        var surface = new com.courier.modules.master.domain.ServiceType();
        surface.setVolumetricDivisor(4000);

        assertThat(adapter.volumetricKg(r, null, null)).isEqualByComparingTo("25.6");
        assertThat(adapter.volumetricKg(r, surface, null)).isEqualByComparingTo("32");

        var charges = mock(com.courier.modules.charge.application.BookingChargeService.class);
        when(charges.cft(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(2000);
        adapter.setBookingCharges(charges);
        assertThat(adapter.volumetricKg(r, surface, null)).isEqualByComparingTo("64");

        // The customer's minimum counts when it is more than the volumetric weight.
        assertThat(adapter.volumetricKg(r, surface, null)).isEqualByComparingTo("64");
        when(charges.minWeight(any(), any(), any())).thenReturn(new BigDecimal("80"));
        assertThat(adapter.volumetricKg(r, surface, null)).isEqualByComparingTo("80");
    }
}
