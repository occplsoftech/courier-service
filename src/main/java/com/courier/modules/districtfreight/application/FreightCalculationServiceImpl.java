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
import com.courier.shared.exception.RateNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/**
 * Freight calculation for Shipment Booking, backed entirely by District Level Freight's
 * own rate setup ({@link DistrictLevelFreightRepository}). One class, two callers —
 * {@code DistrictLevelFreightController}'s live-preview endpoint and {@code
 * ShipmentServiceImpl}'s authoritative booking-time call — so the rate-card lookup never
 * gets duplicated between a "preview" and a "real" implementation.
 *
 * <p>Sequence: Destination Pincode -&gt; {@link PincodeCoverageLookupPort} -&gt;
 * Destination District -&gt; From Station ({@link BranchLookupPort}) -&gt; {@link
 * DistrictLevelFreightRepository#findByCompanyIdAndBranchIdAndDistrictId} -&gt; {@link
 * DistrictLevelFreight#matchWeightSlab} -&gt; Base Freight -&gt; ODA check -&gt; Total
 * Freight. Every failure throws {@link BusinessRuleException} with a message fit to show
 * the booking clerk directly — never a silent fallback to some other freight source.
 */
@Service
@RequiredArgsConstructor
public class FreightCalculationServiceImpl implements FreightCalculationService {

    private static final int MONEY_SCALE = 2;
    private static final String READ = "isAuthenticated()";

    private final DistrictLevelFreightRepository repository;
    private final BranchLookupPort branchLookup;
    private final PincodeCoverageLookupPort coverageLookup;
    private final PricingZoneService zoneService;
    private final ZoneRateService zoneRateService;
    private final ZoneTariffPort zoneTariff;

    /** Optional so hand-built instances (tests) still work; always present in the application. */
    private NetworkCoveragePort networkCoverage;

    /** Logs a delivery PIN code we do not serve for the demand report. Absent in tests built by hand. */
    private com.courier.modules.master.application.PincodeDemandLog demand;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDemand(com.courier.modules.master.application.PincodeDemandLog demand) {
        this.demand = demand;
    }

    private void missed(String pincode, UUID areaId, String networkLabel, UUID customerId, UUID branchId) {
        if (demand != null) {
            demand.missed(pincode, areaId, java.util.Arrays.stream(com.courier.modules.master.domain.ServiceNetwork.values())
                    .filter(n -> n.label().equals(networkLabel)).findFirst().orElse(null), customerId, branchId);
        }
    }

