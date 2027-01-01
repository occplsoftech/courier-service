package com.courier.modules.tariff.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PincodeLocation;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterStatus;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.ServiceNetwork;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.domain.VolumetricCalculator;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffPriceCalculator;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.ZoneUsage;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.RateNotFoundException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Zone tariff quotes. Read-only: nothing is saved, so the booking screen can call it on every change. */
@Service
@RequiredArgsConstructor
public class TariffQuoteServiceImpl implements TariffQuoteService {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final TariffZoneService zoneService;
    private final TariffRateCardRepository cards;
    private final TariffRateSlabRepository slabs;
    private final TariffChargeRuleRepository charges;
    private final ServiceTypeService serviceTypeService;
    private final PackageTypeService packageTypeService;
    private final PincodeService pincodeService;
    private final PricingProperties pricingProperties;
    private final com.courier.modules.tariff.domain.TariffZoneRepository zoneRepository;
    private CustomerPortalLookup customerLookup;

    @Autowired(required = false)
    void setCustomerLookup(CustomerPortalLookup customerLookup) {
        this.customerLookup = customerLookup;
    }

    /** Logs a delivery PIN code we do not serve for the demand report. Absent in tests built by hand. */
    private com.courier.modules.master.application.PincodeDemandLog demand;

    /** ODA rates by distance and weight. Absent in tests built by hand. */
    private com.courier.modules.oda.application.OdaChargeService odaCharges;

    @Autowired(required = false)
    void setOdaCharges(com.courier.modules.oda.application.OdaChargeService odaCharges) {
        this.odaCharges = odaCharges;
    }

    @Autowired(required = false)
    void setDemand(com.courier.modules.master.application.PincodeDemandLog demand) {
        this.demand = demand;
    }

    /** The customer's own minimum chargeable weight. Absent in tests built by hand. */
    private com.courier.modules.charge.application.BookingChargeService bookingCharges;

    @Autowired(required = false)
    void setBookingCharges(com.courier.modules.charge.application.BookingChargeService bookingCharges) {
        this.bookingCharges = bookingCharges;
    }

    private void missed(QuoteInput in, ServiceNetwork product) {
        if (demand != null) {
            demand.missed(in.destinationPincode(), null, product, in.customerId(), null);
        }
    }

    /**
     * Where shipments start on the date and the cards that price them: the business customer's own card ({@code
     * customerCard}, may be null) first, lane by lane, then their card used backwards ({@code reverse}, may be null), then
     * the company's ({@code card}, may be null), then the company's used backwards ({@code companyReverse}, business customers
     * only). At least one is set. {@code reversePickup}: see {@link #sourcesInOrder}.
     */
    private record Origin(UUID companyId, TariffZoneService.Resolution companyFrom, TariffRateCard card,
                          TariffZoneService.Resolution customerFrom, TariffRateCard customerCard, Source reverse,
                          Source companyReverse, boolean reversePickup) {
    }

    /**
     * A card and the zones its lanes are looked up for. Usually {@code from} is the pickup's zone and {@code lanesTo} the
     * delivery. {@code reversed}: the card starts where this shipment is delivered and its lanes are looked up
     * for the pickup — PUNE → REST_OF_INDIA prices a pickup in Durg delivered in Pune (owner, 2026-12-29).
     */
    private record Source(TariffRateCard card, TariffZoneService.Resolution from, Destination lanesTo, boolean reversed,
                          Lanes lanes) {
        Source(TariffRateCard card, TariffZoneService.Resolution from, Destination lanesTo, boolean reversed) {
            this(card, from, lanesTo, reversed, Lanes.ALL);
        }

        /** Those of the zones this source's lanes are taken from. */
        List<TariffZoneService.Resolution> only(List<TariffZoneService.Resolution> zones) {
            return lanes == Lanes.ALL || lanesTo.fallback() == null ? zones : zones.stream()
                    .filter(z -> z.zone().getId().equals(lanesTo.fallback().zone().getId()) == (lanes == Lanes.WIDE_ZONE)).toList();
        }
    }

    /** Which lanes of a card a source stands for: all, those that name the place, or those to the pincode's wide Zone (WEST…). */
    private enum Lanes { ALL, NAMED, WIDE_ZONE }

    /**
     * One place a card's lanes are looked up for: a city, a district, a state, or a whole to zone (no id set). {@code zone}: the to
     * zone the delivery falls in, which the card's per-zone charges go by. {@code ratePlace}: the city's, district's or state's name.
     */
    private record Level(TariffZoneService.Resolution zone, UUID stateId, UUID districtId, UUID cityId, String ratePlace) {

