package com.courier.modules.customerportal.rates.infrastructure;

import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.BookingRequest;
import com.courier.modules.customerportal.rates.domain.ChargeComponent;
import com.courier.modules.customerportal.rates.domain.ChargeLine;
import com.courier.modules.customerportal.rates.domain.CourierProviderAdapter;
import com.courier.modules.customerportal.rates.domain.ProviderRate;
import com.courier.modules.customerportal.rates.domain.ProviderResult;
import com.courier.modules.customerportal.rates.domain.LabelResult;
import com.courier.modules.customerportal.rates.domain.RateRequest;
import com.courier.modules.customerportal.rates.domain.ShipmentRef;
import com.courier.modules.customerportal.rates.domain.TrackingEvent;
import com.courier.modules.customerportal.rates.domain.TrackingResult;
import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.modules.customerpricing.application.ZoneRateService.Quote;
import com.courier.modules.customerpricing.application.ZoneRateService.QuoteCommand;
import com.courier.modules.master.application.PincodeLocation;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.pickup.application.PickupService;
import com.courier.modules.customerportal.rates.domain.CancelOutcome;
import com.courier.modules.pickup.domain.PickupRequest;
import java.util.UUID;
import com.courier.modules.pickup.domain.PickupStatus;
import com.courier.modules.shipment.application.ShipmentPortalQueries;
import com.courier.modules.tariff.application.TariffQuoteService;
import com.courier.modules.tariff.domain.TariffPriceCalculator;
import com.courier.shared.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * OCCPL's own courier network, priced from the business customer's own rate card (pricing zones,
 * {@code ZoneRateService}) — the same rates booking at the counter uses. No markup. Runs on the request
 * thread: it needs the bound company and the signed-in principal.
 *
 * <p>The rate card charges the higher of actual and volumetric weight (or the zone minimum), a parcel's rounded up to the next
 * full kg, with the divisor a counter booking uses: the customer's own CFT, else the service type's, else the default.
 *
 * <p>A customer with no rate card for the destination gets the company's zone tariff instead (the cash rates, module
 * tariff): one option per service type that has a parcel rate to the delivery zone, with the card's charges and GST.
 * Its round-off is left out, so the portal shows the exact amount.
 *
 * <p>Booking creates a <b>pickup request</b> in OCCPL's own operations flow (module pickup): operations
 * assign it, collect the parcel and book the shipment at the branch, which issues the tracking number. The
 * delivery details, contents and quoted total go into the pickup's remarks for the booking clerk.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OccplNetworkAdapter implements CourierProviderAdapter,
        com.courier.modules.customerportal.rates.application.ShipmentNumberCheck,
        com.courier.modules.customerportal.rates.application.PortalShipmentIssuer {

    public static final String CODE = "OCCPL_NETWORK";
    /** Service code of the option priced from the customer's own rate card (the bulk upload prefers it). */
    public static final String BUSINESS_SERVICE_CODE = "OCCPL_BUSINESS_RATE";
    /** Stored as the option's provider reference on every option priced from the customer's own rate card. */
    public static final String BUSINESS_REFERENCE = "BUSINESS_RATE";

    private final PincodeService pincodes;
    private final ZoneRateService zoneRates;
    private final PickupService pickups;
    private final ShipmentPortalQueries shipments;
    private final TariffQuoteService tariff;
    private final com.courier.modules.shipment.application.ShipmentService shipmentService;
    private final com.courier.modules.company.application.BranchPincodeMappingService branchMappings;
    private final com.courier.modules.customer.application.CustomerPortalLookup customers;
    /** Looked up lazily: this adapter is one of them, and tracking a forwarded shipment asks the courier it went to. */
    private final org.springframework.beans.factory.ObjectProvider<List<CourierProviderAdapter>> allAdapters;

    /** Counts a delivery pincode OCCPL does not serve, for the unserviceable-requests report. Absent in tests built by hand. */
    private com.courier.modules.master.application.ServiceabilityService serviceability;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setServiceability(com.courier.modules.master.application.ServiceabilityService serviceability) {
        this.serviceability = serviceability;
    }

    /** Logs a delivery PIN code we do not serve for the demand report. Absent in tests built by hand. */
    private com.courier.modules.master.application.PincodeDemandLog demand;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDemand(com.courier.modules.master.application.PincodeDemandLog demand) {
        this.demand = demand;
    }

    /** Keeps the quote's docket / mathadi / packing apart on the issued shipment, for the tax invoice. Absent in tests built by hand. */
    private com.courier.modules.shipment.application.ShipmentChargeBreakupService chargeBreakup;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setChargeBreakup(com.courier.modules.shipment.application.ShipmentChargeBreakupService chargeBreakup) {
        this.chargeBreakup = chargeBreakup;
    }

    /** The quoted DOCKET / MATHADI / PACKING lines on the issued shipment's charge row (they stay summed in its handling charge). */
    void recordCardCharges(BookingRequest b, com.courier.modules.shipment.domain.Shipment s) {
        if (chargeBreakup == null || b.charges() == null) {
            return;
        }
        try {
            chargeBreakup.recordCardCharges(b.companyId(), s.getId(), chargeCode(b.charges(), "DOCKET"),
                    chargeCode(b.charges(), "MATHADI"), chargeCode(b.charges(), "PACKING"));
        } catch (RuntimeException e) {
            // Only the invoice's column split; never fails a booking.
            log.warn("Charge breakup not kept for shipment {}: {}", s.getShipmentNumber(), e.getMessage());
        }
    }

    /** The sum of the quote's lines with this code, or null when it has none. */
    static BigDecimal chargeCode(List<ChargeLine> lines, String code) {
        BigDecimal sum = null;
        for (ChargeLine l : lines) {
            if (code.equals(l.code()) && l.amount() != null) {
                sum = sum == null ? l.amount() : sum.add(l.amount());
            }
        }
        return sum;
    }

    /** The customer's own CFT. Absent in tests built by hand. */
    private com.courier.modules.charge.application.BookingChargeService bookingCharges;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBookingCharges(com.courier.modules.charge.application.BookingChargeService bookingCharges) {
        this.bookingCharges = bookingCharges;
    }

    private com.courier.modules.pricing.application.PricingProperties pricing;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPricing(com.courier.modules.pricing.application.PricingProperties pricing) {
        this.pricing = pricing;
    }

    /**
     * What a card is charged on when it is more than the actual weight: the volumetric weight, or the customer's own minimum
     * chargeable weight on this service type when that is higher. Null for a document, or with neither.
     */
    BigDecimal volumetricKg(RateRequest r, com.courier.modules.master.domain.ServiceType type, UUID packageTypeId) {
        BigDecimal volumetric = sizeKg(r, type, packageTypeId);
        BigDecimal minimum = minWeight(r, type == null ? null : type.getId(), packageTypeId);
        return minimum == null || volumetric != null && volumetric.compareTo(minimum) >= 0 ? volumetric : minimum;
    }

    /** L x W x H x packages / the divisor for this service type ({@code null}: an all-services card); null for a document. */
    private BigDecimal sizeKg(RateRequest r, com.courier.modules.master.domain.ServiceType type, UUID packageTypeId) {
        if (r.document() || r.lengthCm() == null || r.breadthCm() == null || r.heightCm() == null) {
            return null;
        }
        boolean air = type != null && (type.getNetwork() == com.courier.modules.master.domain.ServiceNetwork.AIR
                || type.getNetwork() == com.courier.modules.master.domain.ServiceNetwork.AIR_CARGO);
        Integer cft = bookingCharges == null ? null : bookingCharges.cft(r.customerId(), type == null ? null : type.getId(), packageTypeId, air);
        BigDecimal divisor = com.courier.modules.pricing.domain.VolumetricCalculator.divisor(
                cft != null ? cft : type == null ? null : type.getVolumetricDivisor(),
                pricing == null ? BigDecimal.valueOf(5000) : pricing.toConfiguration().volumetricDivisor());
        return com.courier.modules.pricing.domain.VolumetricCalculator.calculate(r.lengthCm(), r.breadthCm(), r.heightCm(), divisor)
                .multiply(BigDecimal.valueOf(Math.max(1, r.packageCount())));
    }

    /** The customer's own minimum chargeable weight on this service type; null for a document or without one. */
    private BigDecimal minWeight(RateRequest r, UUID serviceTypeId, UUID packageTypeId) {
        return r.document() || bookingCharges == null ? null : bookingCharges.minWeight(r.customerId(), serviceTypeId, packageTypeId);
    }

    private void countUnserviceable(String pincode) {
        if (serviceability == null) {
            return;
        }
        try {
            serviceability.check(pincode, null, null, com.courier.modules.master.domain.UnserviceableRequest.Source.PORTAL);
        } catch (RuntimeException e) {
            // never stops pricing; a malformed pincode is simply not counted
        }
    }

    @Override public String code() { return CODE; }
    @Override public String displayName() { return "OCCPL Network"; }
    @Override public boolean external() { return false; }
    @Override public boolean configured() { return true; }

    @Override
    public ProviderResult getRates(RateRequest r) {
        Optional<Pincode> pickup = find(r.pickupPincode());
        if (pickup.isEmpty() || !pickup.get().isServiceable() || !pickup.get().isPickupAvailable()) {
            return unavailable("OCCPL network does not pick up from " + r.pickupPincode() + ".");
        }
        PincodeLocation delivery = pincodes.location(r.deliveryPincode()).orElse(null);
        if (delivery == null || !delivery.serviceable() || delivery.districtId() == null) {
            countUnserviceable(r.deliveryPincode());
            if (demand != null) {
                demand.missed(r.deliveryPincode(), null, r.document() ? com.courier.modules.master.domain.ServiceNetwork.DOCUMENT : null,
                        r.customerId(), null);
            }
            return unavailable("OCCPL network does not deliver to " + r.deliveryPincode() + ".");
        }
        if (r.cod() && !delivery.codAvailable()) {
            return unavailable("Cash on delivery is not available at " + r.deliveryPincode() + " on OCCPL network.");
        }
        // Priced for the package type the booking will be filed under.
        UUID packageTypeId = shipmentService.portalPackageTypeId(r.companyId(), r.document());
        // A return pickup is priced the other way: on the customer's zone of the place it is collected from.
        PincodeLocation rateTo = r.returnPickup() ? pincodes.location(r.pickupPincode()).filter(l -> l.districtId() != null).orElse(delivery) : delivery;
        List<ZoneRateService.ServiceQuote> cards = zoneRates.calculateEach(new QuoteCommand(r.customerId(), rateTo.districtId(),
                rateTo.cityId(), com.courier.modules.pricing.domain.ChargeableWeightCalculator.charged(r.actualWeightKg(), r.document()),
                r.document() ? null : r.declaredValue(), !r.document() && delivery.odaApplicable(), LocalDate.now(), null,   // a document: no FOV, no ODA
                r.packageCount()), type -> com.courier.modules.pricing.domain.ChargeableWeightCalculator.roundUp(volumetricKg(r, type, packageTypeId)));
        if (cards.isEmpty()) {
            // No zone / no active card / no slab for this weight: the customer has no contract price here.
            log.debug("No OCCPL network rate for customer {} to {}", r.customerId(), r.deliveryPincode());
            return tariffRates(r);
        }
        // One option per service type the customer has a card for (AIR, SURFACE...), or one "Standard" option for an
        // all-services card. Service types the customer has no card for are priced at the company's rates.
        List<ProviderRate> rates = new ArrayList<>(cards.stream()
                .map(c -> withOdaRates(businessRate(c, minWeight(r, c.serviceTypeId(), packageTypeId)), c, r)).toList());
        if (cards.stream().noneMatch(c -> c.serviceTypeId() == null)) {
            java.util.Set<String> covered = cards.stream().map(c -> c.serviceTypeCode() == null ? "" : c.serviceTypeCode().toUpperCase())
                    .collect(java.util.stream.Collectors.toSet());
            tariffQuotes(r).stream().filter(t -> !covered.contains(t.serviceTypeCode().toUpperCase()))
                    .map(OccplNetworkAdapter::tariffRate).forEach(rates::add);
        }
        return ProviderResult.available(CODE, displayName(), rates);
    }

    /** ODA rates by distance and weight. Absent in tests built by hand. */
    private com.courier.modules.oda.application.OdaChargeService odaCharges;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOdaCharges(com.courier.modules.oda.application.OdaChargeService odaCharges) {
        this.odaCharges = odaCharges;
    }

    /** The option with the ODA rates' charge in place of the zone card's own; unchanged when none apply. */
    private ProviderRate withOdaRates(ProviderRate rate, ZoneRateService.ServiceQuote c, RateRequest r) {
        if (odaCharges == null) {
            return rate;
        }
        return odaCharges.charge(new com.courier.modules.oda.application.OdaChargeService.Shipment(r.customerId(), c.serviceTypeId(),
                        r.document(), r.pickupPincode(), r.deliveryPincode(), c.quote().chargeableWeight(), r.returnPickup()))
                .map(o -> {
                    List<ChargeLine> lines = new ArrayList<>(rate.charges().stream().filter(l -> !"ODA".equals(l.code())).toList());
                    add(lines, "ODA", "Out-of-delivery-area charge", ChargeComponent.REMOTE_AREA, o.amount());
                    return rate.withCharges(lines);
                }).orElse(rate);
    }

    /** An option priced from the customer's own rate card; the {@code BUSINESS_RATE} reference marks it (the bulk upload prefers these). */
    static ProviderRate businessRate(ZoneRateService.ServiceQuote c, BigDecimal customerMinimum) {
        Quote q = c.quote();
        List<ChargeLine> lines = new ArrayList<>();
        lines.add(new ChargeLine("FREIGHT", "Freight", ChargeComponent.FREIGHT, q.freight()));
        add(lines, "DOCKET", "Docket charge", ChargeComponent.HANDLING, q.docketCharge());
        add(lines, "MATHADI", "Mathadi (loading) charge", ChargeComponent.HANDLING, q.mathadiCharge());
        add(lines, "PACKING", "Packing charge", ChargeComponent.HANDLING, q.packCharge());
        add(lines, "ODA", "Out-of-delivery-area charge", ChargeComponent.REMOTE_AREA, q.odaCharge());
        add(lines, "FUEL", "Fuel surcharge", ChargeComponent.FUEL_SURCHARGE, q.fuelSurcharge());
        add(lines, "FOV", "Risk cover (FOV)", ChargeComponent.INSURANCE, q.fovCharge());
        // A card with a minimum chargeable weight above 1 kg says so (e.g. Cargo: 20 kg), whatever the parcel weighs.
        BigDecimal minimum = q.minChargeableWeight() == null ? customerMinimum
                : customerMinimum == null ? q.minChargeableWeight() : q.minChargeableWeight().max(customerMinimum);
        String note = minimum != null && minimum.compareTo(BigDecimal.ONE) > 0
                ? "Minimum chargeable weight " + minimum.stripTrailingZeros().toPlainString() + " kg" : null;
        // A parcel charged the card's minimum freight says so, so a light parcel's price is not a surprise.
        if (q.minFreightApplied()) {
            note = note == null ? "Minimum freight applies" : note + " · minimum freight applies";
        }
        if (c.serviceTypeId() == null) {
            return new ProviderRate(BUSINESS_SERVICE_CODE, "OCCPL Standard", "SURFACE", null, null, q.chargeableWeight(), lines,
                    BUSINESS_REFERENCE, null, note);
        }
        String code = c.serviceTypeCode() == null ? "SERVICE" : c.serviceTypeCode().toUpperCase();
        // The mode label is the service type's name (CARGO, not its code CRG), which is what the portal shows and filters by.
        String name = c.serviceTypeName() == null ? code : c.serviceTypeName();
        String mode = name.toUpperCase().length() <= 20 ? name.toUpperCase() : name.toUpperCase().substring(0, 20);
        return new ProviderRate("OCCPL_" + code, "OCCPL " + name, mode,
                null, null, q.chargeableWeight(), lines, BUSINESS_REFERENCE, null, note);
    }

    /** The company's zone tariff for parcels, one option per service type; unavailable when it has none. */
    private ProviderResult tariffRates(RateRequest r) {
        List<TariffQuoteService.Quote> quotes = tariffQuotes(r);
        if (quotes.isEmpty()) {
            return unavailable("No OCCPL network rate is set up for this destination and weight. Contact your account manager.");
        }
        return ProviderResult.available(CODE, displayName(), quotes.stream().map(OccplNetworkAdapter::tariffRate).toList());
    }

    private List<TariffQuoteService.Quote> tariffQuotes(RateRequest r) {
        try {
            TariffQuoteService.QuoteInput input = new TariffQuoteService.QuoteInput(r.pickupPincode(), r.deliveryPincode(), null, null,
                    r.actualWeightKg(), r.lengthCm(), r.breadthCm(), r.heightCm(), r.packageCount(), r.declaredValue(),
                    r.cod(), null, r.customerId(), r.returnPickup());
            if (r.document()) {
                // Documents are priced on the tariff's document lanes; a tariff without any prices them as a parcel, as before.
                List<TariffQuoteService.Quote> documents = tariff.quoteOptions(input, true);
                if (!documents.isEmpty()) {
                    return documents;
                }
            }
            return tariff.quoteOptions(input, false);
        } catch (ApiException e) {
            log.debug("No zone tariff rate from {} to {}: {}", r.pickupPincode(), r.deliveryPincode(), e.getMessage());
            return List.of();
        }
    }

    static ProviderRate tariffRate(TariffQuoteService.Quote q) {
        TariffPriceCalculator.Price p = q.price();
        List<ChargeLine> lines = new ArrayList<>();
        lines.add(new ChargeLine("FREIGHT", "Freight", ChargeComponent.FREIGHT, p.freight().amount()));
        for (TariffPriceCalculator.ChargeLine c : p.charges()) {
            add(lines, c.code(), c.name(), component(c.code()), c.amount());
        }
        for (TariffPriceCalculator.TaxLine t : p.taxes()) {
            add(lines, t.code(), t.code() + " " + t.percent().stripTrailingZeros().toPlainString() + "%", ChargeComponent.TAX, t.amount());
        }
        String mode = q.serviceTypeCode().length() <= 20 ? q.serviceTypeCode() : q.serviceTypeCode().substring(0, 20);
        return new ProviderRate("OCCPL_" + q.serviceTypeCode(), "OCCPL " + q.serviceTypeName(), mode,
                q.deliveryDays(), q.deliveryDays(), p.chargeableWeightKg(), lines, q.card().getCode(), null);
    }

    private static ChargeComponent component(String chargeCode) {
        return switch (chargeCode) {
            case "FUEL" -> ChargeComponent.FUEL_SURCHARGE;
            case "COD" -> ChargeComponent.COD;
            case "ODA" -> ChargeComponent.REMOTE_AREA;
            case "FOV", "INSURANCE" -> ChargeComponent.INSURANCE;
            case "DOCKET", "HAMALI", "MATHADI", "PACKING", "HANDLING" -> ChargeComponent.HANDLING;
            default -> ChargeComponent.OTHER;
        };
    }

    @Override
    public BookingOutcome book(BookingRequest request) {
        BookingRequest b = request;
        if (b.shipmentNumber() != null && shipmentService.isShipmentNumberInUse(b.companyId(), b.shipmentNumber())) {
            return BookingOutcome.rejected("SHIPMENT_NUMBER_TAKEN", "Shipment number " + b.shipmentNumber() + " is already in use.");
        }
        if (b.shipmentNumber() == null && b.customerSeries()) {
            // A portal booking without a number of its own: the next number of the customer's own series (V224).
            b = b.withShipmentNumber(customerSeriesNumber(b));
        }
        PincodeLocation pickupAt = pincodes.location(b.pickup().pincode()).orElse(null);
        PickupRequest p;
        try {
            p = pickups.createFromCustomerPortal(new PickupService.SaveCommand(
                    b.customerId(), b.pickup().name(), b.pickup().phone(), b.pickup().address(), b.pickup().city(),
                    pickupAt == null ? null : pickupAt.districtId(), b.pickup().pincode(), b.rate().packageCount(),
                    b.rate().actualWeightKg(), null, null, remarks(b), null, null));
        } catch (ApiException e) {
            // Local validation refused it inside our own transaction: nothing was created.
            return BookingOutcome.rejected("PICKUP_REFUSED", e.getMessage());
        }
        if (b.shipmentNumber() != null) {
            // On the pickup from the start, so the branch sees the number and books the parcel with it if it is not issued now.
            pickups.reserveShipmentNo(p.getId(), b.shipmentNumber());
        }
        // The shipment (AWB and shipment number) is issued now, at the branch the pickup pincode is mapped to — or, when that pincode
        // has no branch taking bookings, at the customer's home branch — so the branch only collects the parcel. If there is no
        // such branch, or issuing fails, the pickup stands alone and the branch books it later; the reason goes back to the customer.
        String why;
        Issuing issuing = issuingBranch(b.customerId(), b.companyId(), b.pickup().pincode(), pickupAt);
        if (issuing.branch() != null) {
            try {
                com.courier.modules.company.domain.Branch branch = issuing.branch();
                com.courier.modules.shipment.domain.Shipment s = shipmentService.createFromPortalBooking(portalShipment(b, branch));
                recordCardCharges(b, s);
                pickups.attachPortalShipment(p.getId(), s.getId(), s.getShipmentNumber(), branch.getId());
                return BookingOutcome.booked(p.getPickupNo(), s.getShipmentNumber(), null,   // the number customers see
                        "Shipment " + s.getShipmentNumber() + " booked. "
                                + branch.getBranchName() + " will arrange the pickup (" + p.getPickupNo() + ").");
            } catch (RuntimeException e) {
                log.warn("Shipment not issued for pickup {} at branch {}; the branch will book it: {}", p.getPickupNo(),
                        issuing.branch().getBranchCode(), e.getMessage(), e);
                why = e instanceof ApiException && e.getMessage() != null ? e.getMessage() : "the shipment could not be created";
            }
        } else {
            log.warn("Shipment not issued for pickup {}: {}", p.getPickupNo(), issuing.problem());
            why = issuing.problem();
        }
        return BookingOutcome.booked(p.getPickupNo(), null, null, b.shipmentNumber() != null
                ? "Pickup " + p.getPickupNo() + " requested; no shipment number yet (" + why + "). The branch books it as shipment "
                        + b.shipmentNumber() + " when it is collected."
                : "Pickup " + p.getPickupNo() + " requested; no shipment number yet (" + why + "). The branch issues it when the "
                        + "parcel is collected and booked.");
    }

    @Override
    public BookingOutcome issueForPickup(BookingRequest request, String pickupNo) {
        return issueForPickup(request, pickupNo, null);
    }

    @Override
    public BookingOutcome issueForPickup(BookingRequest request, String pickupNo, UUID branchId) {
        PickupRequest p = pickupNo == null ? null : pickups.findByNumberForCustomer(pickupNo, request.customerId()).orElse(null);
        if (p == null) {
            return BookingOutcome.rejected("PICKUP_NOT_FOUND", "Pickup " + pickupNo + " was not found for this customer.");
        }
        if (p.getShipmentId() != null) {
            return BookingOutcome.booked(p.getPickupNo(), p.getShipmentNo(), null, "Already has shipment " + p.getShipmentNo() + ".");
        }
        if (p.getStatus() == PickupStatus.CANCELLED || p.getStatus() == PickupStatus.FAILED || p.getStatus() == PickupStatus.BOOKED) {
            return BookingOutcome.rejected("PICKUP_CLOSED", "Pickup " + p.getPickupNo() + " is " + p.getStatus().name().toLowerCase()
                    + "; nothing to issue.");
        }
        // The number reserved on the pickup at booking (the sheet's own or the customer's series), else the branch numbers it.
        String number = p.getShipmentNo() != null && !p.getShipmentNo().isBlank() ? p.getShipmentNo().trim() : request.shipmentNumber();
        if (number != null && shipmentService.isShipmentNumberInUse(request.companyId(), number)) {
            return BookingOutcome.rejected("SHIPMENT_NUMBER_TAKEN", "Shipment number " + number + " is already used by another shipment.");
        }
        PincodeLocation pickupAt = pincodes.location(request.pickup().pincode()).orElse(null);
        Issuing issuing = branchId == null
                ? issuingBranch(request.customerId(), request.companyId(), request.pickup().pincode(), pickupAt)
                : branchMappings.findBranchInCompany(branchId).filter(OccplNetworkAdapter::takesBookings)
                        .map(x -> new Issuing(x, null)).orElseGet(() -> new Issuing(null, "your branch does not take bookings"));
        if (issuing.branch() == null) {
            return BookingOutcome.rejected("NO_BRANCH", "No shipment number: " + issuing.problem() + ".");
        }
        if (number == null && request.customerSeries()) {
            // An older pickup that reserved no number: the customer's own series, like a new portal booking. Taken only now
            // that a branch can issue it, so a pickup with nowhere to go does not use up numbers.
            number = customerSeriesNumber(request);
        }
        BookingRequest b = number == null ? request : request.withShipmentNumber(number);
        try {
            com.courier.modules.shipment.domain.Shipment s = shipmentService.createFromPortalBooking(portalShipment(b, issuing.branch()));
            recordCardCharges(b, s);
            pickups.attachPortalShipment(p.getId(), s.getId(), s.getShipmentNumber(), issuing.branch().getId());
            return BookingOutcome.booked(p.getPickupNo(), s.getShipmentNumber(), null,
                    "Shipment " + s.getShipmentNumber() + " issued at " + issuing.branch().getBranchName() + ".");
        } catch (ApiException e) {
            return BookingOutcome.rejected("SHIPMENT_REFUSED", e.getMessage());
        }
    }

    /** The branch a portal shipment is issued at, or why there is none. */
    record Issuing(com.courier.modules.company.domain.Branch branch, String problem) {
    }

    /**
     * The branch the pickup pincode is mapped to when it takes bookings, else the customer's home branch when that one does
     * (active, bookings allowed, not a pickup-and-delivery partner). Both missing: no branch, with the reason in words.
     */
    Issuing issuingBranch(UUID customerId, UUID companyId, String pickupPincode, PincodeLocation pickupAt) {
        Optional<com.courier.modules.company.domain.Branch> mapped = pickupAt == null ? Optional.empty()
                : branchMappings.findBranchForPincode(pickupAt.pincodeId());
        if (mapped.filter(OccplNetworkAdapter::takesBookings).isPresent()) {
            return new Issuing(mapped.get(), null);
        }
        Optional<com.courier.modules.company.domain.Branch> home = customers.findActiveBusinessCustomer(companyId, customerId)
                .map(com.courier.modules.customer.domain.Customer::getHomeBranchId)
                .flatMap(branchMappings::findBranchInCompany);
        if (home.filter(OccplNetworkAdapter::takesBookings).isPresent()) {
            return new Issuing(home.get(), null);
        }
        String atPickup = pickupAt == null ? "pickup pincode " + pickupPincode + " is not in the pincode master"
                : mapped.map(x -> "branch " + x.getBranchName() + " (pickup pincode " + pickupPincode + ") is not taking bookings")
                .orElse("pickup pincode " + pickupPincode + " is not mapped to a branch");
        String atHome = home.map(x -> "home branch " + x.getBranchName() + " is not taking bookings")
                .orElse("no home branch is set for this customer");
        return new Issuing(null, atPickup + ", and " + atHome);
    }

    private static boolean takesBookings(com.courier.modules.company.domain.Branch x) {
        return x.isActive() && x.isAllowBooking()
                && x.getBranchType() != com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER;
    }

    @Override
    public Optional<String> whyNoShipmentNumber(UUID companyId, UUID customerId, String pickupPincode, String paymentMode,
                                                String serviceCode) {
        PincodeLocation pickupAt = pickupPincode == null ? null : pincodes.location(pickupPincode).orElse(null);
        Issuing issuing = issuingBranch(customerId, companyId, pickupPincode, pickupAt);
        if (issuing.branch() == null) {
            return Optional.of(issuing.problem());
        }
        String mode = paymentMode == null ? "PREPAID" : paymentMode.toUpperCase(java.util.Locale.ROOT);
        boolean credit = customers.findActiveBusinessCustomer(companyId, customerId)
                .map(c -> c.getDefaultPaymentMode() == com.courier.modules.customer.domain.CustomerPaymentMode.CREDIT).orElse(false);
        // The same payment kind portalShipment() books with.
        String kind = "TOPAY".equals(mode) ? "TOPAY" : "COD".equals(mode) ? "COD" : credit ? "CREDIT" : "PAID";
        return shipmentService.portalBookingSetupProblem(kind, serviceCode);
    }

    /** The next number of the customer's own series; null (the monthly number) when the customer has no usable code. */
    private String customerSeriesNumber(BookingRequest b) {
        String code = customers.findActiveBusinessCustomer(b.companyId(), b.customerId())
                .map(com.courier.modules.customer.domain.Customer::getCustomerCode).orElse(null);
        return shipmentService.nextCustomerShipmentNumber(b.companyId(), b.customerId(), code);
    }

    @Override
    public boolean canCancelBooking(UUID companyId, UUID customerId, String orderRef) {
        return orderRef != null && pickups.isCancellableForCustomer(orderRef, customerId);
    }

    @Override
    public com.courier.modules.customerportal.rates.domain.PickupSchedule pickupSchedule(UUID companyId, UUID customerId, String orderRef) {
        if (orderRef == null) {
            return com.courier.modules.customerportal.rates.domain.PickupSchedule.NONE;
        }
        return pickups.findByNumberForCustomer(orderRef, customerId)
                .map(p -> new com.courier.modules.customerportal.rates.domain.PickupSchedule(p.getPreferredDate(), p.getPreferredSlot()))
                .orElse(com.courier.modules.customerportal.rates.domain.PickupSchedule.NONE);
    }

    @Override
    public CancelOutcome reschedulePickup(UUID companyId, UUID customerId, String orderRef, java.time.LocalDate date, String slot) {
        if (orderRef == null || pickups.findByNumberForCustomer(orderRef, customerId).isEmpty()) {
            return CancelOutcome.notFound("The pickup for this booking was not found.");
        }
        try {
            pickups.rescheduleForCustomer(orderRef, customerId, date, slot);
            return CancelOutcome.cancelled("The pickup time was changed.");
        } catch (ApiException e) {
            return CancelOutcome.failed(e.getMessage());
        }
    }

    @Override
    public com.courier.modules.customerportal.rates.domain.DeliveryIssue deliveryIssue(UUID companyId, UUID customerId, String orderRef) {
        UUID shipmentId = orderRef == null ? null
                : pickups.findByNumberForCustomer(orderRef, customerId).map(PickupRequest::getShipmentId).orElse(null);
        if (shipmentId == null) {
            return null;
        }
        return shipments.deliveryIssue(companyId, shipmentId).map(d -> new com.courier.modules.customerportal.rates.domain.DeliveryIssue(
                d.attempts(), d.reason(), d.note(), d.at(), d.open(), d.returnFlagged(), d.choice(), d.choiceLabel(), d.choiceDate(),
                d.receiverAddress(), d.receiverPhone())).orElse(null);
    }

    @Override
    public CancelOutcome chooseDelivery(UUID companyId, UUID customerId, String orderRef, String choice, java.time.LocalDate date,
                                        String address, String phone) {
        UUID shipmentId = orderRef == null ? null
                : pickups.findByNumberForCustomer(orderRef, customerId).map(PickupRequest::getShipmentId).orElse(null);
        if (shipmentId == null) {
            return CancelOutcome.notFound("The shipment for this booking was not found.");
        }
        com.courier.modules.shipment.domain.DeliveryChoice c;
        try {
            c = com.courier.modules.shipment.domain.DeliveryChoice.valueOf(choice == null ? "" : choice.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return CancelOutcome.failed("Choose deliver again, a new address, or return.");
        }
        try {
            shipmentService.recordDeliveryChoice(shipmentId, c, date, address, phone);
            return CancelOutcome.cancelled("Thank you. We have passed this to the branch.");
        } catch (ApiException e) {
            return CancelOutcome.failed(e.getMessage());
        }
    }

    @Override
    public com.courier.modules.customerportal.rates.domain.ProofOfDelivery proofOfDelivery(UUID companyId, UUID customerId, String orderRef) {
        UUID shipmentId = orderRef == null ? null
                : pickups.findByNumberForCustomer(orderRef, customerId).map(PickupRequest::getShipmentId).orElse(null);
        if (shipmentId == null) {
            return null;
        }
        return shipments.proofOfDelivery(companyId, shipmentId).map(com.courier.modules.customerportal.rates.domain.ProofOfDelivery::of)
                .orElse(null);
    }

    @Override
    public java.time.Instant codCollectedAt(UUID companyId, UUID customerId, String orderRef) {
        UUID shipmentId = orderRef == null ? null
                : pickups.findByNumberForCustomer(orderRef, customerId).map(PickupRequest::getShipmentId).orElse(null);
        return shipmentId == null ? null : shipments.codCollectedAt(companyId, shipmentId).orElse(null);
    }

    /** Cancels the shipment issued at booking (freeing its number), then the pickup request, while the parcel is still with the customer. */
    @Override
    public CancelOutcome cancelBooking(UUID companyId, UUID customerId, String orderRef, String reason) {
        PickupRequest pickup = orderRef == null ? null : pickups.findByNumberForCustomer(orderRef, customerId).orElse(null);
        if (pickup == null) {
            return CancelOutcome.notFound("The pickup for this booking was not found.");
        }
        // Checked before anything is changed, so a collected parcel never leaves a half-cancelled booking behind.
        if (!pickups.isCancellableForCustomer(orderRef, customerId)) {
            return CancelOutcome.failed("This parcel has already been collected, so the booking can no longer be cancelled.");
        }
        try {
            if (pickup.getShipmentId() != null) {
                shipmentService.cancelFromPortal(pickup.getShipmentId(), reason);
            }
            pickups.cancelForCustomer(orderRef, customerId, reason);
            return CancelOutcome.cancelled("The booking was cancelled.");
        } catch (ApiException e) {
            return CancelOutcome.failed(e.getMessage());
        }
    }

    private com.courier.modules.shipment.application.command.PortalShipmentCommand portalShipment(BookingRequest b,
                                                                                                  com.courier.modules.company.domain.Branch branch) {
        BigDecimal freight = BigDecimal.ZERO, fuel = BigDecimal.ZERO, handling = BigDecimal.ZERO, oda = BigDecimal.ZERO,
                insurance = BigDecimal.ZERO, gst = BigDecimal.ZERO, other = BigDecimal.ZERO;
        for (ChargeLine l : b.charges()) {
            switch (l.component()) {
                case FREIGHT -> freight = freight.add(l.amount());
                case FUEL_SURCHARGE -> fuel = fuel.add(l.amount());
                case HANDLING -> handling = handling.add(l.amount());
                case REMOTE_AREA -> oda = oda.add(l.amount());
                case INSURANCE -> insurance = insurance.add(l.amount());
                case TAX -> gst = gst.add(l.amount());
                default -> other = other.add(l.amount());
            }
        }
        boolean credit = customers.findActiveBusinessCustomer(b.companyId(), b.customerId())
                .map(c -> c.getDefaultPaymentMode() == com.courier.modules.customer.domain.CustomerPaymentMode.CREDIT).orElse(false);
        String kind = b.rate().topay() ? "TOPAY" : b.rate().cod() ? "COD" : credit ? "CREDIT" : "PAID";
        return new com.courier.modules.shipment.application.command.PortalShipmentCommand(branch.getId(), b.customerId(), b.reference(),
                b.pickup().pincode(), b.delivery().pincode(),
                b.pickup().name(), b.pickup().address(), b.pickup().phone(),
                b.delivery().name(), b.delivery().address(), b.delivery().phone(),
                b.pickup().city() == null || b.pickup().city().isBlank() ? branch.getCity() : b.pickup().city(),
                b.delivery().city() == null || b.delivery().city().isBlank() ? null : b.delivery().city(), kind, b.serviceCode(), b.contents(), b.rate().declaredValue(),
                b.rate().packageCount(), b.rate().actualWeightKg(), b.chargeableWeightKg(), b.rate().lengthCm(), b.rate().breadthCm(), b.rate().heightCm(),
                freight, fuel, handling, oda, insurance, gst, other, b.customerTotal(),
                b.rate().cod() ? b.rate().collectAmount() : null, b.returnOf() != null, b.ucode(), b.installationRequired(),
                b.shipmentNumber(), b.rate().document());
    }

    private static final String DROPPED = "Received at branch";

    /**
     * The pickup's own steps, then — once the branch has booked the parcel — the shipment's status history.
     * Both are this customer's only (the pickup is looked up by number for the signed-in customer).
     */
    @Override
    public TrackingResult track(ShipmentRef ref) {
        Optional<PickupRequest> found = ref.providerOrderRef() == null ? Optional.empty()
                : pickups.findByNumberForCustomer(ref.providerOrderRef(), ref.customerId());
        if (found.isEmpty()) {
            return TrackingResult.unavailable("This pickup request could not be found. Please contact support.");
        }
        PickupRequest p = found.get();
        List<TrackingEvent> events = new ArrayList<>();
        event(events, p.getCreatedAt(), "Pickup requested", p.getCity(), "Pickup " + p.getPickupNo() + " requested");
        event(events, p.getAssignedAt(), "Pickup assigned", null, "Assigned to a pickup team");
        event(events, p.getAcceptedAt(), "Pickup accepted", null, null);
        event(events, p.getStartedAt(), "Out for pickup", null, null);
        // A self drop was never collected from the customer: the branch received it (its history step below names the branch).
        if (!p.isSelfDrop()) {
            event(events, p.getPickedUpAt(), "Picked up", p.getCity(), null);
        }
        boolean dropShown = false;
        boolean branchSeen = false;
        if (p.getStatus() == PickupStatus.CANCELLED) {
            event(events, p.getUpdatedAt(), "Pickup cancelled", null, p.getCancelReason());
        } else if (p.getStatus() == PickupStatus.FAILED) {
            event(events, p.getUpdatedAt(), "Pickup failed", null, p.getFailReason());
        }
        String status = ProviderTimes.label("PICKUP_" + p.getStatus().name());
        String trackingNumber = null;
        String location = null;
        if (p.getShipmentId() != null) {
            Optional<ShipmentPortalQueries.PortalTimeline> timeline =
                    shipments.timelineOfPickupShipment(ref.companyId(), p.getShipmentId());
            if (timeline.isPresent()) {
                ShipmentPortalQueries.PortalTimeline t = timeline.get();
                trackingNumber = t.shipment().shipmentNumber() != null ? t.shipment().shipmentNumber()
                        : t.shipment().trackingNumber();
                status = ProviderTimes.label(t.shipment().status().name());
                if (t.shipment().rto()) {
                    // Being sent back: the customer sees one plain step, not the hub-by-hub return legs.
                    status = t.shipment().status() == com.courier.modules.shipment.domain.ShipmentStatus.RETURNED
                            ? "Returned to you (RTO delivered)" : "Returning to you (RTO)";
                }
                for (ShipmentPortalQueries.PortalStep step : t.steps()) {
                    // The portal's own Booked step has no branch; the first one that has is the self drop: still Booked at the
                    // booking branch, In scan at any other.
                    boolean drop = p.isSelfDrop() && !branchSeen && step.branchName() != null
                            && (step.status() == com.courier.modules.shipment.domain.ShipmentStatus.BOOKED
                                || step.status() == com.courier.modules.shipment.domain.ShipmentStatus.IN_SCAN);
                    branchSeen |= step.branchName() != null;
                    dropShown |= drop;
                    event(events, step.at(), drop ? DROPPED : ProviderTimes.label(step.status().name()), step.branchName(), null);
                    if (step.branchName() != null) {
                        location = step.branchName();
                    }
                }
                if (t.forwarded() != null) {
                    // Handed to a courier from the hub: follow it too. The customer keeps the OCCPL tracking number.
                    String partnerName = t.forwarded().providerCode();
                    var partner = allAdapters.getObject().stream().filter(a -> a.code().equals(t.forwarded().providerCode())).findFirst();
                    if (partner.isPresent()) {
                        partnerName = partner.get().displayName();
                        event(events, t.forwarded().at(), "Handed to " + partnerName, location, t.forwarded().awb() == null ? null
                                : partnerName + " tracking number " + t.forwarded().awb());
                        status = "Handed to " + partnerName;
                        TrackingResult theirs = partner.get().track(new ShipmentRef(ref.companyId(), ref.customerId(), ref.reference(),
                                t.forwarded().orderRef(), t.forwarded().awb(), t.forwarded().labelUrl()));
                        if (theirs != null && theirs.available()) {
                            if (theirs.status() != null && !theirs.status().isBlank()) {
                                status = theirs.status();
                            }
                            if (theirs.currentLocation() != null) {
                                location = theirs.currentLocation();
                            }
                            if (theirs.events() != null) {
                                events.addAll(theirs.events());
                            }
                        }
                    }
                }
            }
        }
        if (p.isSelfDrop() && !dropShown) {
            event(events, p.getPickedUpAt(), DROPPED, null, null); // dropped before its shipment was booked, or before this was recorded
        }
        events.sort(Comparator.comparing(TrackingEvent::at).reversed());
        return TrackingResult.of(status, trackingNumber, location, events);
    }

    @Override
    public LabelResult label(ShipmentRef ref) {
        return LabelResult.notAvailable("Print the label from your booking: the tracking number is on it.");
    }

    private static void event(List<TrackingEvent> events, Instant at, String status, String location,
                              String description) {
        if (at != null) {
            events.add(new TrackingEvent(at, status, location, description));
        }
    }

    /** What the pickup team needs to know about payment: To Pay means the freight is collected from the receiver. */
    private static String paymentText(BookingRequest b) {
        if (b.rate().topay()) {
            return "TO PAY: collect INR " + b.customerTotal().toPlainString() + " freight from the receiver on delivery";
        }
        return b.rate().cod() ? "COD" : "prepaid";
    }

    static String remarks(BookingRequest b) {
        String text = (b.returnOf() == null ? "" : "RETURN PICKUP: collect from the buyer and bring back to the customer. ")
                + (b.shipmentNumber() == null ? "" : "USE SHIPMENT NO " + b.shipmentNumber() + ". ")
                + "Portal booking " + b.reference() + (b.serviceCode() == null ? "" : ", service " + b.serviceCode())
                + ". Deliver to " + b.delivery().name() + ", " + b.delivery().phone()
                + ", " + b.delivery().address() + ", " + b.delivery().city() + " " + b.delivery().pincode()
                + ". Contents: " + b.contents() + ". Value " + b.rate().declaredValue().toPlainString()
                + ", " + paymentText(b) + ", " + b.rate().packageCount() + " pkg, "
                + b.rate().lengthCm().toPlainString() + "x" + b.rate().breadthCm().toPlainString() + "x"
                + b.rate().heightCm().toPlainString() + " cm. Quoted total INR " + b.customerTotal().toPlainString() + ".";
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    private Optional<Pincode> find(String code) {
        try {
            return Optional.of(pincodes.findByCode(code));
        } catch (ApiException e) {
            return Optional.empty();
        }
    }

    private static void add(List<ChargeLine> lines, String code, String label, ChargeComponent c, BigDecimal amount) {
        if (amount != null && amount.signum() > 0) {
            lines.add(new ChargeLine(code, label, c, amount));
        }
    }

    private ProviderResult unavailable(String reason) {
        return ProviderResult.unavailable(CODE, displayName(), reason);
    }
}
