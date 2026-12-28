package com.courier.modules.forwarding.carrierquote.application;

import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.customerportal.rates.application.MarkupCalculator;
import com.courier.modules.customerportal.rates.application.MarkupRuleService;
import com.courier.modules.customerportal.rates.application.RateComparisonService;
import com.courier.modules.customerportal.rates.domain.ProviderRate;
import com.courier.modules.customerportal.rates.domain.ProviderResult;
import com.courier.modules.customerportal.rates.domain.RateRequest;
import com.courier.modules.districtfreight.domain.NetworkCoveragePort;
import com.courier.modules.forwarding.application.ForwardingService;
import com.courier.modules.forwarding.carrierquote.domain.CarrierQuote;
import com.courier.modules.forwarding.carrierquote.domain.CarrierQuoteRepository;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.application.ServiceabilityService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.master.domain.UnserviceableRequest;
import com.courier.modules.shipment.application.OpsMenuAccess;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Partner carriers for a delivery PIN code our own network does not serve: each connected courier's service with what the
 * customer pays and how long it takes. Own network first, so a PIN code any of our services delivers to gets no carriers.
 *
 * <p>The customer's price is the courier's price before tax plus the company's markup (Pricing Markup Rules, as in the customer
 * portal), and never so low that less than the profit in Settings is left. What the courier charges us is never returned.
 *
 * <p>Not a transaction: the couriers are called outside of any.
 */
@Service
@RequiredArgsConstructor
public class CarrierQuoteService {

    static final Duration VALID_FOR = Duration.ofMinutes(30);
    private static final Duration KEEP_UNBOOKED = Duration.ofDays(2);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final CarrierQuoteRepository quotes;
    private final ServiceabilityService serviceability;
    private final NetworkCoveragePort coverage;
    private final ServiceTypeRepository serviceTypes;
    private final PaymentModeRepository paymentModes;
    private final BranchRepository branches;
    private final PincodeService pincodes;
    private final RateComparisonService comparison;
    private final MarkupRuleService markups;
    private final CompanySettingsService companySettings;

    /** Parcels of one size: {@code weightKg} is of all of them together, the size is of one. */
    public record Parcel(BigDecimal weightKg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm, Integer pieces) {
    }

    /** {@code paymentModeId} null while the clerk has not chosen one: priced as prepaid. */
    public record Query(UUID bookingBranchId, String deliveryPincode, UUID destinationAreaId, UUID packageTypeId, UUID paymentModeId,
                        BigDecimal codAmount, UUID businessCustomerId, BigDecimal declaredValue, Integer numberOfPackages,
                        List<Parcel> parcels) {
    }

    /** {@code freight} is before GST. {@code note}: what the hub needs before it can hand a parcel to this carrier. */
    public record Option(UUID quoteId, String providerCode, String providerName, String serviceName, String transportMode,
                         Integer etaMinDays, Integer etaMaxDays, BigDecimal chargeableWeightKg, BigDecimal freight, String note) {
    }

    public record Unavailable(String providerName, String reason) {
    }