    /** A business customer's imported rate structure (V177); optional for hand-built instances (tests). */
    private com.courier.modules.customerpricing.application.CustomerRateStructureService rateStructure;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRateStructure(com.courier.modules.customerpricing.application.CustomerRateStructureService rateStructure) {
        this.rateStructure = rateStructure;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNetworkCoverage(NetworkCoveragePort networkCoverage) {
        this.networkCoverage = networkCoverage;
    }

    /** "Allow credit booking without a rate" (V302); optional for hand-built instances (tests), which never allow it. */
    private com.courier.modules.company.application.CompanySettingsService companySettings;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCompanySettings(com.courier.modules.company.application.CompanySettingsService companySettings) {
        this.companySettings = companySettings;
    }

    /** ODA rates by distance and weight; optional for hand-built instances (tests). */
    private com.courier.modules.oda.application.OdaChargeService odaCharges;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOdaCharges(com.courier.modules.oda.application.OdaChargeService odaCharges) {
        this.odaCharges = odaCharges;
    }

    /** A document has no FOV and no ODA charge, on any rate card. */
    private boolean document(TariffInput tariff) {
        return tariff != null && odaCharges != null && odaCharges.isDocument(tariff.packageTypeId());
    }

    /** The ODA rates set the ODA charge when there are any for this booking; else the rate card's own stays. */
    private FreightCalculationResult withOdaRates(FreightCalculationResult priced, UUID customerId, TariffInput tariff) {
        if (odaCharges == null || tariff == null || tariff.serviceTypeId() == null) {
            return priced;
        }
        return odaCharges.charge(new com.courier.modules.oda.application.OdaChargeService.Shipment(customerId, tariff.serviceTypeId(),
                        odaCharges.isDocument(tariff.packageTypeId()), tariff.originPincode(), priced.destinationPincode(),
                        priced.chargeableWeight(), tariff.reversePickup()))
                .map(o -> priced.withOda(o.oda(), o.amount(), o.note()))
                .orElse(priced);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public FreightCalculationResult calculate(UUID bookingBranchId, String destinationPincode,
                                               UUID destinationAreaId, BigDecimal chargeableWeight,
                                               UUID businessCustomerId, BigDecimal declaredValue,
                                               TariffInput tariff) {
        UUID companyId = requireCompany();

        if (bookingBranchId == null) {
            throw new BusinessRuleException("A From Station (booking branch) is required to calculate freight.");
        }
        if (destinationPincode == null || destinationPincode.isBlank()) {
            throw new BusinessRuleException("A destination pincode is required to calculate freight.");
        }
        if (chargeableWeight == null || chargeableWeight.signum() <= 0) {
            throw new BusinessRuleException("Shipment weight must be greater than zero to calculate freight.");
        }

        BranchLookupPort.BranchRef branch = branchLookup.findBranch(bookingBranchId, companyId)
                .orElseThrow(() -> new BusinessRuleException("No such booking branch: " + bookingBranchId));
        if (!branch.active()) {
            throw new BusinessRuleException(
                    "Branch %s is inactive and cannot be used as a From Station.".formatted(branch.branchCode()));
        }

        PincodeCoverageLookupPort.CoverageRef coverage = (destinationAreaId == null
                ? coverageLookup.findByPincode(destinationPincode)
                : coverageLookup.findByPincodeAndArea(destinationPincode, destinationAreaId))
                .orElseThrow(() -> {
                    // With an area picked the pincode is on file, so this is a setup gap.
                    if (destinationAreaId == null) {
                        missed(destinationPincode, null, null, businessCustomerId, bookingBranchId);
                    }
                    return new BusinessRuleException(
                            "Pincode %s is not on file or has no resolvable district — cannot calculate freight."
                                    .formatted(destinationPincode));
                });
        if (!coverage.serviceable()) {
            missed(destinationPincode, destinationAreaId, null, businessCustomerId, bookingBranchId);
            throw new BusinessRuleException(destinationAreaId == null
                    ? "Pincode %s is not serviceable.".formatted(coverage.pincodeCode())
                    : "Service unavailable for %s (%s).".formatted(coverage.cityName(), coverage.pincodeCode()));
        }
        // The service the booking runs on must deliver there too (V171: document, surface and air coverage).
        NetworkCoveragePort.NetworkCoverageRef network = tariff == null || networkCoverage == null ? null
                : networkCoverage.coverage(coverage.pincodeCode(), tariff.serviceTypeId(), tariff.packageTypeId())
                        .orElse(null);
        if (network != null && !network.serviceable()) {
            missed(destinationPincode, null, network.networkLabel(), businessCustomerId, bookingBranchId);
            throw new BusinessRuleException("%s service does not deliver to pincode %s."
                    .formatted(network.networkLabel(), coverage.pincodeCode()));
        }
        boolean document = document(tariff);
        boolean pincodeOda = !document && (network != null && network.oda() != null ? network.oda() : coverage.odaApplicable());
        Integer tatHours = network == null ? null : network.tatHours();
        if (!coverage.districtActive()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a destination.".formatted(coverage.districtCode()));
        }

        // The service delivers there. Without a rate, a business customer's booking may still go ahead when the company
        // allows it (V302): the answer is then "rate pending" with zero amounts instead of a refusal.
        String noRate;
        try {
            FreightCalculationResult priced = price(companyId, branch, coverage, chargeableWeight, businessCustomerId,
                    declaredValue, tariff, pincodeOda, tatHours);
            if (businessCustomerId == null || priced.totalFreight().signum() > 0 || !bookingWithoutRateAllowed()) {
                return withOdaRates(priced, businessCustomerId, tariff);
            }
            noRate = "The rate for this destination and weight is zero.";
        } catch (RateNotFoundException e) {
            if (businessCustomerId == null || !bookingWithoutRateAllowed()) {
                throw e;
            }
            noRate = e.getMessage();
        }
        BigDecimal zero = money(null);
        return new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), chargeableWeight, "Rate pending", zero, zero, false, zero, zero,
                null, zero, tatHours, false, null, noRate);
    }

