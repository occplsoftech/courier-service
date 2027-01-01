package com.courier.modules.tariff.application;

import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PincodeLocation;
import com.courier.modules.master.domain.NetworkCoverage;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.tariff.application.TariffRateCardService.CardInput;
import com.courier.modules.tariff.application.TariffRateCardService.ChargeInput;
import com.courier.modules.tariff.application.TariffRateCardService.LaneInput;
import com.courier.modules.tariff.application.TariffRateCardService.RateCardDetail;
import com.courier.modules.tariff.application.TariffRateCardService.SlabInput;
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
import com.courier.modules.tariff.domain.TotalRounding;
import com.courier.modules.tariff.domain.ZoneUsage;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Rate cards end to end over in-memory "saved" lists: creating a card, saving lanes, charges, activation rules, and a
 * quote from pickup and delivery pincodes through the real calculator.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TariffRateCardServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MAHARASHTRA = UUID.randomUUID();
    private static final UUID MP = UUID.randomUUID();

    @Mock private TariffRateCardRepository cards;
    @Mock private TariffRateSlabRepository slabs;
    @Mock private TariffChargeRuleRepository charges;
    @Mock private TariffZoneRepository zones;
    @Mock private TariffZoneService zoneService;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PincodeService pincodeService;
    @Mock private AuditService auditService;

    private TariffRateCardServiceImpl service;
    private TariffQuoteServiceImpl quotes;
    private final List<TariffRateCard> savedCards = new ArrayList<>();
    private final List<TariffRateSlab> savedSlabs = new ArrayList<>();
    private final List<TariffChargeRule> savedCharges = new ArrayList<>();
    private final Map<UUID, TariffZone> zoneById = new HashMap<>();

    private TariffZone pune;
    private TariffZone central;
    private TariffZone kerala;
    private ServiceType air;
    private final ServiceType surface = new ServiceType();
    private PackageType doc;
    private PackageType nondoc;

    @BeforeEach
    void setUp() {
        service = new TariffRateCardServiceImpl(cards, slabs, charges, zones, serviceTypeService, packageTypeService, auditService);
        quotes = new TariffQuoteServiceImpl(zoneService, cards, slabs, charges, serviceTypeService, packageTypeService, pincodeService,
                new com.courier.modules.pricing.application.PricingProperties(), zones);
        CompanyContext.setCompanyId(COMPANY);

        pune = zone("PUNE", ZoneUsage.BOTH);
        central = zone("CENTRAL", ZoneUsage.TO);
        kerala = zone("KERALA", ZoneUsage.TO);
        air = new ServiceType();
        air.setCode("AIR");
        surface.setCode("SURFACE");
        surface.setName("Surface");
        surface.setDeliveryDays(4);
        doc = new PackageType();
        doc.setCode("DOC");
        doc.setDocumentType(true);
        nondoc = new PackageType();
        nondoc.setCode("NONDOC");
        when(serviceTypeService.getById(any())).thenAnswer(i -> {
            if (air.getId().equals(i.getArgument(0))) return air;
            if (surface.getId().equals(i.getArgument(0))) return surface;
            throw new ResourceNotFoundException("ServiceType", i.getArgument(0));
        });
        when(packageTypeService.getById(any())).thenAnswer(i -> {
            UUID id = i.getArgument(0);
            if (doc.getId().equals(id)) return doc;
            if (nondoc.getId().equals(id)) return nondoc;
            throw new ResourceNotFoundException("PackageType", id);
        });

        when(zones.findByIdWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> Optional.ofNullable(zoneById.get(i.<UUID>getArgument(0))));
        when(zones.findAllWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> i.<Collection<UUID>>getArgument(0).stream()
                .map(zoneById::get).filter(java.util.Objects::nonNull).toList());

        when(cards.save(any(TariffRateCard.class))).thenAnswer(i -> keep(savedCards, i.getArgument(0)));
        when(cards.findByIdWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> live(savedCards).stream()
                .filter(c -> c.getId().equals(i.getArgument(0))).findFirst());
        when(cards.existsByCode(eq(COMPANY), any(), any())).thenAnswer(i -> live(savedCards).stream()
                .anyMatch(c -> c.getCode().equals(i.getArgument(1)) && !c.getId().equals(i.getArgument(2))));
        when(cards.findByFromZone(eq(COMPANY), any(), any())).thenAnswer(i -> live(savedCards).stream()
                .filter(c -> c.getCustomerId() == null)
                .filter(c -> c.getFromZoneId().equals(i.getArgument(1)) && c.getStatus() == i.getArgument(2)).toList());
        when(cards.findByCustomer(eq(COMPANY), any(), any(), any())).thenAnswer(i -> live(savedCards).stream()
                .filter(c -> i.getArgument(1).equals(c.getCustomerId()))
                .filter(c -> i.getArgument(2) == null || c.getFromZoneId().equals(i.getArgument(2)))
                .filter(c -> i.getArgument(3) == null || c.getStatus() == i.getArgument(3)).toList());

        when(slabs.save(any(TariffRateSlab.class))).thenAnswer(i -> keep(savedSlabs, i.getArgument(0)));
        when(slabs.findByCard(eq(COMPANY), any())).thenAnswer(i -> live(savedSlabs).stream()
                .filter(s -> s.getRateCardId().equals(i.getArgument(1))).toList());
        when(slabs.findLaneAt(any(), any(), any(), any(), any(), any(), any(), any())).thenCallRealMethod();
        when(slabs.findLane(eq(COMPANY), any(), any(), any(), any())).thenAnswer(i -> live(savedSlabs).stream()
                .filter(s -> s.getRateCardId().equals(i.getArgument(1)) && s.getToZoneId().equals(i.getArgument(2))
                        && s.getServiceTypeId().equals(i.getArgument(3)) && s.getPackageTypeId().equals(i.getArgument(4)))
                .sorted(java.util.Comparator.comparing(TariffRateSlab::getWeightFromKg)).toList());

        when(charges.save(any(TariffChargeRule.class))).thenAnswer(i -> keep(savedCharges, i.getArgument(0)));
        when(charges.findByCard(eq(COMPANY), any())).thenAnswer(i -> live(savedCharges).stream()
                .filter(r -> r.getRateCardId().equals(i.getArgument(1))).toList());
        when(charges.findByIdWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> live(savedCharges).stream()
                .filter(r -> r.getId().equals(i.getArgument(0))).findFirst());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private TariffZone zone(String code, ZoneUsage usage) {
        TariffZone z = TariffZone.builder().code(code).name(code).zoneUsage(usage).build();
        z.setCompanyId(COMPANY);
        zoneById.put(z.getId(), z);
        return z;
    }

    private static <T extends com.courier.shared.domain.CompanyOwnedEntity> T keep(List<T> list, T entity) {
        if (list.stream().noneMatch(x -> x == entity)) {
            entity.setCompanyId(COMPANY);
            list.add(entity);
        }
        return entity;
    }

    private static <T extends com.courier.shared.domain.CompanyOwnedEntity> List<T> live(List<T> list) {
        return list.stream().filter(x -> !x.isDeleted()).toList();
    }

    private CardInput cardInput(String code, TariffZone from, LocalDate start, LocalDate end) {
        return new CardInput(code, "Pune cash", from.getId(), start, end, null, null, null, null);
    }

    private LaneInput airDocToCentral(String perKg) {
        return new LaneInput(central.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("0.5"), SlabRateType.FIXED, new BigDecimal("200"), null),
                new SlabInput(new BigDecimal("0.501"), BigDecimal.ONE, SlabRateType.FIXED, new BigDecimal("200"), null),
                new SlabInput(new BigDecimal("1.001"), new BigDecimal("99"), SlabRateType.PER_EXTRA_KG, new BigDecimal(perKg), null)));
    }

    private ChargeInput fuel(String percent, UUID serviceTypeId) {
        return new ChargeInput("fuel", "Fuel surcharge", null, serviceTypeId, null, null, ChargeCalcMethod.PERCENT_OF_FREIGHT,
                new BigDecimal(percent), null, null, null, null, null);
    }

    private RateCardDetail activeCard() {
        RateCardDetail card = service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2025, 4, 1), null));
        service.saveLane(card.card().getId(), airDocToCentral("200"));
        return service.activate(card.card().getId());
    }

    @Test
    @DisplayName("the Rate Cards list filters by owner: COMPANY by default, CUSTOMER or ALL; anything else is refused")
    void searchByOwner() {
        when(cards.searchByOwner(any(), any(), any(), any(), any())).thenReturn(java.util.List.of());
        service.search(null, null, "Pune");
        org.mockito.Mockito.verify(cards).searchByOwner(COMPANY, null, null, "%pune%", "COMPANY");
        service.search(null, null, null, "customer");
        org.mockito.Mockito.verify(cards).searchByOwner(COMPANY, null, null, null, "CUSTOMER");
        service.search(null, null, null, "all");
        org.mockito.Mockito.verify(cards).searchByOwner(COMPANY, null, null, null, "ALL");
        assertThatThrownBy(() -> service.search(null, null, null, "OTHERS"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("ALL, COMPANY or CUSTOMER");
    }

    @Test
    @DisplayName("a new card starts inactive with GST 18% and rupee rounding")
    void create() {
        RateCardDetail d = service.create(cardInput("pune cash", pune, LocalDate.of(2025, 4, 1), null));

        assertThat(d.card().getCode()).isEqualTo("PUNE_CASH");
        assertThat(d.card().getStatus()).isEqualTo(TariffStatus.INACTIVE);
        assertThat(d.card().getGstPercent()).isEqualByComparingTo("18");
        assertThat(d.card().getTotalRounding()).isEqualTo(TotalRounding.NEAREST_RUPEE);
        assertThat(d.labels()).containsEntry(pune.getId(), "PUNE");
    }

    @Test
    @DisplayName("a card's from zone must be a FROM or BOTH zone, and codes are unique")
    void createRefused() {
        assertThatThrownBy(() -> service.create(cardInput("X1", central, LocalDate.of(2025, 4, 1), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("to zone only");
        service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2025, 4, 1), null));
        assertThatThrownBy(() -> service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2027, 4, 1), null)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    @DisplayName("saving a lane replaces all its slabs")
    void saveLaneReplaces() {
        RateCardDetail card = service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2025, 4, 1), null));
        service.saveLane(card.card().getId(), airDocToCentral("200"));
        RateCardDetail d = service.saveLane(card.card().getId(), airDocToCentral("180"));

        assertThat(d.slabs()).hasSize(3);
        assertThat(d.slabs().get(2).getRate()).isEqualByComparingTo("180");
        assertThat(d.labels()).containsEntry(central.getId(), "CENTRAL").containsEntry(air.getId(), "AIR").containsEntry(doc.getId(), "DOC");
    }

    @Test
    @DisplayName("a lane to a FROM-only zone, or for an unknown service type, is refused")
    void laneRefused() {
        TariffZone origin = zone("PUNE_ORIGIN", ZoneUsage.FROM);
        RateCardDetail card = service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2025, 4, 1), null));
        LaneInput lane = airDocToCentral("200");

        assertThatThrownBy(() -> service.saveLane(card.card().getId(),
                new LaneInput(origin.getId(), lane.serviceTypeId(), lane.packageTypeId(), lane.slabs())))
                .hasMessageContaining("from zone only");
        assertThatThrownBy(() -> service.saveLane(card.card().getId(),
                new LaneInput(central.getId(), UUID.randomUUID(), lane.packageTypeId(), lane.slabs())))
                .hasMessageContaining("No such service type");
        assertThat(savedSlabs).isEmpty();
    }

    @Test
    @DisplayName("activation needs rates and no other active card of the same from zone on the same dates")
    void activation() {
        RateCardDetail empty = service.create(cardInput("EMPTY", pune, LocalDate.of(2025, 4, 1), null));
        assertThatThrownBy(() -> service.activate(empty.card().getId())).hasMessageContaining("Add at least one rate");

        activeCard();
        RateCardDetail next = service.create(cardInput("PUNE_2026", pune, LocalDate.of(2026, 4, 1), null));
        service.saveLane(next.card().getId(), airDocToCentral("220"));
        assertThatThrownBy(() -> service.activate(next.card().getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("PUNE_CASH is already active");
    }

    @Test
    @DisplayName("two charges with the same code and filters are refused; a narrower one is fine")
    void chargeDuplicates() {
        RateCardDetail card = service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2025, 4, 1), null));
        service.addCharge(card.card().getId(), fuel("10", null));

        assertThatThrownBy(() -> service.addCharge(card.card().getId(), fuel("12", null)))
                .isInstanceOf(DuplicateResourceException.class);
        RateCardDetail d = service.addCharge(card.card().getId(), fuel("15", air.getId()));
        assertThat(d.charges()).extracting(TariffChargeRule::getChargeCode).containsExactly("FUEL", "FUEL");

        UUID first = d.charges().get(0).getId();
        assertThat(service.updateCharge(card.card().getId(), first, fuel("11", null)).charges())
                .extracting(r -> r.getChargeValue().stripTrailingZeros().toPlainString()).contains("11");
        assertThat(service.deleteCharge(card.card().getId(), first).charges()).hasSize(1);
    }

    @Test
    @DisplayName("deleting a card deletes its slabs and charges")
    void deleteCard() {
        RateCardDetail card = activeCard();
        service.addCharge(card.card().getId(), fuel("10", null));

        service.delete(card.card().getId());

        assertThat(live(savedCards)).isEmpty();
        assertThat(live(savedSlabs)).isEmpty();
        assertThat(live(savedCharges)).isEmpty();
    }

    // ------------------------------------------------------------ quote

    private void pincodes() {
        when(zoneService.resolve(eq("411030"), eq(ZoneUsage.FROM))).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        when(zoneService.resolve(eq("462001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(central, MP)));
        when(zoneService.resolve(eq("682001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(kerala, UUID.randomUUID())));
        when(pincodeService.location("462001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null, true, true, false)));
        when(pincodeService.location("682001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null, true, false, false)));
    }

    private static TariffZoneService.Resolution resolution(TariffZone zone, UUID stateId) {
        TariffZoneView.LocationView place = new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE,
                stateId, "State", null, null, null, null, "000000");
        return new TariffZoneService.Resolution(zone, place, place);
    }

    private TariffQuoteService.QuoteInput quoteInput(String to, String kg, boolean cod) {
        return new TariffQuoteService.QuoteInput("411030", to, air.getId(), doc.getId(), new BigDecimal(kg),
                null, null, null, null, null, cod, LocalDate.of(2025, 6, 1));
    }

    @Test
    @DisplayName("quote: the Region's zone first; no rate there → the pincode's Zone (owner's rule)")
    void quoteFallsBackToPincodeZone() {
        activeCard(); // has a lane to CENTRAL only
        pincodes();
        TariffZone restOfIndia = zone("REST_OF_INDIA", ZoneUsage.TO);
        when(zoneService.resolve(eq("462002"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(restOfIndia, MP)));
        when(pincodeService.location("462002")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "CENTRAL")));
        when(zones.findActiveByCode(COMPANY, "CENTRAL")).thenReturn(List.of(central));

        TariffQuoteService.Quote q = quotes.quote(quoteInput("462002", "2.3", false));

        assertThat(q.to().zone().getCode()).isEqualTo("CENTRAL");
        assertThat(q.price().freight().amount()).isEqualByComparingTo("600");

        // A pincode whose Zone has no rate either is still refused, naming both zones looked up.
        TariffZone south = zone("SOUTH", ZoneUsage.TO);
        when(zones.findActiveByCode(COMPANY, "SOUTH")).thenReturn(List.of(south));
        when(pincodeService.location("462002")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "SOUTH")));
        assertThatThrownBy(() -> quotes.quote(quoteInput("462002", "2.3", false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("rate to zone REST_OF_INDIA or SOUTH.");
    }

    @Test
    @DisplayName("quote: a card that prices the Region does not borrow the zone's rate for a service it leaves out (no Air inside Maharashtra)")
    void quoteNoZoneFallbackWhenCardPricesRegion() {
        activeCard(); // has an Air lane to CENTRAL only
        pincodes();
        TariffZone maharashtra = zone("MAHARASHTRA", ZoneUsage.BOTH);
        when(zoneService.resolve(eq("413001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(maharashtra, MAHARASHTRA)));
        when(pincodeService.location("413001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "CENTRAL")));
        when(zones.findActiveByCode(COMPANY, "CENTRAL")).thenReturn(List.of(central));
        // The card has rates to MAHARASHTRA (e.g. Surface), just none for Air.
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(maharashtra.getId()))).thenReturn(true);

        assertThatThrownBy(() -> quotes.quote(quoteInput("413001", "2", false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("MAHARASHTRA");

        // The same pincode on a card with no MAHARASHTRA rate at all is priced by its zone, as before.
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(maharashtra.getId()))).thenReturn(false);
        assertThat(quotes.quote(quoteInput("413001", "2", false)).to().zone().getCode()).isEqualTo("CENTRAL");
    }

    @Test
    @DisplayName("quote: REST_OF_INDIA is filled in per service — a service the card has only to the zone takes the zone's rate, once")
    void restOfIndiaFilledPerServiceFromZone() {
        RateCardDetail company = activeCard(); // AIR DOC to CENTRAL
        TariffZone restOfIndia = zone("REST_OF_INDIA", ZoneUsage.TO);
        // The card prices SURFACE to REST_OF_INDIA and AIR only to CENTRAL.
        service.saveLane(company.card().getId(), new LaneInput(restOfIndia.getId(), surface.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("90"), null))));
        pincodes();
        when(zoneService.resolve(eq("462002"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(restOfIndia, MP)));
        when(pincodeService.location("462002")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "CENTRAL")));
        when(zones.findActiveByCode(COMPANY, "CENTRAL")).thenReturn(List.of(central));
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(restOfIndia.getId()))).thenReturn(true);

        // AIR: the card has no AIR to REST_OF_INDIA, so the zone's (CENTRAL) rate.
        TariffQuoteService.Quote airQuote = quotes.quote(quoteInput("462002", "2.3", false));
        assertThat(airQuote.to().zone().getCode()).isEqualTo("CENTRAL");
        // SURFACE: the Region's rate.
        TariffQuoteService.Quote surfaceQuote = quotes.quote(new TariffQuoteService.QuoteInput("411030", "462002", surface.getId(),
                doc.getId(), new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1)));
        assertThat(surfaceQuote.to().zone().getCode()).isEqualTo("REST_OF_INDIA");
        assertThat(surfaceQuote.price().freight().amount()).isEqualByComparingTo("90");

        // All services: each once, SURFACE from the Region and AIR from the zone.
        TariffQuoteService.Options all = quotes.quoteAll(new TariffQuoteService.QuoteInput("411030", "462002", null, null,
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1)));
        assertThat(all.quotes()).extracting(x -> x.serviceTypeCode() + "/" + x.to().zone().getCode())
                .containsExactlyInAnyOrder("SURFACE/REST_OF_INDIA", "AIR/CENTRAL");
    }

    @Test
    @DisplayName("quote: pickup pincode picks the card, delivery pincode the lane; freight + fuel + IGST across states")
    void quote() {
        RateCardDetail card = activeCard();
        service.addCharge(card.card().getId(), fuel("10", null));
        pincodes();

        TariffQuoteService.Quote q = quotes.quote(quoteInput("462001", "2.3", false));

        assertThat(q.card().getCode()).isEqualTo("PUNE_CASH");
        assertThat(q.to().zone().getCode()).isEqualTo("CENTRAL");
        assertThat(q.price().freight().amount()).isEqualByComparingTo("600");
        assertThat(q.price().charges()).singleElement().satisfies(c -> assertThat(c.amount()).isEqualByComparingTo("60"));
        assertThat(q.price().taxes()).singleElement().satisfies(t -> assertThat(t.code()).isEqualTo("IGST"));
        assertThat(q.price().total()).isEqualByComparingTo("779");
    }

    @Test
    @DisplayName("quote refusals: no rate for the lane, COD where it is not available, no card on that date")
    void quoteRefused() {
        activeCard();
        pincodes();

        assertThatThrownBy(() -> quotes.quote(quoteInput("682001", "1", false)))
                .hasMessageContaining("has no AIR DOC rate to zone KERALA");
        assertThatThrownBy(() -> quotes.quote(quoteInput("682001", "1", true)))
                .hasMessageContaining("Cash on delivery is not available");
        assertThatThrownBy(() -> quotes.quote(new TariffQuoteService.QuoteInput("411030", "462001", air.getId(), doc.getId(),
                BigDecimal.ONE, null, null, null, null, null, false, LocalDate.of(2024, 1, 1))))
                .hasMessageContaining("No active rate card for from zone PUNE on 2024-01-01");
    }

    @Test
    @DisplayName("quote: the pincode's document coverage decides serviceability, ODA and delivery days for a document lane")
    void quoteUsesNetworkCoverage() {
        activeCard();
        pincodes();
        // The lane ships documents, so the document network's coverage counts, not surface or air.
        when(pincodeService.location("462001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, new NetworkCoverage(true, true, 48), new NetworkCoverage(false, null, null),
                new NetworkCoverage(false, null, null))));

        TariffQuoteService.Quote q = quotes.quote(quoteInput("462001", "2.3", false));

        assertThat(q.oda()).isTrue();
        assertThat(q.tatHours()).isEqualTo(48);
        assertThat(q.deliveryDays()).isEqualTo(2);

        when(pincodeService.location("462001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, new NetworkCoverage(false, null, null), null, null)));
        com.courier.modules.master.application.PincodeDemandLog demand =
                org.mockito.Mockito.mock(com.courier.modules.master.application.PincodeDemandLog.class);
        ((TariffQuoteServiceImpl) quotes).setDemand(demand);
        assertThatThrownBy(() -> quotes.quote(quoteInput("462001", "2.3", false)))
                .hasMessageContaining("Document service does not deliver to pincode 462001");
        // Asked for by name, then as "every service" with nothing left to offer.
        assertThat(quotes.quoteAll(quoteInput("462001", "2.3", false)).quotes()).isEmpty();
        org.mockito.Mockito.verify(demand, org.mockito.Mockito.atLeast(2)).missed("462001", null,
                com.courier.modules.master.domain.ServiceNetwork.DOCUMENT, null, null);

        when(pincodeService.location("499998")).thenReturn(Optional.empty());
        when(zoneService.resolve(eq("499998"), eq(ZoneUsage.TO))).thenThrow(new com.courier.shared.exception.BusinessRuleException("not on file"));
        assertThatThrownBy(() -> quotes.quote(quoteInput("499998", "1", false))).hasMessageContaining("not on file");
        org.mockito.Mockito.verify(demand).missed("499998", null, null, null, null);
    }

    private LaneInput parcels(ServiceType service, String fixed, String perKg) {
        return new LaneInput(central.getId(), service.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), BigDecimal.ONE, SlabRateType.FIXED, new BigDecimal(fixed), null),
                new SlabInput(new BigDecimal("1.001"), new BigDecimal("50"), SlabRateType.PER_EXTRA_KG, new BigDecimal(perKg), null)));
    }

    @Test
    @DisplayName("quoteIfApplies: empty when the pickup pincode is in no from zone or its zone has no card on the date")
    void quoteIfApplies() {
        activeCard();
        pincodes();
        when(zoneService.resolve(eq("999999"), eq(ZoneUsage.FROM))).thenReturn(Optional.empty());

        assertThat(quotes.quoteIfApplies(new TariffQuoteService.QuoteInput("999999", "462001", air.getId(), doc.getId(),
                BigDecimal.ONE, null, null, null, null, null, false, LocalDate.of(2025, 6, 1)))).isEmpty();
        assertThat(quotes.quoteIfApplies(new TariffQuoteService.QuoteInput("411030", "462001", air.getId(), doc.getId(),
                BigDecimal.ONE, null, null, null, null, null, false, LocalDate.of(2024, 1, 1)))).isEmpty();
        assertThat(quotes.quoteIfApplies(quoteInput("462001", "1", false))).get()
                .satisfies(q -> assertThat(q.price().freight().amount()).isEqualByComparingTo("200"));
        // Once the card applies, a missing lane is refused rather than skipped.
        assertThatThrownBy(() -> quotes.quoteIfApplies(quoteInput("682001", "1", false))).hasMessageContaining("has no AIR DOC rate");
    }

    @Test
    @DisplayName("quoteOptions: every parcel service to the delivery zone, cheapest first; documents and too-heavy lanes left out")
    void quoteOptions() {
        RateCardDetail card = activeCard();
        service.saveLane(card.card().getId(), parcels(air, "300", "250"));
        service.saveLane(card.card().getId(), parcels(surface, "150", "60"));
        pincodes();

        List<TariffQuoteService.Quote> options = quotes.quoteOptions(quoteInput("462001", "3", false), false);

        assertThat(options).extracting(TariffQuoteService.Quote::serviceTypeCode).containsExactly("SURFACE", "AIR");
        assertThat(options.get(0).price().freight().amount()).isEqualByComparingTo("270");
        assertThat(options.get(0).deliveryDays()).isEqualTo(4);
        assertThat(quotes.quoteOptions(quoteInput("462001", "60", false), false)).isEmpty();
        assertThat(quotes.quoteOptions(quoteInput("462001", "1", false), true))
                .extracting(TariffQuoteService.Quote::packageTypeCode).containsExactly("DOC");
    }

    @Test
    @DisplayName("box size: parcels on a card without a divisor use the service type's divisor, else the default 5000; documents never")
    void quoteBoxSize() {
        RateCardDetail card = activeCard();
        service.saveLane(card.card().getId(), parcels(air, "300", "250"));
        service.saveLane(card.card().getId(), parcels(surface, "150", "60"));
        surface.setVolumetricDivisor(4000);
        pincodes();

        TariffQuoteService.Options all = quotes.quoteAll(new TariffQuoteService.QuoteInput("411030", "462001", null, null,
                BigDecimal.ONE, new BigDecimal("40"), new BigDecimal("30"), new BigDecimal("30"), 1, null, false,
                LocalDate.of(2025, 6, 1)));

        Map<String, BigDecimal> weight = new HashMap<>();
        all.quotes().forEach(q -> weight.put(q.serviceTypeCode() + " " + q.packageTypeCode(), q.price().chargeableWeightKg()));
        assertThat(weight.get("SURFACE NONDOC")).isEqualByComparingTo("9");
        assertThat(weight.get("AIR NONDOC")).isEqualByComparingTo("8");
        assertThat(weight.get("AIR DOC")).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("volumetricDivisors: every active service type, its own divisor or 5000; a card's own divisor wins")
    void volumetricDivisors() {
        RateCardDetail card = activeCard();
        service.saveLane(card.card().getId(), parcels(surface, "150", "60"));
        ServiceType cargo = new ServiceType();
        cargo.setCode("CARGO");
        cargo.setVolumetricDivisor(2700);
        cargo.setPriority(3);
        surface.setVolumetricDivisor(4500);
        surface.setPriority(1);
        air.setPriority(2);
        when(serviceTypeService.search(any(), any())).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(cargo, air, surface)));
        when(cards.search(eq(COMPANY), any(), eq(TariffStatus.ACTIVE), any())).thenAnswer(i -> live(savedCards).stream()
                .filter(c -> c.getStatus() == TariffStatus.ACTIVE).toList());

        // CARGO has no rate card lane, AIR documents only: listed all the same
        assertThat(quotes.volumetricDivisors()).extracting(TariffQuoteService.ServiceDivisor::serviceTypeCode,
                TariffQuoteService.ServiceDivisor::divisor).containsExactly(org.assertj.core.groups.Tuple.tuple("SURFACE", 4500),
                org.assertj.core.groups.Tuple.tuple("AIR", 5000), org.assertj.core.groups.Tuple.tuple("CARGO", 2700));

        card.card().setVolumetricDivisor(6000);
        assertThat(quotes.volumetricDivisors()).extracting(TariffQuoteService.ServiceDivisor::divisor)
                .containsExactly(6000, 6000, 2700);
    }

    @Test
    @DisplayName("quoteAll: documents and parcels together, cheapest first; too-heavy lanes listed with why; uncovered pickup refused")
    void quoteAll() {
        RateCardDetail card = activeCard();
        service.saveLane(card.card().getId(), parcels(surface, "150", "60"));
        pincodes();
        when(zoneService.resolve(eq("999999"), eq(ZoneUsage.FROM))).thenReturn(Optional.empty());

        TariffQuoteService.Options all = quotes.quoteAll(quoteInput("462001", "3", false));
        assertThat(all.quotes()).extracting(TariffQuoteService.Quote::serviceTypeCode, TariffQuoteService.Quote::packageTypeCode)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("SURFACE", "NONDOC"), org.assertj.core.groups.Tuple.tuple("AIR", "DOC"));
        assertThat(all.unavailable()).isEmpty();

        TariffQuoteService.Options heavy = quotes.quoteAll(quoteInput("462001", "60", false));
        assertThat(heavy.quotes()).extracting(TariffQuoteService.Quote::serviceTypeCode).containsExactly("AIR");
        assertThat(heavy.unavailable()).singleElement().satisfies(u -> {
            assertThat(u.serviceTypeCode()).isEqualTo("SURFACE");
            assertThat(u.reason()).contains("above this rate's limit of 50 kg");
        });

        assertThatThrownBy(() -> quotes.quoteAll(new TariffQuoteService.QuoteInput("999999", "462001", null, null,
                BigDecimal.ONE, null, null, null, null, null, false, LocalDate.of(2025, 6, 1))))
                .hasMessageContaining("No from zone covers pickup pincode 999999");
    }

    // ------------------------------------------------- a business customer's own card (V183)

    private static final UUID CUSTOMER = UUID.randomUUID();

    /** The customer's own card for PUNE, active, with one AIR DOC lane to CENTRAL at a lower rate. */
    private TariffRateCard customerCard(String perKg) {
        TariffRateCard c = TariffRateCard.builder().customerId(CUSTOMER).code("CUST-A-PUNE").name("A rates")
                .fromZoneId(pune.getId()).effectiveFrom(LocalDate.of(2025, 4, 1)).status(TariffStatus.INACTIVE).build();
        c.applyInvariants();
        cards.save(c);
        service.saveLane(c.getId(), new LaneInput(central.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("0.5"), SlabRateType.FIXED, new BigDecimal("60"), null),
                new SlabInput(new BigDecimal("0.501"), new BigDecimal("99"), SlabRateType.PER_EXTRA_KG, new BigDecimal(perKg),
                        new BigDecimal("0.5")))));
        service.activate(c.getId());
        return c;
    }

    private void businessRates(boolean on) {
        com.courier.modules.customer.application.CustomerPortalLookup lookup =
                org.mockito.Mockito.mock(com.courier.modules.customer.application.CustomerPortalLookup.class);
        when(lookup.usesBusinessRates(COMPANY, CUSTOMER)).thenReturn(on);
        quotes.setCustomerLookup(lookup);
    }

    private TariffQuoteService.QuoteInput customerQuote(UUID serviceTypeId, UUID packageTypeId, String kg, Integer pieces) {
        return new TariffQuoteService.QuoteInput("411030", "462001", serviceTypeId, packageTypeId, new BigDecimal(kg),
                null, null, null, pieces, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);
    }

    @Test
    @DisplayName("customer card: their lane prices first (per extra 500 g); the company card covers what theirs lacks")
    void customerCardFirst() {
        activeCard();
        TariffRateCard own = customerCard("100");
        businessRates(true);
        pincodes();

        // 1.2 kg, a document: 60 up to 0.5 kg + 2 steps of 0.5 kg × 100.
        TariffQuoteService.Quote q = quotes.quote(customerQuote(air.getId(), doc.getId(), "1.2", null));
        assertThat(q.card().getId()).isEqualTo(own.getId());
        assertThat(q.price().freight().amount()).isEqualByComparingTo("260");
        assertThat(q.price().freight().basis()).contains("per extra 0.5 kg");

        // The same customer without business rates: the company card.
        businessRates(false);
        assertThat(quotes.quote(customerQuote(air.getId(), doc.getId(), "1.2", null)).card().getCode()).isEqualTo("PUNE_CASH");
    }

    @Test
    @DisplayName("customer card: a lane it lacks is priced from the company's cash card (owner, 2026-12-17)")
    void customerCardFallsBackToCashCard() {
        RateCardDetail company = activeCard();
        service.saveLane(company.card().getId(), new LaneInput(central.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("150"), null))));
        customerCard("100");
        businessRates(true);
        pincodes();

        // Their card has no SURFACE lane: the company's cash card prices it.
        TariffQuoteService.Quote surfaceQuote = quotes.quote(customerQuote(surface.getId(), nondoc.getId(), "2", null));
        assertThat(surfaceQuote.card().getCode()).isEqualTo("PUNE_CASH");
        assertThat(surfaceQuote.price().freight().amount()).isEqualByComparingTo("150");
        // Their own AIR lane still prices AIR; the cash card fills in SURFACE.
        TariffQuoteService.Options all = quotes.quoteAll(customerQuote(null, null, "1", null));
        assertThat(all.quotes()).extracting(x -> x.serviceTypeCode() + "/" + x.card().getCode())
                .contains("AIR/CUST-A-PUNE", "SURFACE/PUNE_CASH")
                .doesNotContain("AIR/PUNE_CASH");

        // Without business rates the company card prices everything, as before.
        businessRates(false);
        assertThat(quotes.quote(customerQuote(surface.getId(), nondoc.getId(), "2", null)).card().getCode()).isEqualTo("PUNE_CASH");
    }

    @Test
    @DisplayName("customer card: a pickup with no card from its Region is priced from the card for its Zone (reverse pickup CENTRAL → PUNE)")
    void customerCardFromPickupZone() {
        TariffZone restOfIndia = zone("REST_OF_INDIA", ZoneUsage.BOTH);
        TariffZone centralFrom = zone("CENTRAL", ZoneUsage.BOTH);
        TariffRateCard reverse = TariffRateCard.builder().customerId(CUSTOMER).code("CUST-A-CENTRAL").name("A rates")
                .fromZoneId(centralFrom.getId()).effectiveFrom(LocalDate.of(2025, 4, 1)).status(TariffStatus.INACTIVE).build();
        reverse.applyInvariants();
        cards.save(reverse);
        service.saveLane(reverse.getId(), new LaneInput(pune.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("75"), null))));
        service.activate(reverse.getId());
        when(zoneService.resolve(eq("462001"), eq(ZoneUsage.FROM))).thenReturn(Optional.of(resolution(restOfIndia, MP)));
        when(zoneService.resolve(eq("411030"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        when(pincodeService.location("462001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "CENTRAL")));
        when(pincodeService.location("411030")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false)));
        when(zones.findActiveByCode(COMPANY, "CENTRAL")).thenReturn(List.of(centralFrom));
        TariffQuoteService.QuoteInput pickup = new TariffQuoteService.QuoteInput("462001", "411030", air.getId(), doc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);

        businessRates(true);
        TariffQuoteService.Quote q = quotes.quote(pickup);
        assertThat(q.card().getId()).isEqualTo(reverse.getId());
        assertThat(q.from().zone().getCode()).isEqualTo("CENTRAL");
        assertThat(q.price().freight().amount()).isEqualByComparingTo("75");

        // Not on business rates: no card from the pickup's Region, so no rate.
        businessRates(false);
        assertThatThrownBy(() -> quotes.quote(pickup)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No active rate card for from zone REST_OF_INDIA or CENTRAL");
        assertThat(quotes.hasCustomerCard("462001", LocalDate.of(2025, 6, 1), CUSTOMER)).isFalse();
        businessRates(true);
        assertThat(quotes.hasCustomerCard("462001", LocalDate.of(2025, 6, 1), CUSTOMER)).isTrue();
        assertThat(quotes.hasCustomerCard("462001", LocalDate.of(2025, 6, 1), null)).isFalse();
    }

    @Test
    @DisplayName("customer card, on by default: PUNE → CENTRAL also prices CENTRAL → PUNE, before the cash card (owner, 2026-12-29)")
    void customerCardUsedBackwards() {
        TariffZone centralFrom = zone("CENTRAL_FROM", ZoneUsage.BOTH);
        cashCard("CENTRAL_CASH", centralFrom, "999");
        TariffRateCard own = customerCard("100");
        businessRates(true);
        pincodes();
        when(zoneService.resolve(eq("462001"), eq(ZoneUsage.FROM))).thenReturn(Optional.of(resolution(centralFrom, MP)));
        when(zoneService.resolve(eq("411030"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        when(pincodeService.location("411030")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false)));
        TariffQuoteService.QuoteInput back = new TariffQuoteService.QuoteInput("462001", "411030", air.getId(), doc.getId(),
                new BigDecimal("1.2"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);

        // Switched off for this card: it is not used backwards.
        assertThat(own.isReversePickup()).isTrue(); // on by default
        own.setReversePickup(false);
        assertThatThrownBy(() -> quotes.quote(back)).isInstanceOf(BusinessRuleException.class);
        assertThat(quotes.hasReverseCard("462001", "411030", LocalDate.of(2025, 6, 1), CUSTOMER)).isFalse();

        own.setReversePickup(true);
        TariffQuoteService.Quote q = quotes.quote(back);
        assertThat(q.card().getId()).isEqualTo(own.getId());
        assertThat(q.from().zone().getCode()).isEqualTo("CENTRAL");
        assertThat(q.to().zone().getCode()).isEqualTo("PUNE");
        assertThat(q.price().total()).isEqualByComparingTo(quotes.quote(customerQuote(air.getId(), doc.getId(), "1.2", null)).price().total());
        assertThat(quotes.hasReverseCard("462001", "411030", LocalDate.of(2025, 6, 1), CUSTOMER)).isTrue();
        assertThat(quotes.quoteAll(back).quotes()).extracting(x -> x.serviceTypeCode() + "/" + x.card().getCode()).contains("AIR/CUST-A-PUNE");

        // A direct card of theirs for the lane wins.
        TariffRateCard direct = TariffRateCard.builder().customerId(CUSTOMER).code("CUST-A-CENTRAL").name("A rates")
                .fromZoneId(centralFrom.getId()).effectiveFrom(LocalDate.of(2025, 4, 1)).status(TariffStatus.INACTIVE).build();
        direct.applyInvariants();
        cards.save(direct);
        service.saveLane(direct.getId(), new LaneInput(pune.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("75"), null))));
        service.activate(direct.getId());
        assertThat(quotes.quote(back).price().freight().amount()).isEqualByComparingTo("75");

        // Another customer, or none, never gets it.
        assertThat(quotes.hasReverseCard("462001", "411030", LocalDate.of(2025, 6, 1), null)).isFalse();
    }

    @Test
    @DisplayName("reverse pickup: a service only the company's PUNE card has costs the same on the way back (owner, 2026-12-29)")
    void companyCardUsedBackwards() {
        TariffZone centralFrom = zone("CENTRAL_FROM", ZoneUsage.BOTH);
        cashCard("PUNE_CASH", pune, "150"); // surface, parcels
        TariffRateCard own = customerCard("100"); // air, documents
        // Their own card from the pickup's zone, with a rate elsewhere only (as OCCPL0118's CENTRAL card).
        TariffRateCard local = TariffRateCard.builder().customerId(CUSTOMER).code("CUST-A-CENTRAL").name("A rates")
                .fromZoneId(centralFrom.getId()).effectiveFrom(LocalDate.of(2025, 4, 1)).status(TariffStatus.INACTIVE).build();
        local.applyInvariants();
        cards.save(local);
        service.saveLane(local.getId(), new LaneInput(central.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("33"), null))));
        service.activate(local.getId());
        businessRates(true);
        pincodes();
        when(zoneService.resolve(eq("462001"), eq(ZoneUsage.FROM))).thenReturn(Optional.of(resolution(centralFrom, MP)));
        when(zoneService.resolve(eq("411030"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        when(pincodeService.location("411030")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false)));
        java.util.function.BiFunction<UUID, UUID, TariffQuoteService.QuoteInput> back = (serviceType, customer) ->
                new TariffQuoteService.QuoteInput("462001", "411030", serviceType, serviceType == null ? null : nondoc.getId(),
                        new BigDecimal("2"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), customer);

        TariffQuoteService.Quote out = quotes.quote(customerQuote(surface.getId(), nondoc.getId(), "2", null));
        TariffQuoteService.Quote q = quotes.quote(back.apply(surface.getId(), CUSTOMER));
        assertThat(q.card().getCode()).isEqualTo("PUNE_CASH");
        assertThat(q.from().zone().getCode()).isEqualTo("CENTRAL");
        assertThat(q.to().zone().getCode()).isEqualTo("PUNE");
        assertThat(q.price().freight().amount()).isEqualByComparingTo("150");
        assertThat(q.price().total()).isEqualByComparingTo(out.price().total());
        // Every service of the way out, each from the same card.
        assertThat(quotes.quoteAll(back.apply(null, CUSTOMER)).quotes())
                .extracting(x -> x.serviceTypeCode() + "/" + x.card().getCode())
                .containsExactlyInAnyOrder("AIR/CUST-A-PUNE", "SURFACE/PUNE_CASH");

        // A cash booking is not priced backwards.
        assertThatThrownBy(() -> quotes.quote(back.apply(surface.getId(), null))).isInstanceOf(BusinessRuleException.class);
        // The customer's card switched off for reverse pickup: neither card is.
        own.setReversePickup(false);
        assertThatThrownBy(() -> quotes.quote(back.apply(surface.getId(), CUSTOMER))).isInstanceOf(BusinessRuleException.class);
        own.setReversePickup(true);

        // A direct cash rate from the pickup's zone wins.
        TariffRateCard direct = service.create(cardInput("CENTRAL_CASH", centralFrom, LocalDate.of(2025, 4, 1), null)).card();
        service.saveLane(direct.getId(), new LaneInput(pune.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("90"), null))));
        service.activate(direct.getId());
        assertThat(quotes.quote(back.apply(surface.getId(), CUSTOMER)).price().freight().amount()).isEqualByComparingTo("90");

        // Marked as a reverse pickup it costs what the way out costs, that cash rate or not.
        TariffQuoteService.QuoteInput marked = new TariffQuoteService.QuoteInput("462001", "411030", surface.getId(), nondoc.getId(),
                new BigDecimal("2"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER, true);
        assertThat(quotes.quote(marked).price().total()).isEqualByComparingTo(out.price().total());
        own.setReversePickup(false);
        assertThat(quotes.quote(marked).price().freight().amount()).isEqualByComparingTo("90");
    }

    @Test
    @DisplayName("reverse pickup for any customer, own card or not: the company's rate of the way out; the way out keeps its own (owner, 2026-12-29)")
    void reversePickupWithoutOwnCard() {
        TariffZone mumbai = zone("MUMBAI", ZoneUsage.BOTH);
        TariffRateCard puneCash = service.create(cardInput("PUNE_CASH", pune, LocalDate.of(2025, 4, 1), null)).card();
        service.saveLane(puneCash.getId(), new LaneInput(central.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("600"), null))));
        service.activate(puneCash.getId());
        service.saveLane(puneCash.getId(), new LaneInput(mumbai.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("620"), null))));
        TariffRateCard mumbaiCash = service.create(cardInput("MUMBAI_CASH", mumbai, LocalDate.of(2025, 4, 1), null)).card();
        service.saveLane(mumbaiCash.getId(), new LaneInput(pune.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("300"), null))));
        service.activate(mumbaiCash.getId());
        pincodes();
        TariffZone centralFrom = zone("CENTRAL_FROM", ZoneUsage.BOTH); // no card starts there
        when(zoneService.resolve(eq("462001"), eq(ZoneUsage.FROM))).thenReturn(Optional.of(resolution(centralFrom, MP)));
        when(zoneService.resolve(eq("411030"), any())).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        when(zoneService.resolve(eq("400001"), any())).thenReturn(Optional.of(resolution(mumbai, MAHARASHTRA)));
        for (String pin : List.of("411030", "400001")) {
            when(pincodeService.location(pin)).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                    true, true, false)));
        }
        for (boolean ownRates : new boolean[] {false, true}) {
            businessRates(ownRates);
            // No card starts at the pickup: with or without the mark.
            assertThat(freight("462001", "411030", CUSTOMER, true)).isEqualByComparingTo("600");
            assertThat(freight("462001", "411030", CUSTOMER, false)).isEqualByComparingTo("600");
            // Both ends have a cash card: each way out keeps its own rate; a reverse pickup takes the other way's.
            assertThat(freight("411030", "400001", CUSTOMER, false)).isEqualByComparingTo("620");
            assertThat(freight("400001", "411030", CUSTOMER, false)).isEqualByComparingTo("300");
            assertThat(freight("400001", "411030", CUSTOMER, true)).isEqualByComparingTo("620");
            assertThat(freight("411030", "400001", CUSTOMER, true)).isEqualByComparingTo("300");
        }
        // Never for a cash booking.
        assertThatThrownBy(() -> freight("462001", "411030", null, true)).isInstanceOf(BusinessRuleException.class);
    }

    private BigDecimal freight(String from, String to, UUID customer, boolean reversePickup) {
        return quotes.quote(new TariffQuoteService.QuoteInput(from, to, surface.getId(), nondoc.getId(), new BigDecimal("2"), null, null,
                null, null, null, false, LocalDate.of(2025, 6, 1), customer, reversePickup)).price().freight().amount();
    }

    @Test
    @DisplayName("reverse pickup: the PUNE rate beats their WEST → WEST rate, not a rate that names PUNE (owner, 2026-12-29)")
    void customerCardBackwardsBeforeWideZone() {
        TariffZone maharashtra = zone("MAHARASHTRA", ZoneUsage.BOTH);
        TariffZone west = zone("WEST", ZoneUsage.BOTH);
        TariffRateCard own = customerCard("100");
        service.saveLane(own.getId(), new LaneInput(maharashtra.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("850"), null))));
        TariffRateCard general = TariffRateCard.builder().customerId(CUSTOMER).code("CUST-A-WEST").name("A rates")
                .fromZoneId(west.getId()).effectiveFrom(LocalDate.of(2025, 4, 1)).status(TariffStatus.INACTIVE).build();
        general.applyInvariants();
        cards.save(general);
        for (ServiceType s : List.of(surface, air)) {
            service.saveLane(general.getId(), new LaneInput(west.getId(), s.getId(), nondoc.getId(), List.of(
                    new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("1500"), null))));
        }
        service.activate(general.getId());
        businessRates(true);
        pincodes();
        when(zones.findActiveByCode(COMPANY, "WEST")).thenReturn(List.of(west));
        when(zoneService.resolve(eq("422001"), any())).thenReturn(Optional.of(resolution(maharashtra, MAHARASHTRA)));
        when(zoneService.resolve(eq("411030"), any())).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        for (String pin : List.of("422001", "411030")) {
            when(pincodeService.location(pin)).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                    true, true, false, null, null, null, null, "WEST")));
        }
        java.util.function.Function<UUID, TariffQuoteService.QuoteInput> back = serviceType -> new TariffQuoteService.QuoteInput(
                "422001", "411030", serviceType, serviceType == null ? null : nondoc.getId(), new BigDecimal("2"), null, null, null,
                null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);

        assertThat(quotes.quote(back.apply(surface.getId())).price().freight().amount()).isEqualByComparingTo("850");
        // A service the PUNE card does not have to Maharashtra keeps the general rate; one price per service.
        assertThat(quotes.quote(back.apply(air.getId())).price().freight().amount()).isEqualByComparingTo("1500");
        assertThat(quotes.quoteAll(back.apply(null)).quotes()).extracting(x -> x.serviceTypeCode() + "/" + x.card().getCode())
                .containsExactlyInAnyOrder("SURFACE/CUST-A-PUNE", "AIR/CUST-A-WEST");

        // Switched off for reverse pickup: the general rate, as before.
        own.setReversePickup(false);
        assertThat(quotes.quote(back.apply(surface.getId())).price().freight().amount()).isEqualByComparingTo("1500");
        own.setReversePickup(true);

        // A rate they set to PUNE itself wins.
        service.saveLane(general.getId(), new LaneInput(pune.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("700"), null))));
        assertThat(quotes.quote(back.apply(surface.getId())).price().freight().amount()).isEqualByComparingTo("700");
    }

    @Test
    @DisplayName("cash card: the pickup's Region card first; none → the card for its Zone (Andheri on the WEST card; owner, 2026-12-24)")
    void cashCardFromPickupRegionThenZone() {
        TariffZone maharashtra = zone("MAHARASHTRA", ZoneUsage.BOTH);
        TariffZone west = zone("WEST", ZoneUsage.BOTH);
        cashCard("MUMBAI_WEST_CASH", west, "50");
        when(zoneService.resolve(eq("400069"), eq(ZoneUsage.FROM))).thenReturn(Optional.of(resolution(maharashtra, MAHARASHTRA)));
        when(zoneService.resolve(eq("462001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(resolution(central, MP)));
        when(pincodeService.location("400069")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "WEST")));
        when(pincodeService.location("462001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false)));
        when(zones.findActiveByCode(COMPANY, "WEST")).thenReturn(List.of(west));
        TariffQuoteService.QuoteInput andheri = new TariffQuoteService.QuoteInput("400069", "462001", surface.getId(), nondoc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1));

        TariffQuoteService.Quote q = quotes.quote(andheri);
        assertThat(q.card().getCode()).isEqualTo("MUMBAI_WEST_CASH");
        assertThat(q.from().zone().getCode()).isEqualTo("WEST");
        assertThat(q.price().freight().amount()).isEqualByComparingTo("50");
        assertThat(quotes.quoteAll(andheri).quotes()).hasSize(1);
        assertThat(quotes.quoteIfApplies(andheri)).isPresent();

        // A card from the Region wins over the Zone's.
        cashCard("MAHARASHTRA_CASH", maharashtra, "70");
        TariffQuoteService.Quote region = quotes.quote(andheri);
        assertThat(region.card().getCode()).isEqualTo("MAHARASHTRA_CASH");
        assertThat(region.from().zone().getCode()).isEqualTo("MAHARASHTRA");
        assertThat(region.price().freight().amount()).isEqualByComparingTo("70");
    }

    private void cashCard(String code, TariffZone from, String fixed) {
        TariffRateCard card = service.create(cardInput(code, from, LocalDate.of(2025, 4, 1), null)).card();
        service.saveLane(card.getId(), new LaneInput(central.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal(fixed), null))));
        service.activate(card.getId());
    }

    private TariffQuoteService.QuoteInput surfaceDoc(String to) {
        return new TariffQuoteService.QuoteInput("411030", to, surface.getId(), doc.getId(), new BigDecimal("1"),
                null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);
    }

    @Test
    @DisplayName("metro cities use a customer card's METRO lane first; from PUNE, Mumbai takes the MAHARASHTRA rate on every card (owner, 2027-01-01)")
    void customerCardMetroFirst() {
        TariffZone maharashtra = zone("MAHARASHTRA", ZoneUsage.TO);
        TariffZone metro = zone("METRO", ZoneUsage.TO);
        RateCardDetail company = activeCard();
        service.saveLane(company.card().getId(), new LaneInput(maharashtra.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("70"), null))));
        service.saveLane(company.card().getId(), new LaneInput(metro.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("200"), null))));
        service.saveLane(company.card().getId(), new LaneInput(maharashtra.getId(), surface.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("70"), null))));
        service.saveLane(company.card().getId(), new LaneInput(metro.getId(), surface.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("90"), null))));
        service.saveLane(company.card().getId(), new LaneInput(maharashtra.getId(), surface.getId(), nondoc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("60"), null))));
        TariffRateCard own = customerCard("100");
        service.saveLane(own.getId(), new LaneInput(maharashtra.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("23"), null))));
        service.saveLane(own.getId(), new LaneInput(metro.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("28"), null))));
        service.saveLane(own.getId(), new LaneInput(metro.getId(), surface.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("35"), null))));
        pincodes();
        TariffZoneView.LocationView mumbai = new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE,
                MAHARASHTRA, "Maharashtra", null, "Mumbai", null, "Mumbai", "400001");
        when(zoneService.resolve(eq("400001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(new TariffZoneService.Resolution(maharashtra, mumbai, mumbai)));
        when(pincodeService.location("400001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "WEST")));
        when(zones.findActiveByCode(COMPANY, "METRO")).thenReturn(List.of(metro));
        // Both cards have rates to METRO and to the Region (the repository is a mock here).
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(metro.getId()))).thenReturn(true);
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(maharashtra.getId()))).thenReturn(true);
        TariffQuoteService.QuoteInput toMumbai = new TariffQuoteService.QuoteInput("411030", "400001", air.getId(), doc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);

        businessRates(true);
        TariffQuoteService.Quote q = quotes.quote(toMumbai);
        assertThat(q.card().getId()).isEqualTo(own.getId());
        assertThat(q.to().zone().getCode()).isEqualTo("MAHARASHTRA");
        assertThat(q.price().freight().amount()).isEqualByComparingTo("23");
        // A service the card has to METRO only keeps that rate.
        assertThat(quotes.quote(surfaceDoc("400001")).to().zone().getCode()).isEqualTo("METRO");
        assertThat(quotes.quote(surfaceDoc("400001")).price().freight().amount()).isEqualByComparingTo("35");
        // The calculator lists the same prices, one per service.
        assertThat(quotes.quoteOptions(toMumbai, true)).extracting(x -> x.serviceTypeCode() + " " + x.to().zone().getCode())
                .containsExactlyInAnyOrder("AIR MAHARASHTRA", "SURFACE METRO");

        businessRates(false);                                   // the company (cash) card: the same
        assertThat(quotes.quote(surfaceDoc("400001")).to().zone().getCode()).isEqualTo("MAHARASHTRA");
        assertThat(quotes.quote(surfaceDoc("400001")).price().freight().amount()).isEqualByComparingTo("70");
        TariffQuoteService.Quote parcel = quotes.quote(new TariffQuoteService.QuoteInput("411030", "400001", surface.getId(), nondoc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER));
        assertThat(parcel.to().zone().getCode()).isEqualTo("MAHARASHTRA");
        assertThat(parcel.price().freight().amount()).isEqualByComparingTo("60");
        // Kolkata is a metro city for a customer's card only.
        TariffZoneView.LocationView kolkata = new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE,
                UUID.randomUUID(), "West Bengal", null, "Kolkata", null, "Kolkata", "700001");
        when(zoneService.resolve(eq("700001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(new TariffZoneService.Resolution(maharashtra, kolkata, kolkata)));
        when(pincodeService.location("700001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "EAST")));
        assertThat(quotes.quote(surfaceDoc("700001")).to().zone().getCode()).isEqualTo("MAHARASHTRA");
        businessRates(true);                                    // the other metro cities stay on METRO from PUNE
        assertThat(quotes.quote(new TariffQuoteService.QuoteInput("411030", "700001", air.getId(), doc.getId(), new BigDecimal("1"),
                null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER)).price().freight().amount())
                .isEqualByComparingTo("28");

        // Not a metro city (Nagpur, same Region): the customer card keeps the Region.
        TariffZoneView.LocationView nagpur = new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE,
                MAHARASHTRA, "Maharashtra", null, "Nagpur", null, "Nagpur", "440001");
        when(zoneService.resolve(eq("440001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(new TariffZoneService.Resolution(maharashtra, nagpur, nagpur)));
        when(pincodeService.location("440001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "WEST")));
        businessRates(true);
        assertThat(quotes.quote(new TariffQuoteService.QuoteInput("411030", "440001", air.getId(), doc.getId(), new BigDecimal("1"),
                null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER)).to().zone().getCode()).isEqualTo("MAHARASHTRA");
    }

    @Test
    @DisplayName("Mumbai from a card of another zone stays on METRO; a reverse pickup from Mumbai costs what the way out from PUNE costs")
    void mumbaiOutsidePuneAndReverse() {
        TariffZone maharashtra = zone("MAHARASHTRA", ZoneUsage.BOTH);
        TariffZone metro = zone("METRO", ZoneUsage.TO);
        TariffZone nagpur = zone("VIDHARBHA", ZoneUsage.BOTH);
        TariffRateCard cash = service.create(cardInput("NAGPUR_CASH", nagpur, LocalDate.of(2025, 4, 1), null)).card();
        TariffRateCard own = customerCard("100");
        own.setReversePickup(true);
        for (TariffRateCard card : List.of(cash, own)) {
            service.saveLane(card.getId(), new LaneInput(maharashtra.getId(), surface.getId(), doc.getId(), List.of(
                    new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("30"), null))));
            service.saveLane(card.getId(), new LaneInput(metro.getId(), surface.getId(), doc.getId(), List.of(
                    new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("150"), null))));
        }
        service.activate(cash.getId());
        TariffZoneView.LocationView mumbai = new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE,
                MAHARASHTRA, "Maharashtra", null, "Mumbai", null, "Mumbai", "400001");
        when(zoneService.resolve(eq("400001"), any())).thenReturn(Optional.of(new TariffZoneService.Resolution(maharashtra, mumbai, mumbai)));
        when(zoneService.resolve(eq("440001"), any())).thenReturn(Optional.of(resolution(nagpur, MAHARASHTRA)));
        when(zoneService.resolve(eq("411030"), any())).thenReturn(Optional.of(resolution(pune, MAHARASHTRA)));
        for (String pin : List.of("400001", "440001", "411030")) {
            when(pincodeService.location(pin)).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                    true, true, false, null, null, null, null, "WEST")));
        }
        when(zones.findActiveByCode(COMPANY, "METRO")).thenReturn(List.of(metro));
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(metro.getId()))).thenReturn(true);
        when(slabs.existsByCardAndToZone(eq(COMPANY), any(), eq(maharashtra.getId()))).thenReturn(true);

        businessRates(false);
        TariffQuoteService.Quote fromNagpur = quotes.quote(new TariffQuoteService.QuoteInput("440001", "400001", surface.getId(), doc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1)));
        assertThat(fromNagpur.to().zone().getCode()).isEqualTo("METRO");
        assertThat(fromNagpur.price().freight().amount()).isEqualByComparingTo("150");

        businessRates(true);
        TariffQuoteService.Quote back = quotes.quote(new TariffQuoteService.QuoteInput("400001", "411030", surface.getId(), doc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER, true));
        assertThat(back.card().getId()).isEqualTo(own.getId());
        assertThat(back.price().freight().amount()).isEqualByComparingTo("30");
    }

    @Test
    @DisplayName("cash: no Air inside the same state even where the card has an Air rate; a client's card keeps its Air lane")
    void cashNoAirWithinSameState() {
        air.setName("Air");
        air.setNetwork(com.courier.modules.master.domain.ServiceNetwork.AIR);
        TariffZone vidharbha = zone("VIDHARBHA", ZoneUsage.TO);
        RateCardDetail company = activeCard();
        service.saveLane(company.card().getId(), new LaneInput(vidharbha.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("150"), null))));
        TariffRateCard own = customerCard("100");
        service.saveLane(own.getId(), new LaneInput(vidharbha.getId(), air.getId(), doc.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.FIXED, new BigDecimal("90"), null))));
        pincodes();
        TariffZoneView.LocationView nagpur = new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE,
                MAHARASHTRA, "Maharashtra", null, "Nagpur", null, "Nagpur", "440001");
        when(zoneService.resolve(eq("440001"), eq(ZoneUsage.TO))).thenReturn(Optional.of(new TariffZoneService.Resolution(vidharbha, nagpur, nagpur)));
        when(pincodeService.location("440001")).thenReturn(Optional.of(new PincodeLocation(UUID.randomUUID(), null, null, null,
                true, true, false, null, null, null, null, "WEST")));
        TariffQuoteService.QuoteInput toNagpur = new TariffQuoteService.QuoteInput("411030", "440001", air.getId(), doc.getId(),
                new BigDecimal("1"), null, null, null, null, null, false, LocalDate.of(2025, 6, 1), CUSTOMER);

        businessRates(false);
        assertThatThrownBy(() -> quotes.quote(toNagpur))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Air is not offered within Maharashtra.");
        assertThat(quotes.quoteAll(toNagpur).quotes()).isEmpty();

        businessRates(true);
        assertThat(quotes.quote(toNagpur).price().freight().amount()).isEqualByComparingTo("90");

        // Another state: Air as the card prices it.
        businessRates(false);
        assertThat(quotes.quote(new TariffQuoteService.QuoteInput("411030", "462001", air.getId(), doc.getId(), new BigDecimal("1"),
                null, null, null, null, null, false, LocalDate.of(2025, 6, 1))).card().getId()).isEqualTo(company.card().getId());
    }

    @Test
    @DisplayName("metro cities: Delhi by state; Mumbai, Bengaluru, Hyderabad… by district or city")
    void metroPlaces() {
        java.util.function.BiFunction<String, String, TariffZoneView.LocationView> at = (state, district) ->
                new TariffZoneView.LocationView(null, com.courier.modules.tariff.domain.LocationScope.PINCODE, null, state, null, district,
                        null, "x", "000000");
        assertThat(TariffQuoteServiceImpl.isMetro(at.apply("Delhi", "New Delhi"))).isTrue();
        assertThat(TariffQuoteServiceImpl.isMetro(at.apply("Karnataka", "Bangalore"))).isTrue();
        assertThat(TariffQuoteServiceImpl.isMetro(at.apply("Maharashtra", "Mumbai Suburban"))).isTrue();
        assertThat(TariffQuoteServiceImpl.isMetro(at.apply("Maharashtra", "Pune"))).isFalse();
    }

    @Test
    @DisplayName("Per Box: rate × boxes whatever the weight; a lane may start with it")
    void perBox() {
        PackageType laptop = new PackageType();
        laptop.setCode("LAPTOP");
        org.mockito.Mockito.doReturn(laptop).when(packageTypeService).getById(laptop.getId());
        RateCardDetail company = activeCard();
        service.saveLane(company.card().getId(), new LaneInput(central.getId(), surface.getId(), laptop.getId(), List.of(
                new SlabInput(new BigDecimal("0.001"), new BigDecimal("5"), SlabRateType.PER_BOX, new BigDecimal("650"), null))));
        pincodes();

        TariffQuoteService.Quote q = quotes.quote(new TariffQuoteService.QuoteInput("411030", "462001", surface.getId(),
                laptop.getId(), new BigDecimal("4"), null, null, null, 3, null, false, LocalDate.of(2025, 6, 1)));
        assertThat(q.price().freight().amount()).isEqualByComparingTo("1950");
        assertThat(q.price().freight().basis()).contains("650 per box × 3");
    }

    @Test
    @DisplayName("a customer's card and the company's card for the same from zone may both be active")
    void customerCardOverlapIsPerOwner() {
        activeCard();
        TariffRateCard own = customerCard("100");
        assertThat(own.getStatus()).isEqualTo(TariffStatus.ACTIVE);
    }
}