        boolean holds(TariffRateSlab s) {
            return cityId != null ? cityId.equals(s.getToCityId())
                    : districtId != null ? districtId.equals(s.getToDistrictId())
                    : stateId != null ? s.isStateRate() && stateId.equals(s.getToStateId())
                    : s.isZoneRate() && s.getToZoneId().equals(zone.zone().getId());
        }
    }

    /**
     * The places a source's lanes are looked up for, narrowest first: the city, the district, the state, then the zones ({@link #zonesFor}:
     * the Region, then the Zone) — owner, 2026-12-29 and 2026-12-31. A card with no such rates is priced by its zones as before.
     */
    private List<Level> levels(Origin origin, Source source, boolean pricesRegion) {
        TariffZoneService.Resolution to = source.lanesTo().to();
        TariffZoneView.LocationView place = to.place();
        List<Level> levels = new ArrayList<>();
        if (source.lanes() != Lanes.WIDE_ZONE && place != null) {
            if (place.cityId() != null) {
                levels.add(new Level(to, null, null, place.cityId(), place.cityName()));
            }
            if (place.districtId() != null) {
                levels.add(new Level(to, null, place.districtId(), null, place.districtName() + " district"));
            }
            if (place.stateId() != null) {
                levels.add(new Level(to, place.stateId(), null, null, place.stateName()));
            }
        }
        source.only(zonesFor(origin, source, pricesRegion))
                .forEach(zone -> levels.add(new Level(zone, null, null, null, null)));
        return levels;
    }

    /**
     * Where the shipment goes, once a card applies. {@code to}: the zone the delivery pincode's places put it in (its
     * Region, e.g. PUNE, MAHARASHTRA, REST_OF_INDIA). {@code fallback}: the zone named by the pincode master's Zone
     * (NORTH, SOUTH, EAST, WEST, CENTRAL) — the owner's rule "first the Region's rate, then the zone's". The zone is tried
     * only on a card with no rate to {@code to} at all: a card that prices a Region (PUNE, MAHARASHTRA…) lists every
     * service it offers there, so a service it leaves out is not offered there (no Air inside Maharashtra), while a Region
     * the card never mentions (REST_OF_INDIA) is priced by zone. Null when the pincode has no Zone or it is {@code to}.
     * <p>The broad Regions outside Maharashtra (REST_OF_INDIA, NORTH_EAST) are filled in per service (owner, 2026-12-17):
     * a service the card prices to the Region takes that rate; a service it has only to the zone (Lucknow: AIR to
     * REST_OF_INDIA, PREMIUM to NORTH) takes the zone's. Each service is offered once.
     */
    /** The Regions whose missing services are priced from the pincode's zone (owner, 2026-12-17). Maharashtra's Regions
     *  are not: a service a card leaves out there is not offered (no Air inside Maharashtra). */
    private static final java.util.Set<String> ZONE_FILLED_REGIONS = java.util.Set.of("REST_OF_INDIA", "NORTH_EAST");

    private record Destination(TariffZoneService.Resolution to, PincodeLocation location, TariffZoneService.Resolution fallback) {
        /** The zones a card's lanes are looked up for, in order: the Region, then the zone when the card has no rate to
         *  the Region or the Region is filled in per service. */
        List<TariffZoneService.Resolution> zones(boolean cardPricesRegion) {
            return fallback == null || (cardPricesRegion && !zoneFillsRegion()) ? List.of(to) : List.of(to, fallback);
        }

        /** REST_OF_INDIA and NORTH_EAST: a service the card leaves out there is priced from the pincode's zone. */
        boolean zoneFillsRegion() {
            return ZONE_FILLED_REGIONS.contains(to.zone().getCode());
        }
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Quote quote(QuoteInput in) {
        requireTypes(in);
        return priceLane(requireOrigin(in), destination(in), in);
    }