    /** Tells a reverse pickup also by its service type (RVSP). Absent in tests built by hand. */
    private com.courier.modules.charge.application.BookingChargeService bookingCharges;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBookingCharges(com.courier.modules.charge.application.BookingChargeService bookingCharges) {
        this.bookingCharges = bookingCharges;
    }

    private boolean bookingWithoutRateAllowed() {
        return companySettings != null && companySettings.get().isAllowBookingWithoutRate();
    }

    /** The price from the first source that has one; {@link RateNotFoundException} when none does. */
    private FreightCalculationResult price(UUID companyId, BranchLookupPort.BranchRef branch,
                                           PincodeCoverageLookupPort.CoverageRef coverage, BigDecimal chargeableWeight,
                                           UUID businessCustomerId, BigDecimal declaredValue, TariffInput tariff,
                                           boolean pincodeOda, Integer tatHours) {
        // A Business Customer is priced from the sender's pincode first, then the booking branch's (their card may not
        // cover the sender's region, e.g. a PUNE card and a Purandhar sender booked at a Pune branch).
        List<String> customerOrigins = businessCustomerId == null ? List.of() : customerOrigins(tariff, branch, companyId);
        // A reverse pickup is priced the other way: from the delivery pincode to the sender's, whatever the rate comes from.
        PincodeCoverageLookupPort.CoverageRef pickup = businessCustomerId == null ? null : reversePickupPlace(tariff);
        PincodeCoverageLookupPort.CoverageRef rateTo = pickup == null ? coverage : pickup;
        if (businessCustomerId != null && rateStructure != null && tariff != null && tariff.serviceTypeId() != null) {
            // The customer's imported rate structure (V177) for this service, when they have one.
            for (String origin : pickup == null ? customerOrigins : List.of(coverage.pincodeCode())) {
                FreightCalculationResult structured = rateStructure.quote(businessCustomerId, tariff.serviceTypeId(), origin,
                                rateTo.pincodeCode(), chargeableWeight)
                        .map(q -> new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                                coverage.pincodeCode(), coverage.cityName(), q.chargeableWeight(), q.label(), q.ratePerKg(),
                                q.freight(), false, BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP), q.freight(),
                                q.label(), BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP)))
                        .orElse(null);
                if (structured != null) {
                    return structured.withTatHours(tatHours);
                }
            }
        }
        if (businessCustomerId != null) {
            FreightCalculationResult zonePriced = priceFromCustomerZone(businessCustomerId, branch, coverage, rateTo,
                    chargeableWeight, document(tariff) ? null : declaredValue,   // its FOV is a percentage of the value
                    tariff == null ? null : tariff.serviceTypeId(), pincodeOda,
                    tariff == null ? null : tariff.pieces());
            if (zonePriced != null) {
                return zonePriced.withTatHours(tatHours);
            }
        }

        List<String> origins = tariff == null || tariff.serviceTypeId() == null || tariff.packageTypeId() == null ? List.of()
                : businessCustomerId != null ? ownCardFirst(customerOrigins, coverage.pincodeCode(), tariff.bookingDate(), businessCustomerId)
                : branchLookup.findPostalCode(branch.branchId(), companyId).map(List::of).orElse(List.of());
        if (pickup != null && tariff.serviceTypeId() != null && tariff.packageTypeId() != null) {
            ZoneTariffPort.TariffPrice back = zoneTariff.priceReversePickup(pickup.pincodeCode(),
                            reverseCardPlace(pickup.pincodeCode(), coverage.pincodeCode(), branch, companyId, tariff.bookingDate(), businessCustomerId),
                            tariff.serviceTypeId(), tariff.packageTypeId(), chargeableWeight, tariff.pieces(), declaredValue,
                            tariff.bookingDate(), businessCustomerId)
                    .orElse(null);
            if (back != null) {
                return fromTariff(back, branch, coverage, chargeableWeight).withTatHours(tatHours)
                        .withDefaultRate(!back.customerCard());
            }
        }
        // The next origin is tried only when no card applies at this one. A card that applies but has no rate for this
        // lane is the answer (its refusal says why): a credit client is never priced from another city's cash card.
        for (String originPincode : origins) {
            ZoneTariffPort.TariffPrice price = zoneTariff.price(originPincode, coverage.pincodeCode(),
                            tariff.serviceTypeId(), tariff.packageTypeId(), chargeableWeight, tariff.pieces(), declaredValue,
                            tariff.bookingDate(), businessCustomerId)
                    .orElse(null);
            if (price != null) {
                // A Business Customer priced from the company's card had no rate of their own for this service: the
                // default rate. Their own tariff card (V183) is their own rate.
                return fromTariff(price, branch, coverage, chargeableWeight).withTatHours(tatHours)
                        .withDefaultRate(businessCustomerId != null && !price.customerCard());
            }
        }

        DistrictLevelFreight freight = repository
                .findByCompanyIdAndBranchIdAndDistrictId(companyId, branch.branchId(), rateTo.districtId())
                .filter(row -> row.getStatus() == DistrictFreightStatus.ACTIVE)
                .orElseThrow(() -> new RateNotFoundException(
                        "No District Level Freight configuration exists for %s -> %s. "
                                .formatted(branch.branchCode(), rateTo.districtName())
                                + "Set one up under District Level Freight before booking this lane."));

        DistrictLevelFreight.SlabMatch slab = freight.matchWeightSlab(chargeableWeight)
                .orElseThrow(() -> new RateNotFoundException(
                        "Weight %s KG is outside the configured 1-2000 KG range for %s -> %s."
                                .formatted(chargeableWeight.toPlainString(), branch.branchCode(),
                                        coverage.districtName())));

        BigDecimal baseFreight = chargeableWeight.multiply(slab.ratePerKg())
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        boolean odaApplies = freight.isOdaApplicable() && pincodeOda;
        BigDecimal odaCharge = odaApplies
                ? freight.getOdaCharge().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal totalFreight = baseFreight.add(odaCharge);

        return new FreightCalculationResult(freight.getId(), branch.branchId(), branch.branchCode(),
                branch.branchName(), coverage.districtId(), coverage.districtCode(), coverage.districtName(),
                coverage.pincodeId(), coverage.pincodeCode(), coverage.cityName(), chargeableWeight, slab.label(),
                slab.ratePerKg(), baseFreight, odaApplies, odaCharge, totalFreight).withTatHours(tatHours)
                .withDefaultRate(businessCustomerId != null);
    }

    /**
     * Where a Business Customer's shipment is priced from, in order: the consignor (sender) pincode when the booking
     * gives one, so a client's card (e.g. one that prices from PUNE) applies at any branch that books for them; then the
     * booking branch's pincode.
     */
    private List<String> customerOrigins(TariffInput tariff, BranchLookupPort.BranchRef branch, UUID companyId) {
        List<String> out = new java.util.ArrayList<>(2);
        String sender = tariff == null || tariff.originPincode() == null ? null : tariff.originPincode().trim();
        if (sender != null && sender.matches("\\d{6}")) {
            out.add(sender);
        }
        branchLookup.findPostalCode(branch.branchId(), companyId).filter(p -> !out.contains(p)).ifPresent(out::add);
        return out;
    }

    /**
     * The same origins, those the client's own tariff card prices from first. Without it, a company cash card at the
     * sender (Mumbai's, from WEST) would price a client whose own card is from the booking branch (PUNE). A reverse pickup
     * their card prices backwards stays with the sender: the branch's own lane (PUNE to PUNE) is not what it travels.
     */
    private List<String> ownCardFirst(List<String> origins, String destination, java.time.LocalDate bookingDate, UUID customerId) {
        if (origins.size() < 2 || zoneTariff.hasCustomerCard(origins.get(0), bookingDate, customerId)
                || !zoneTariff.hasCustomerCard(origins.get(1), bookingDate, customerId)
                || zoneTariff.hasReverseCard(origins.get(0), destination, bookingDate, customerId)) {
            return origins;
        }
        return List.of(origins.get(1), origins.get(0));
    }

    /** Where a reverse pickup is collected, which is where its rate goes to; null when the booking is not one, or the sender's pincode is not on file. */
    private PincodeCoverageLookupPort.CoverageRef reversePickupPlace(TariffInput tariff) {
        if (tariff == null || tariff.originPincode() == null || !tariff.originPincode().trim().matches("\\d{6}")
                || !(bookingCharges == null ? tariff.reversePickup()
                        : bookingCharges.isReversePickup(tariff.reversePickup(), tariff.serviceTypeId()))) {
            return null;
        }
        return coverageLookup.findByPincode(tariff.originPincode().trim()).orElse(null);
    }

    /**
     * The pincode a reverse pickup's rate starts from: the delivery's, or the booking branch's when only that one is where
     * the customer's card starts (as {@link #ownCardFirst} does for the way out).
     */
    private String reverseCardPlace(String pickup, String delivery, BranchLookupPort.BranchRef branch, UUID companyId,
                                    java.time.LocalDate bookingDate, UUID customerId) {
        if (zoneTariff.hasReverseCard(pickup, delivery, bookingDate, customerId)
                || zoneTariff.hasCustomerCard(delivery, bookingDate, customerId)
                || zoneTariff.hasCustomerCard(pickup, bookingDate, customerId)) {
            return delivery;
        }
        return branchLookup.findPostalCode(branch.branchId(), companyId)
                .filter(p -> zoneTariff.hasReverseCard(pickup, p, bookingDate, customerId)).orElse(delivery);
    }

    /** The customer's zone rate card for this destination, or null when no ACTIVE zone of
     *  theirs covers it (the caller then falls back to District Level Freight). */
    private FreightCalculationResult priceFromCustomerZone(UUID customerId, BranchLookupPort.BranchRef branch,
                                                           PincodeCoverageLookupPort.CoverageRef coverage,
                                                           PincodeCoverageLookupPort.CoverageRef rateTo,
                                                           BigDecimal chargeableWeight, BigDecimal declaredValue,
                                                           UUID serviceTypeId, boolean pincodeOda, Integer pieces) {
        PricingZoneView zone = zoneService.resolve(customerId, rateTo.districtId(), rateTo.cityId())
                .orElse(null);
        if (zone == null) {
            return null;
        }
        ZoneRateService.Quote quote = zoneRateService.calculate(new ZoneRateService.QuoteCommand(
                customerId, rateTo.districtId(), rateTo.cityId(), chargeableWeight, declaredValue,
                pincodeOda, null, serviceTypeId, pieces));
        BigDecimal oda = quote.odaCharge().setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal extras = quote.docketCharge().add(quote.mathadiCharge()).add(quote.packCharge())
                .add(quote.fuelSurcharge()).add(quote.fovCharge()).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        return new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), quote.chargeableWeight(),
                "Zone " + quote.zoneName() + (quote.perPackage() ? " (" + quote.packages() + " pkg x " + quote.ratePerPackage().toPlainString() + ")" : ""),
                quote.ratePerKg(), quote.freight(), pincodeOda
                && oda.signum() > 0, oda, quote.freight().add(oda), quote.zoneName(), extras)
                .withCardCharges(new FreightCalculationResult.CardCharges(money(quote.docketCharge()),
                        money(quote.mathadiCharge()), money(quote.packCharge()), money(quote.fuelSurcharge()),
                        money(quote.fovCharge())))
                .withBillingWeight(quote.billedWeight());
    }

    /**
     * The zone tariff's price in District Level Freight's shape. Its charges ride as {@code customerExtraCharges} (the
     * booking must carry them as Other Charges, like a customer zone's), ODA included, so {@code odaCharge} is zero.
     * {@code ratePerKg} is the freight spread over the weight, which a raised Rate/KG override is compared against.
     */
    private static FreightCalculationResult fromTariff(ZoneTariffPort.TariffPrice p, BranchLookupPort.BranchRef branch,
                                                       PincodeCoverageLookupPort.CoverageRef coverage,
                                                       BigDecimal chargeableWeight) {
        BigDecimal freight = p.freight().setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal ratePerKg = freight.divide(chargeableWeight, MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal zero = BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        return new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), chargeableWeight, p.basis(), ratePerKg, freight,
                false, zero, freight, p.label(), p.extras().setScale(MONEY_SCALE, RoundingMode.HALF_UP))
                .withBillingWeight(p.billedWeight());
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Freight calculation must be performed by "
                        + "a user of that company."));
    }
}
