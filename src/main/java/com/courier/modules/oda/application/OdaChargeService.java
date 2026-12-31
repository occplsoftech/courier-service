package com.courier.modules.oda.application;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.master.domain.ServiceNetwork;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.oda.domain.OdaRateCard;
import com.courier.modules.oda.domain.OdaRateCardRepository;
import com.courier.modules.oda.domain.OdaRateMode;
import com.courier.modules.oda.domain.OdaRateTable;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The ODA charge of one shipment: the pincode's distance and the chargeable weight looked up in the ODA rates that apply.
 * Every place that prices a shipment asks here (booking, edit, recalculate, the calculators, the portal, the website), so
 * they agree.
 *
 * <p>Which rates: the customer's for the service, else the customer's for all services, else the company's for the service,
 * else the company's for all services. The pincode is the delivery one; on a reverse pickup, the pickup one. Documents and
 * pincodes not marked ODA for the service are never charged. An ODA pincode without a distance is charged nothing and says so.
 */
@Service
@RequiredArgsConstructor
public class OdaChargeService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final OdaRateCardRepository cards;
    private final PincodeRepository pincodes;
    private final ServiceTypeRepository serviceTypes;
    private final PackageTypeRepository packageTypes;
    private final BookingChargeService bookingCharges;
    private final EntityManager entityManager;
    private final ObjectMapper json;

    /** {@code returnPickup}: booked as a Reverse Shipment; the Reverse Pick Up service type counts as one without it. */
    public record Shipment(UUID customerId, UUID serviceTypeId, boolean document, String fromPincode, String toPincode,
                           BigDecimal chargeableKg, boolean returnPickup) {
    }

    /**
     * {@code oda}: the pincode is ODA for this service. {@code note}: how the amount came about, or why it is zero at an ODA
     * pincode; null when the pincode is not ODA. {@code missingDistance}: zero only because the pincode's distance is not filled in.
     */
    public record OdaCharge(boolean oda, String pincode, Integer distanceKm, BigDecimal amount, String note, boolean missingDistance) {

        public OdaCharge(boolean oda, String pincode, Integer distanceKm, BigDecimal amount, String note) {
            this(oda, pincode, distanceKm, amount, note, false);
        }
    }

    /**
     * Empty when no ODA rates are set up for this shipment: the caller then keeps what its own rate card says. Present, also
     * at zero, it is the ODA charge, in place of any on the rate card. A document is always zero: it has no ODA charge.
     */
    @Transactional(readOnly = true)
    public Optional<OdaCharge> charge(Shipment s) {
        BigDecimal none = BigDecimal.ZERO.setScale(2);
        if (s.document()) {
            return Optional.of(new OdaCharge(false, trim(s.toPincode()), null, none, null));
        }
        UUID companyId = CompanyContext.getCompanyId().orElse(null);
        if (companyId == null || s.chargeableKg() == null || s.chargeableKg().signum() <= 0) {
            return Optional.empty();
        }
        Applied applied = resolve(cards.findFor(companyId, s.customerId()), s.customerId(), s.serviceTypeId());
        if (applied == null) {
            return Optional.empty();
        }
        boolean reverse = bookingCharges.isReversePickup(s.returnPickup(), s.serviceTypeId());
        String code = trim(reverse && trim(s.fromPincode()) != null ? s.fromPincode() : s.toPincode());
        if (code == null) {
            return Optional.of(new OdaCharge(false, code, null, none, null));
        }
        ServiceNetwork network = ServiceNetwork.of(false, s.serviceTypeId() == null ? null
                : serviceTypes.findByIdWithinCompany(s.serviceTypeId(), companyId).map(t -> t.getNetwork()).orElse(null));
        Pincode pincode = pincode(code);
        if (pincode == null || !pincode.coverage(network).odaOr(pincode.isOdaApplicable())) {
            return Optional.of(new OdaCharge(false, code, pincode == null ? null : pincode.getDistanceKm(), none, null));
        }
        Integer km = pincode.getDistanceKm();
        if (applied.card() == null) {
            return Optional.of(new OdaCharge(true, code, km, none, "This customer is not charged ODA."));
        }
        if (km == null) {
            return Optional.of(new OdaCharge(true, code, null, none,
                    "Pincode %s is ODA but has no distance, so no ODA charge is added.".formatted(code), true));
        }
        BigDecimal amount = read(applied.card()).charge(km, s.chargeableKg());
        if (applied.percent() != null) {
            amount = amount.multiply(HUNDRED.add(applied.percent())).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        }
        return Optional.of(new OdaCharge(true, code, km, amount, "%d km, %s kg, %s".formatted(km,
                s.chargeableKg().stripTrailingZeros().toPlainString(), applied.source())));
    }

    /** Whether the package type is a document; an unknown or missing one is a parcel. */
    @Transactional(readOnly = true)
    public boolean isDocument(UUID packageTypeId) {
        UUID companyId = CompanyContext.getCompanyId().orElse(null);
        return packageTypeId != null && companyId != null
                && packageTypes.findByIdWithinCompany(packageTypeId, companyId).filter(p -> p.isDocumentType()).isPresent();
    }

    /** {@code card}: the table to read, null for a customer never charged ODA. {@code percent}: on top of it, or null. */
    record Applied(OdaRateCard card, BigDecimal percent, String source) {
    }

    /** The rates that apply; null when nothing is set up. */
    static Applied resolve(List<OdaRateCard> all, UUID customerId, UUID serviceTypeId) {
        OdaRateCard company = pick(all, null, serviceTypeId);
        OdaRateCard own = customerId == null ? null : pick(all, customerId, serviceTypeId);
        if (own == null || own.getMode() == OdaRateMode.COMPANY) {
            return company == null ? null : new Applied(company, null, "company ODA rates");
        }
        return switch (own.getMode()) {
            case NONE -> new Applied(null, null, null);
            case TABLE -> new Applied(own, null, "customer's ODA rates");
            case PERCENT -> company == null ? null : new Applied(company, own.getPercent(),
                    "company ODA rates %s%s%%".formatted(own.getPercent().signum() > 0 ? "+" : "",
                            own.getPercent().stripTrailingZeros().toPlainString()));
            case COMPANY -> throw new IllegalStateException();
        };
    }

    /** The owner's card for the service, else their card for all services. */
    private static OdaRateCard pick(List<OdaRateCard> all, UUID customerId, UUID serviceTypeId) {
        OdaRateCard any = null;
        for (OdaRateCard c : all) {
            if (!Objects.equals(c.getCustomerId(), customerId)) {
                continue;
            }
            if (serviceTypeId != null && serviceTypeId.equals(c.getServiceTypeId())) {
                return c;
            }
            if (c.getServiceTypeId() == null) {
                any = c;
            }
        }
        return any;
    }

    private OdaRateTable read(OdaRateCard card) {
        try {
            return json.readValue(card.getRates(), OdaRateTable.class);
        } catch (JsonProcessingException e) {
            throw new BusinessRuleException("The saved ODA rates cannot be read. Save them again on ODA Charges.");
        }
    }

    private Pincode pincode(String code) {
        // As MasterNetworkCoverageDirectory: the caller's pending changes are written while still under their company, or a
        // query under the platform company would flush them and be refused.
        if (entityManager.isJoinedToTransaction()) {
            entityManager.flush();
        }
        return CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID,
                () -> pincodes.findByCodeWithinCompany(code, GlobalMasters.PLATFORM_COMPANY_ID).orElse(null));
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