    @Override
    // A refusal here is an answer, not a failure: it must not mark the caller's transaction rollback-only.
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    @PreAuthorize("isAuthenticated()")
    public Optional<Quote> quoteIfApplies(QuoteInput in) {
        requireTypes(in);
        return origin(in).map(origin -> priceLane(origin, destination(in), in));
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    @PreAuthorize("isAuthenticated()")
    public boolean hasCustomerCard(String originPincode, LocalDate bookingDate, UUID customerId) {
        return customerId != null && origin(new QuoteInput(originPincode, null, null, null, null, null, null, null, null, null,
                false, bookingDate, customerId)).filter(o -> o.customerCard() != null).isPresent();
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    @PreAuthorize("isAuthenticated()")
    public boolean hasReverseCard(String originPincode, String destinationPincode, LocalDate bookingDate, UUID customerId) {
        return customerId != null && origin(new QuoteInput(originPincode, destinationPincode, null, null, null, null, null, null,
                null, null, false, bookingDate, customerId)).filter(o -> o.reverse() != null).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<Quote> quoteOptions(QuoteInput in, boolean documents) {
        return origin(in).map(origin -> priceAllLanes(origin, destination(in), in, documents).quotes()).orElse(List.of());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Options quoteAll(QuoteInput in) {
        if (in.actualWeightKg() == null || in.actualWeightKg().signum() <= 0) {
            throw new BusinessRuleException("Enter the weight in kg, above 0.");
        }
        return priceAllLanes(requireOrigin(in), destination(in), in, null);
    }

    /**
     * Every lane to the destination's zone, the customer's card first: a service and package type the customer's card has
     * is priced from it, the rest from the company's card. {@code documents} null takes documents and parcels alike.
     */
    private Options priceAllLanes(Origin origin, Destination destination, QuoteInput in, Boolean documents) {
        Map<String, List<TariffRateSlab>> lanes = new LinkedHashMap<>();
        Map<String, Source> laneSource = new LinkedHashMap<>();
        Map<String, Level> laneLevel = new HashMap<>();
        for (Source source : sourcesInOrder(origin, destination)) {
            TariffRateCard card = source.card();
            Destination lanesTo = source.lanesTo();
            List<TariffRateSlab> cardSlabs = slabs.findByCard(origin.companyId(), card.getId());
            // The Region's zone; the pincode's Zone only when this card has no rate to the Region at all.
            boolean pricesRegion = cardSlabs.stream().anyMatch(sl -> sl.isZoneRate() && sl.getToZoneId().equals(lanesTo.to().zone().getId()));
            for (Level level : levels(origin, source, pricesRegion)) {
                Map<String, List<TariffRateSlab>> ofZone = new LinkedHashMap<>();
                cardSlabs.stream()
                        .filter(level::holds)
                        .forEach(s -> ofZone.computeIfAbsent(s.getServiceTypeId() + ":" + s.getPackageTypeId(), k -> new ArrayList<>()).add(s));
                ofZone.forEach((k, lane) -> {
                    if (lanes.putIfAbsent(k, lane) == null) {
                        laneSource.put(k, source);
                        laneLevel.put(k, level);
                    }
                });
            }
        }
        Map<UUID, List<TariffChargeRule>> rulesByCard = new HashMap<>();
        List<Quote> quotes = new ArrayList<>();
        List<Unavailable> unavailable = new ArrayList<>();
        Set<ServiceNetwork> notServed = EnumSet.noneOf(ServiceNetwork.class);
        for (Map.Entry<String, List<TariffRateSlab>> entry : lanes.entrySet()) {
            List<TariffRateSlab> lane = entry.getValue();
            Source source = laneSource.get(entry.getKey());
            TariffRateCard card = source.card();
            List<TariffChargeRule> rules = rulesByCard.computeIfAbsent(card.getId(), id -> charges.findByCard(origin.companyId(), id));
            ServiceType serviceType = tryGet(lane.get(0).getServiceTypeId(), serviceTypeService::getById);
            PackageType packageType = tryGet(lane.get(0).getPackageTypeId(), packageTypeService::getById);
            if (serviceType == null || packageType == null
                    || (documents != null && packageType.isDocumentType() != documents)) {
                continue;
            }
            ServiceNetwork network = ServiceNetwork.of(packageType.isDocumentType(), serviceType.getNetwork());
            if (!destination.location().serviceableBy(network)) {
                notServed.add(network);
            }
            try {
                quotes.add(price(source, laneLevel.get(entry.getKey()), destination, in, serviceType, packageType, lane, rules));
            } catch (BusinessRuleException tooHeavy) {
                // This lane has no slab for the weight; the others may.
                unavailable.add(new Unavailable(serviceType.getCode(), serviceType.getName(), packageType.getCode(), tooHeavy.getMessage()));
            }
        }
        // One service off while another delivers is not a PIN code we could not serve.
        if (quotes.isEmpty()) {
            notServed.forEach(network -> missed(in, network));
        }
        quotes.sort(Comparator.comparing(q -> q.price().total()));
        return new Options(quotes, unavailable);
    }

    private Optional<Origin> origin(QuoteInput in) {
        UUID companyId = requireCompany();
        if (in.originPincode() == null || in.originPincode().isBlank()) {
            return Optional.empty();
        }
        return zoneService.resolve(in.originPincode(), ZoneUsage.FROM).flatMap(from -> originAt(companyId, from, in));
    }

    /** Like {@link #origin} but says why there is no card. */
    private Origin requireOrigin(QuoteInput in) {
        UUID companyId = requireCompany();
        TariffZoneService.Resolution from = zoneService.resolve(in.originPincode(), ZoneUsage.FROM)
                .orElseThrow(() -> new BusinessRuleException("No from zone covers pickup pincode " + in.originPincode().trim()
                        + ". Add it (or its city, district or state) to a from zone."));
        return originAt(companyId, from, in).orElseThrow(() -> {
            TariffZoneService.Resolution zone = originZone(companyId, from, in.originPincode());
            return new BusinessRuleException("No active rate card for from zone %s%s on %s.".formatted(from.zone().getCode(),
                    zone == null ? "" : " or " + zone.zone().getCode(), dateOf(in)));
        });
    }

    /**
     * The cards for a pickup in {@code from} (the pickup pincode's Region): the card from the Region, and only when there is
     * none, the card from the pickup pincode's Zone (NORTH, SOUTH, EAST, WEST, CENTRAL) — the same "first the Region, then
     * the zone" rule as the destination. It holds for a business customer's own card (a reverse-pickup customer's rates from
     * CENTRAL to PUNE price a pickup in Nagpur; owner, 2026-12-02) and for the company's cash card (the Mumbai branches'
     * card from WEST prices a pickup in Andheri, Region MAHARASHTRA; owner, 2026-12-24), each looked up on its own.
     */
    private Optional<Origin> originAt(UUID companyId, TariffZoneService.Resolution from, QuoteInput in) {
        LocalDate date = dateOf(in);
        TariffRateCard company = activeCard(companyId, from, date).orElse(null);
        TariffRateCard customer = customerCard(companyId, in.customerId(), from, date).orElse(null);
        TariffZoneService.Resolution companyFrom = from;
        TariffZoneService.Resolution customerFrom = from;
        if (company == null || (customer == null && in.customerId() != null)) {
            TariffZoneService.Resolution zone = originZone(companyId, from, in.originPincode());
            if (zone != null && company == null) {
                company = activeCard(companyId, zone, date).orElse(null);
                companyFrom = zone;
            }
            if (zone != null && customer == null) {
                customer = customerCard(companyId, in.customerId(), zone, date).orElse(null);
                customerFrom = zone;
            }
        }
        Source reverse = reverse(companyId, in, customer, date);
        Source companyReverse = companyReverse(companyId, in, company, date);
        return company == null && customer == null && reverse == null && companyReverse == null ? Optional.empty()
                : Optional.of(new Origin(companyId, companyFrom, company, customerFrom, customer, reverse, companyReverse,
                        in.reversePickup()));
    }

    /**
     * The company's cash card from the delivery pincode's Region (else its Zone), used backwards for any business customer:
     * what the way out takes from it, the way back does too, at the same rate (owner, 2026-12-29). Null when there is none,
     * it already prices this pickup directly, or the customer's own card there is switched off for reverse pickup.
     */
    private Source companyReverse(UUID companyId, QuoteInput in, TariffRateCard direct, LocalDate date) {
        TariffZoneService.Resolution start = deliveryStart(in);
        if (start == null || customerCardAt(companyId, in, start, date).filter(c -> !c.card().isReversePickup()).isPresent()) {
            return null;
        }
        TariffRateCard card = activeCard(companyId, start, date).orElse(null);
        if (card == null) {
            start = originZone(companyId, start, in.destinationPincode());
            card = start == null ? null : activeCard(companyId, start, date).orElse(null);
        }
        return card == null ? null : backwards(card, start, direct, in);
    }

    /**
     * The customer's own card from the delivery pincode's Region (else its Zone), when it is marked for reverse pickup, with
     * the pickup pincode as the place its lanes go to. Null when there is none, or it already prices this pickup directly.
     */
    private Source reverse(UUID companyId, QuoteInput in, TariffRateCard direct, LocalDate date) {
        TariffZoneService.Resolution start = deliveryStart(in);
        return start == null ? null : customerCardAt(companyId, in, start, date).filter(c -> c.card().isReversePickup())
                .map(c -> backwards(c.card(), c.from(), direct, in)).orElse(null);
    }

    /** The from zone of the delivery pincode, for a business customer's shipment only; null when there is none. */
    private TariffZoneService.Resolution deliveryStart(QuoteInput in) {
        if (in.customerId() == null || in.destinationPincode() == null
                || pincodeService.location(in.destinationPincode().trim()).isEmpty()) {
            return null; // a delivery pincode not on file is refused, and logged, by destination()
        }
        return zoneService.resolve(in.destinationPincode(), ZoneUsage.FROM).orElse(null);
    }

    private record CardAt(TariffRateCard card, TariffZoneService.Resolution from) {
    }

    /** The customer's own card from the delivery pincode's Region, else from its Zone. */
    private Optional<CardAt> customerCardAt(UUID companyId, QuoteInput in, TariffZoneService.Resolution start, LocalDate date) {
        Optional<CardAt> region = customerCard(companyId, in.customerId(), start, date).map(c -> new CardAt(c, start));
        if (region.isPresent()) {
            return region;
        }
        TariffZoneService.Resolution zone = originZone(companyId, start, in.destinationPincode());
        return zone == null ? Optional.empty()
                : customerCard(companyId, in.customerId(), zone, date).map(c -> new CardAt(c, zone));
    }

    /** {@code card} with the pickup pincode as the place its lanes go to; null when it is the {@code direct} card too. */
    private Source backwards(TariffRateCard card, TariffZoneService.Resolution start, TariffRateCard direct, QuoteInput in) {
        if (direct != null && direct.getId().equals(card.getId())) {
            return null;
        }
        PincodeLocation pickup = pincodeService.location(in.originPincode().trim()).orElse(null);
        TariffZoneService.Resolution to = pickup == null ? null : zoneService.resolve(in.originPincode(), ZoneUsage.TO).orElse(null);
        return to == null ? null : new Source(card, start, new Destination(to, pickup, zoneFallback(to, pickup)), true);
    }

    /** The from zone the pickup pincode master's Zone names (NORTH, SOUTH…), when it is an active from zone other than {@code from}. */
    private TariffZoneService.Resolution originZone(UUID companyId, TariffZoneService.Resolution from, String pincode) {
        if (pincode == null || pincode.isBlank()) {
            return null;
        }
        return pincodeService.location(pincode.trim())
                .map(PincodeLocation::zone)
                .filter(z -> z != null && !z.isBlank())
                .flatMap(z -> zoneRepository.findActiveByCode(companyId, z.trim().toUpperCase(java.util.Locale.ROOT)).stream()
                        .filter(t -> t.getZoneUsage().coversFrom() && !t.getId().equals(from.zone().getId()))
                        .findFirst())
                .map(t -> new TariffZoneService.Resolution(t, from.matchedBy(), from.place()))
                .orElse(null);
    }

    /**
     * The cards a quote is priced from, in order. A customer on business rates with their own card is priced from it
     * first, then from their card marked for reverse pickup. Their direct card's rate to a wide Zone only (WEST → WEST for
     * Mumbai to Pune) comes after that: the rate they have from PUNE to Maharashtra is the closer one (owner, 2026-12-29).
     * A service or destination their card has no rate for is priced from the company's cash card (owner,
     * 2026-12-17, replacing "their card alone" of 2026-11-30), and last from the company's card used backwards. A booking
     * on a company card is marked as default rate (V276).
     * <p>A booking marked as a reverse pickup costs what the way out costs, service by service: the company's card used
     * backwards then comes before the customer's wide Zone rate and the company's card at the pickup (Mumbai's cash card).
     * Only the customer's own rate that names the delivery Region is before both. Not for other bookings: from PUNE to
     * Mumbai it would put Mumbai's cash card before PUNE's.
     * <p>Anyone else: the company's card.
     */
    private static List<Source> sourcesInOrder(Origin origin, Destination destination) {
        List<Source> out = new ArrayList<>(5);
        boolean direct = origin.customerCard() != null;
        boolean mirrored = origin.reversePickup() && origin.companyReverse() != null;
        boolean split = direct && destination.fallback() != null && (origin.reverse() != null || mirrored);
        if (direct) {
            out.add(new Source(origin.customerCard(), origin.customerFrom(), destination, false, split ? Lanes.NAMED : Lanes.ALL));
        }
        if (origin.reverse() != null) {
            out.add(origin.reverse());
        }
        if (mirrored) {
            out.add(origin.companyReverse());
        }
        if (split) {
            out.add(new Source(origin.customerCard(), origin.customerFrom(), destination, false, Lanes.WIDE_ZONE));
        }
        if (origin.card() != null && origin.card() != origin.customerCard()) {
            out.add(new Source(origin.card(), origin.companyFrom(), destination, false));
        }
        if (origin.companyReverse() != null && !mirrored) {
            out.add(origin.companyReverse());
        }
        return out;
    }

    /** Metro cities (state Delhi, or these districts / cities, spelled as the geography masters do). */
    private static final java.util.Set<String> METRO_PLACES = java.util.Set.of("MUMBAI", "MUMBAISUBURBAN", "KOLKATA", "CHENNAI",
            "BANGALORE", "BANGALOREURBAN", "BENGALURU", "BENGALURUURBAN", "HYDERABAD", "DELHI", "NEWDELHI");
    /** The from zone whose cards price Mumbai on the Region's lane before METRO. */
    private static final String PUNE = "PUNE";
    /** The one metro city a company (cash) card prices on its METRO lane. */
    private static final java.util.Set<String> MUMBAI_PLACES = java.util.Set.of("MUMBAI", "MUMBAISUBURBAN");

    static boolean isMetro(TariffZoneView.LocationView place) {
        if (place == null) return false;
        return placeKey(place.stateName()).equals("DELHI") || METRO_PLACES.contains(placeKey(place.districtName()))
                || METRO_PLACES.contains(placeKey(place.cityName()));
    }

    private static boolean isMumbai(TariffZoneView.LocationView place) {
        return place != null && (MUMBAI_PLACES.contains(placeKey(place.districtName())) || MUMBAI_PLACES.contains(placeKey(place.cityName())));
    }

    private static String placeKey(String name) {
        return name == null ? "" : name.toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z]", "");
    }

    /**
     * The zones a card's lanes are looked up for, in order. The Region first, the pincode's Zone only when the card has
     * no rate to the Region (company cards: "no Air inside Maharashtra"). A customer's own card, as set up in the old
     * software, prices metro cities on its METRO lane: for a delivery to a metro city METRO comes first when that card
     * has rates to it (owner, 2026-11-30). The company's cash card does so for Mumbai only (owner, 2026-12-31): its other
     * metro cities keep their Region's or Zone's rate. A service METRO has no rate for is priced as before.
     * <p>On a card from PUNE, a customer's or the company's, Mumbai takes its Region's rate (MAHARASHTRA) first and METRO's
     * only for a service the card does not have to the Region (owner, 2027-01-01).
     */
    private List<TariffZoneService.Resolution> zonesFor(Origin origin, Source source, boolean pricesRegion) {
        TariffRateCard card = source.card();
        Destination destination = source.lanesTo();
        List<TariffZoneService.Resolution> zones = destination.zones(pricesRegion);
        TariffZoneView.LocationView place = destination.to().place();
        if (!(card.isCustomerCard() ? isMetro(place) : isMumbai(place))) {
            return zones;
        }
        int metroAt = isMumbai(place) && PUNE.equals(source.from().zone().getCode()) ? 1 : 0;   // after the Region, or first
        return zoneRepository.findActiveByCode(origin.companyId(), "METRO").stream()
                .filter(z -> z.getZoneUsage().coversTo() && !z.getId().equals(destination.to().zone().getId()))
                .filter(z -> slabs.existsByCardAndToZone(origin.companyId(), card.getId(), z.getId()))
                .findFirst()
                .map(z -> {
                    List<TariffZoneService.Resolution> withMetro = new ArrayList<>(zones);
                    withMetro.add(metroAt, new TariffZoneService.Resolution(z, destination.to().matchedBy(), destination.to().place()));
                    return withMetro;
                })
                .orElse(zones);
    }

    private Destination destination(QuoteInput in) {
        Optional<PincodeLocation> onFile = in.destinationPincode() == null ? Optional.empty()
                : pincodeService.location(in.destinationPincode().trim());
        // Before the zone, which refuses a pincode that is not on file. One on file and served but in no zone is a setup gap.
        if (onFile.isEmpty() || !onFile.get().serviceable()) {
            missed(in, null);
        }
        TariffZoneService.Resolution to = zoneService.resolve(in.destinationPincode(), ZoneUsage.TO)
                .orElseThrow(() -> new RateNotFoundException("No to zone covers delivery pincode " + in.destinationPincode().trim()
                        + ". Add it (or its city, district or state) to a to zone."));
        PincodeLocation location = onFile.orElseThrow();
        if (!location.serviceable()) {
            throw new BusinessRuleException("Delivery pincode " + in.destinationPincode().trim() + " is not serviceable.");
        }
        if (in.cod() && !location.codAvailable()) {
            throw new BusinessRuleException("Cash on delivery is not available at pincode " + in.destinationPincode().trim() + ".");
        }
        return new Destination(to, location, zoneFallback(to, location));
    }

    /** The zone the pincode master's Zone names (NORTH, SOUTH…), when it is an active to zone other than {@code to}. */
    private TariffZoneService.Resolution zoneFallback(TariffZoneService.Resolution to, PincodeLocation location) {
        if (location.zone() == null || location.zone().isBlank()) {
            return null;
        }
        return zoneRepository.findActiveByCode(to.zone().getCompanyId(), location.zone().trim().toUpperCase(java.util.Locale.ROOT)).stream()
                .filter(z -> z.getZoneUsage().coversTo() && !z.getId().equals(to.zone().getId()))
                .findFirst()
                .map(z -> new TariffZoneService.Resolution(z, to.matchedBy(), to.place()))
                .orElse(null);
    }

    private Quote priceLane(Origin origin, Destination destination, QuoteInput in) {
        ServiceType serviceType = lookup(in.serviceTypeId(), serviceTypeService::getById, "service type");
        PackageType packageType = lookup(in.packageTypeId(), packageTypeService::getById, "package type");
        for (Source source : sourcesInOrder(origin, destination)) {
            TariffRateCard card = source.card();
            Destination lanesTo = source.lanesTo();
            boolean pricesRegion = lanesTo.fallback() != null
                    && slabs.existsByCardAndToZone(origin.companyId(), card.getId(), lanesTo.to().zone().getId());
            for (Level level : levels(origin, source, pricesRegion)) {
                List<TariffRateSlab> lane = slabs.findLaneAt(origin.companyId(), card.getId(), level.zone().zone().getId(),
                        level.stateId(), level.districtId(), level.cityId(), serviceType.getId(), packageType.getId());
                if (!lane.isEmpty()) {
                    return price(source, level, destination, in, serviceType, packageType, lane,
                            charges.findByCard(origin.companyId(), card.getId()));
                }
            }
        }
        TariffRateCard shown = origin.customerCard() != null ? origin.customerCard() : origin.card();
        if (shown == null) {
            Source back = origin.reverse() != null ? origin.reverse() : origin.companyReverse();
            Destination pickup = back.lanesTo();
            throw new RateNotFoundException("Rate card %s has no %s %s rate for a reverse pickup from zone %s.".formatted(
                    back.card().getCode(), serviceType.getCode(), packageType.getCode(), pickup.to().zone().getCode()
                            + (pickup.fallback() == null ? "" : " or " + pickup.fallback().zone().getCode())));
        }
        // Name every zone looked up on that card: the Region, then the pincode master's Zone when the card has no rate
        // to the Region or the Region is filled in per service ("REST_OF_INDIA or NORTH"); otherwise only the Region.
        boolean zoneTried = destination.fallback() != null && (destination.zoneFillsRegion()
                || !slabs.existsByCardAndToZone(origin.companyId(), shown.getId(), destination.to().zone().getId()));
        String zones = zoneTried ? destination.to().zone().getCode() + " or " + destination.fallback().zone().getCode()
                : destination.to().zone().getCode();
        throw new RateNotFoundException("Rate card %s has no %s %s rate to zone %s."
                .formatted(shown.getCode(), serviceType.getCode(), packageType.getCode(), zones));
    }

    /** {@code level}: the city, state or to zone the lane was found under (the pickup's, when {@code source} is reversed). */
    private Quote price(Source source, Level level, Destination destination, QuoteInput in,
                        ServiceType serviceType, PackageType packageType, List<TariffRateSlab> lane, List<TariffChargeRule> rules) {
        TariffRateCard card = source.card();
        TariffZoneService.Resolution laneZone = level.zone();
        // The way the shipment really travels, also when the lane is used backwards.
        TariffZoneService.Resolution from = source.reversed() ? laneZone : source.from();
        TariffZoneService.Resolution to = source.reversed() ? source.from() : laneZone;
        UUID fromState = from.place().stateId();
        UUID toState = to.place().stateId();
        // Cash (company card) rates: no Air or Air Cargo between two places in the same state (e.g. inside
        // Maharashtra), even where the sheet has an Air rate to a zone in it. A client's own card keeps its lanes.
        if (!card.isCustomerCard() && isAir(serviceType) && fromState != null && fromState.equals(toState)) {
            String state = to.place().stateName();
            throw new BusinessRuleException("%s is not offered within %s.".formatted(serviceType.getName(),
                    state == null || state.isBlank() ? "the same state" : state));
        }
        // The pincode master records coverage per network (V171): documents, surface parcels, air parcels.
        ServiceNetwork network = ServiceNetwork.of(packageType.isDocumentType(), serviceType.getNetwork());
        PincodeLocation where = destination.location();
        if (!where.serviceableBy(network)) {
            // Only when this service was asked for; pricing every lane at once decides for itself.
            if (in.serviceTypeId() != null) {
                missed(in, network);
            }
            throw new BusinessRuleException("%s service does not deliver to pincode %s."
                    .formatted(network.label(), in.destinationPincode().trim()));
        }
        boolean oda = where.odaBy(network);
        Integer tatHours = where.coverage(network).tatHours();
        Integer deliveryDays = tatHours != null ? Integer.valueOf((tatHours + 23) / 24) : serviceType.getDeliveryDays();
        TariffPriceCalculator.Shipment shipment = new TariffPriceCalculator.Shipment(in.actualWeightKg(), in.lengthCm(),
                in.widthCm(), in.heightCm(), in.pieces() == null ? 1 : in.pieces(), in.declaredValue(), in.cod(),
                oda, packageType.isDocumentType(), laneZone.zone().getId(), serviceType.getId(),
                packageType.getId(), fromState != null && Objects.equals(fromState, toState),
                serviceDivisor(serviceType), // used only when the card has no divisor of its own
                bookingCharges == null || in.customerId() == null ? null
                        : bookingCharges.minWeight(in.customerId(), serviceType.getId(), packageType.getId()));
        TariffPriceCalculator.Price price = TariffPriceCalculator.price(card, lane, rules, shipment,
                kg -> odaCharges == null ? Optional.empty() : odaCharges.charge(new com.courier.modules.oda.application.OdaChargeService.Shipment(
                                in.customerId(), serviceType.getId(), packageType.isDocumentType(), in.originPincode(),
                                in.destinationPincode(), kg, in.reversePickup()))
                        .map(o -> TariffPriceCalculator.ChargeLine.odaRates(o.amount(), o.note())));
        return new Quote(card, from, to, serviceType.getId(), serviceType.getCode(),
                serviceType.getName(), deliveryDays, packageType.getId(), packageType.getCode(), oda, price, tatHours, level.ratePlace());
    }

    /** Air and Air Cargo: by the service type's network. */
    static boolean isAir(ServiceType serviceType) {
        ServiceNetwork n = serviceType.getNetwork();
        return n == ServiceNetwork.AIR || n == ServiceNetwork.AIR_CARGO;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<ServiceDivisor> volumetricDivisors() {
        UUID companyId = requireCompany();
        LocalDate today = LocalDate.now(INDIA);
        // A card's own divisor overrides the service type's for the services it prices (newest card first).
        Map<UUID, Integer> cardDivisors = new HashMap<>();
        cards.search(companyId, null, TariffStatus.ACTIVE, null).stream()
                .filter(c -> c.covers(today) && c.getVolumetricDivisor() != null)
                .sorted(Comparator.comparing(TariffRateCard::getEffectiveFrom).reversed())
                .forEach(card -> slabs.findByCard(companyId, card.getId())
                        .forEach(slab -> cardDivisors.putIfAbsent(slab.getServiceTypeId(), card.getVolumetricDivisor())));
        return serviceTypeService.search(new MasterDataCriteria(null, Set.of(MasterStatus.ACTIVE), null, null, Map.of()),
                        PageRequest.of(0, 500)).getContent().stream()
                .sorted(Comparator.comparing((ServiceType t) -> t.getPriority() == null ? 0 : t.getPriority())
                        .thenComparing(ServiceType::getCode))
                .map(t -> new ServiceDivisor(t.getCode(), t.getName(),
                        cardDivisors.getOrDefault(t.getId(), serviceDivisor(t))))
                .toList();
    }

    /** As bookings weigh it: the service type's divisor, else the deployment default. */
    private int serviceDivisor(ServiceType serviceType) {
        return VolumetricCalculator.divisor(serviceType.getVolumetricDivisor(),
                pricingProperties.toConfiguration().volumetricDivisor()).intValue();
    }

    private Optional<TariffRateCard> activeCard(UUID companyId, TariffZoneService.Resolution from, LocalDate date) {
        return cards.findByFromZone(companyId, from.zone().getId(), TariffStatus.ACTIVE).stream()
                .filter(c -> c.covers(date))
                .max(Comparator.comparing(TariffRateCard::getEffectiveFrom));
    }

    /** The customer's own active card for the from zone on the date, only while they use business rates. */
    private Optional<TariffRateCard> customerCard(UUID companyId, UUID customerId, TariffZoneService.Resolution from, LocalDate date) {
        if (customerId == null || customerLookup == null || !customerLookup.usesBusinessRates(companyId, customerId)) {
            return Optional.empty();
        }
        return cards.findByCustomer(companyId, customerId, from.zone().getId(), TariffStatus.ACTIVE).stream()
                .filter(c -> c.covers(date))
                .max(Comparator.comparing(TariffRateCard::getEffectiveFrom));
    }

    private static LocalDate dateOf(QuoteInput in) {
        return in.bookingDate() == null ? LocalDate.now(INDIA) : in.bookingDate();
    }

    private static void requireTypes(QuoteInput in) {
        if (in.serviceTypeId() == null || in.packageTypeId() == null) {
            throw new BusinessRuleException("Choose the service type and the package type.");
        }
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Rate cards belong to a company."));
    }

    private static <T> T tryGet(UUID id, Function<UUID, T> fn) {
        try {
            return fn.apply(id);
        } catch (ResourceNotFoundException e) {
            return null;
        }
    }

    private static <T> T lookup(UUID id, Function<UUID, T> fn, String label) {
        try {
            return fn.apply(id);
        } catch (ResourceNotFoundException e) {
            throw new BusinessRuleException("No such " + label + ": " + id);
        }
    }
}