    /** {@code blocker}: why no carrier is offered (our own network delivers there, To Pay...); then there are no options. */
    public record Options(String blocker, Instant expiresAt, List<Option> options, List<Unavailable> unavailable) {
        static Options blocked(String why) {
            return new Options(why, null, List.of(), List.of());
        }
    }

    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')" + OpsMenuAccess.BOOK)
    public Options options(Query q) {
        UUID companyId = CompanyContext.requireCompanyId();
        if (q.bookingBranchId() == null) {
            throw new BusinessRuleException("Choose the booking branch.");
        }
        BigDecimal weight = sum(q.parcels(), Parcel::weightKg);
        if (weight.signum() <= 0) {
            throw new BusinessRuleException("Enter the weight of the parcels.");
        }
        String pincode = q.deliveryPincode() == null ? "" : q.deliveryPincode().trim();
        String blocker = ownNetwork(companyId, pincode, q.destinationAreaId(), q.packageTypeId());
        if (blocker != null) {
            return Options.blocked(blocker);
        }
        PaymentMode mode = q.paymentModeId() == null ? null
                : paymentModes.findByIdWithinCompany(q.paymentModeId(), companyId).orElse(null);
        if (mode != null && mode.isCollectAtDelivery() && !mode.isCashOnDelivery()) {
            return Options.blocked("To Pay is not possible with a partner carrier: it cannot collect our freight from the receiver.");
        }
        boolean collects = mode != null && (mode.isCashOnDelivery() || mode.isRequiresCreditAccount() && q.businessCustomerId() != null);
        BigDecimal cod = collects && q.codAmount() != null && q.codAmount().signum() > 0 ? q.codAmount() : null;
        if (mode != null && mode.isCashOnDelivery() && cod == null) {
            return Options.blocked("Enter the COD amount to see the partner carriers.");
        }
        Branch branch = branches.findByIdWithinCompany(q.bookingBranchId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", q.bookingBranchId()));
        String origin = branch.getPostalCode() == null ? "" : branch.getPostalCode().trim();
        if (!origin.matches("[1-9][0-9]{5}")) {
            return Options.blocked("Set the PIN code of " + branch.getBranchName() + " first: the carrier collects from the branch.");
        }
        Optional<PincodeGeography> place = pincodes.geography(pincode, q.destinationAreaId());

        int pieces = q.numberOfPackages() == null ? 1 : Math.max(1, q.numberOfPackages());
        Parcel size = largest(q.parcels());
        BigDecimal declared = q.declaredValue() == null || q.declaredValue().signum() <= 0 ? BigDecimal.ONE : q.declaredValue();
        RateRequest request = new RateRequest(companyId, q.businessCustomerId(), origin, pincode, weight, size.lengthCm(), size.widthCm(),
                size.heightCm(), pieces, declared, cod == null ? RateRequest.PaymentMode.PREPAID : RateRequest.PaymentMode.COD, cod);

        Instant now = Instant.now();
        CompanySettings settings = companySettings.get();
        List<CarrierQuote> found = new ArrayList<>();
        List<Option> options = new ArrayList<>();
        List<Unavailable> unavailable = new ArrayList<>();
        for (ProviderResult r : comparison.askExternalForForwarding(request)) {
            if (!r.available()) {
                unavailable.add(new Unavailable(r.providerName(), r.reason()));
                continue;
            }
            MarkupCalculator.Markup markup = markups.resolve(companyId, r.providerCode(), q.businessCustomerId(), now);
            for (ProviderRate rate : r.rates()) {
                if (rate.serviceCode() == null || rate.providerTotal().signum() <= 0) {
                    continue;
                }
                CarrierQuote quote = new CarrierQuote();
                quote.setBranchId(q.bookingBranchId());
                quote.setDeliveryPincode(pincode);
                quote.setAreaId(q.destinationAreaId());
                quote.setCity(place.map(PincodeGeography::cityName).orElse(null));
                quote.setCustomerId(q.businessCustomerId());
                quote.setWeightKg(weight);
                quote.setVolumeCm3(volume(q.parcels()));
                quote.setPieces(pieces);
                quote.setCodAmount(cod);
                quote.setProviderCode(r.providerCode());
                quote.setProviderName(r.providerName());
                quote.setServiceCode(rate.serviceCode());
                quote.setServiceName(rate.serviceName() == null ? r.providerName() : rate.serviceName());
                quote.setTransportMode(rate.transportMode());
                quote.setEtaMaxDays(rate.etaMaxDays() == null ? rate.etaMinDays() : rate.etaMaxDays());
                quote.setCourierCost(rate.providerTotal());
                quote.setFreight(freight(rate, markup, settings));
                quote.setExpiresAt(now.plus(VALID_FOR));
                CarrierQuote saved = quotes.save(quote);
                found.add(saved);
                options.add(new Option(saved.getId(), saved.getProviderCode(), saved.getProviderName(), saved.getServiceName(),
                        saved.getTransportMode(), rate.etaMinDays(), rate.etaMaxDays(), rate.chargeableWeightKg(), saved.getFreight(),
                        ForwardingService.pickupLocationMissing(branch, saved.getProviderCode())
                                ? branch.getBranchName() + " has no pickup location for " + saved.getProviderName()
                                        + ": set it on the branch, or hand the parcel over from a hub that has one." : null));
            }
        }
        if (!found.isEmpty()) {
            quotes.deleteUnbooked(companyId, now.minus(KEEP_UNBOOKED));
        }
        options.sort(Comparator.comparing(Option::freight));
        return new Options(null, now.plus(VALID_FOR), options, unavailable);
    }

    /** Why our own network comes first here, or null when it does not deliver there. */
    private String ownNetwork(UUID companyId, String pincode, UUID areaId, UUID packageTypeId) {
        ServiceabilityService.Check check = serviceability.evaluate(pincode, areaId);
        if (check.reason() == UnserviceableRequest.Reason.NOT_ON_FILE) {
            return check.message() + " Add it under Masters → Pincode first.";
        }
        if (!check.serviceable()) {
            return null;
        }
        List<Boolean> served = serviceTypes.findAll().stream()
                .filter(t -> companyId.equals(t.getCompanyId()) && t.isActive())
                .map(t -> coverage.coverage(pincode, t.getId(), packageTypeId).map(NetworkCoveragePort.NetworkCoverageRef::serviceable)
                        .orElse(true))
                .toList();
        return !served.isEmpty() && served.stream().noneMatch(s -> s) ? null
                : "Our own network delivers to " + pincode + ". Book it on one of our services.";
    }

    /** Before GST: the courier's price without its tax, plus the markup; at least what leaves the profit set in Settings. */
    static BigDecimal freight(ProviderRate rate, MarkupCalculator.Markup markup, CompanySettings settings) {
        MarkupCalculator.Priced p = MarkupCalculator.price(rate.charges(), markup, null);
        BigDecimal marked = p.baseFreight().add(p.otherCharges()).add(p.markupAmount());
        BigDecimal gst = settings.getGstPercentage() == null ? BigDecimal.ZERO : settings.getGstPercentage();
        BigDecimal profit = settings.getForwardMinProfitPercent() == null ? BigDecimal.ZERO : settings.getForwardMinProfitPercent();
        BigDecimal keep = HUNDRED.subtract(profit).max(BigDecimal.ONE);
        BigDecimal least = rate.providerTotal().multiply(HUNDRED).multiply(HUNDRED)
                .divide(keep.multiply(HUNDRED.add(gst)), 2, RoundingMode.CEILING);
        return marked.max(least).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal volume(List<Parcel> parcels) {
        BigDecimal total = BigDecimal.ZERO;
        for (Parcel p : parcels) {
            total = total.add(unitVolume(p).multiply(BigDecimal.valueOf(p.pieces() == null ? 1 : Math.max(1, p.pieces()))));
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    /** Couriers take one size for the whole shipment: the largest. 10 cm a side when none was measured, as when forwarding. */
    private static Parcel largest(List<Parcel> parcels) {
        return parcels.stream().filter(p -> unitVolume(p).signum() > 0).max(Comparator.comparing(CarrierQuoteService::unitVolume))
                .orElse(new Parcel(null, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, 1));
    }

    private static BigDecimal unitVolume(Parcel p) {
        return p.lengthCm() == null || p.widthCm() == null || p.heightCm() == null ? BigDecimal.ZERO
                : p.lengthCm().multiply(p.widthCm()).multiply(p.heightCm());
    }

    private static BigDecimal sum(List<Parcel> parcels, java.util.function.Function<Parcel, BigDecimal> of) {
        return parcels == null ? BigDecimal.ZERO : parcels.stream().map(of).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
    }
}
