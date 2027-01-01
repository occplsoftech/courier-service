package com.courier.modules.tariff.application;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customerpricing.application.CustomerRateSourceService;
import com.courier.modules.customerpricing.application.ZonedRateCopyService;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.domain.TariffZoneRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Copies one business customer's rates to another, so the same booking costs both the same: their rate cards in use (or
 * starting later) with lanes and charges, their older pricing zones and rate structure, and, when asked, their Charges
 * Master values (fuel, FOV, COD, CFT, handling…). It is a copy: later changes to one customer do not touch the other.
 *
 * <p>Rates the other customer already has are replaced only when the caller says so. Their cards are kept: one that started
 * earlier ends the day before the copied rates start, one that starts later is switched off.
 */
@Service
@RequiredArgsConstructor
public class CustomerRateCopyService {

    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final TariffRateCardRepository cards;
    private final TariffRateSlabRepository slabs;
    private final TariffChargeRuleRepository charges;
    private final TariffZoneRepository zones;
    private final CustomerPortalLookup customers;
    private final CustomerRateSourceService rateSource;
    private final ZonedRateCopyService zonedRates;
    private final BookingChargeService bookingCharges;
    private final AuditService audit;

    /** {@code startDate} null: today. {@code includeCharges} null: yes. {@code replace}: the customer's own rates may go. */
    public record CopyCommand(UUID fromCustomerId, LocalDate startDate, Boolean includeCharges, boolean replace) {
        boolean withCharges() {
            return includeCharges == null || includeCharges;
        }
    }

    public record CardView(String code, String fromZoneCode, int lanes) {
    }

    /** What one customer has. {@code extraCharges}: their own values in the Charges Master. */
    public record RatesView(UUID customerId, String customerName, List<CardView> cards, int pricingZones, int structureRates,
                            int extraCharges) {
        public boolean hasRates() {
            return !cards.isEmpty() || pricingZones > 0 || structureRates > 0;
        }
    }

    /** {@code problem}: why nothing can be copied, else null. */
    public record Preview(RatesView from, RatesView to, String problem) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public Preview preview(UUID toCustomerId, UUID fromCustomerId) {
        UUID companyId = requireCompany();
        Customer from = customer(companyId, fromCustomerId);
        RatesView source = view(companyId, from);
        return new Preview(source, view(companyId, customer(companyId, toCustomerId)), problem(from, toCustomerId, source));
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public RatesView copy(UUID toCustomerId, CopyCommand c) {
        UUID companyId = requireCompany();
        if (c == null || c.fromCustomerId() == null) throw new BusinessRuleException("Choose the customer to copy rates from.");
        LocalDate today = LocalDate.now(INDIA);
        LocalDate start = c.startDate() == null ? today : c.startDate();
        if (start.isAfter(today)) throw new BusinessRuleException("Choose a start date up to today.");
        Customer from = customer(companyId, c.fromCustomerId());
        Customer to = customer(companyId, toCustomerId);
        RatesView source = view(companyId, from);
        String problem = problem(from, toCustomerId, source);
        if (problem != null) throw new BusinessRuleException(problem);
        RatesView had = view(companyId, to);
        if (!c.replace() && (had.hasRates() || c.withCharges() && had.extraCharges() > 0)) {
            throw new BusinessRuleException("%s already has rates of their own. Confirm to replace them.".formatted(to.displayName()));
        }

        List<TariffRateCard> old = cards.findByCustomer(companyId, toCustomerId, null, TariffStatus.ACTIVE);
        for (TariffRateCard card : old) {
            if (!card.getEffectiveFrom().isBefore(start)) {
                card.deactivate();
            } else if (card.getEffectiveTo() == null || !card.getEffectiveTo().isBefore(start)) {
                card.setEffectiveTo(start.minusDays(1));
            }
        }
        cards.saveAllAndFlush(old);
        for (TariffRateCard card : live(companyId, from.getId())) {
            copyCard(companyId, card, to, start, today);
        }
        cards.flush();
        zonedRates.replace(companyId, from.getId(), toCustomerId);
        if (c.withCharges()) bookingCharges.copyCustomerCharges(from.getId(), toCustomerId);
        rateSource.set(toCustomerId, true);
        audit.record(AuditAction.CUSTOMER_RATES_COPIED, "Customer", toCustomerId, Map.of("fromCustomerId", from.getId().toString(),
                "from", from.displayName(), "startDate", start.toString(), "charges", String.valueOf(c.withCharges()),
                "cards", String.valueOf(source.cards().size())));
        return view(companyId, to);
    }

    /** A card in use starts on {@code start}; one that starts later keeps its own date. */
    private void copyCard(UUID companyId, TariffRateCard card, Customer to, LocalDate start, LocalDate today) {
        TariffZone zone = zones.findByIdWithinCompany(card.getFromZoneId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("TariffZone", card.getFromZoneId()));
        TariffRateCard copy = TariffRateCard.builder().customerId(to.getId())
                .code(CustomerTariffImportService.newCode(cards, companyId, to, zone, java.util.Set.of()))
                .name(CustomerTariffImportService.truncate(to.displayName() + " rates", 100))
                .fromZoneId(card.getFromZoneId())
                .effectiveFrom(card.getEffectiveFrom().isAfter(today) ? card.getEffectiveFrom() : start)
                .effectiveTo(card.getEffectiveTo()).gstPercent(card.getGstPercent())
                .volumetricDivisor(card.getVolumetricDivisor()).totalRounding(card.getTotalRounding())
                .reversePickup(card.isReversePickup())
                .description("Copied from " + card.getCode()).status(TariffStatus.ACTIVE).build();
        copy.applyInvariants();
        UUID id = cards.saveAndFlush(copy).getId();
        slabs.saveAll(slabs.findByCard(companyId, card.getId()).stream().map(s -> TariffRateSlab.builder().rateCardId(id)
                .toZoneId(s.getToZoneId()).toStateId(s.getToStateId()).toDistrictId(s.getToDistrictId()).toCityId(s.getToCityId()).serviceTypeId(s.getServiceTypeId()).packageTypeId(s.getPackageTypeId())
                .weightFromKg(s.getWeightFromKg()).weightToKg(s.getWeightToKg()).rateType(s.getRateType()).rate(s.getRate())
                .stepKg(s.getStepKg()).build()).toList());
        charges.saveAll(charges.findByCard(companyId, card.getId()).stream().map(r -> TariffChargeRule.builder().rateCardId(id)
                .chargeCode(r.getChargeCode()).chargeName(r.getChargeName()).toZoneId(r.getToZoneId())
                .serviceTypeId(r.getServiceTypeId()).packageTypeId(r.getPackageTypeId()).appliesWhen(r.getAppliesWhen())
                .calcMethod(r.getCalcMethod()).chargeValue(r.getChargeValue()).minAmount(r.getMinAmount())
                .maxAmount(r.getMaxAmount()).taxable(r.isTaxable()).displayOrder(r.getDisplayOrder()).status(r.getStatus())
                .build()).toList());
    }

    /** Active cards that have not ended. */
    private List<TariffRateCard> live(UUID companyId, UUID customerId) {
        LocalDate today = LocalDate.now(INDIA);
        return cards.findByCustomer(companyId, customerId, null, TariffStatus.ACTIVE).stream()
                .filter(c -> c.getEffectiveTo() == null || !c.getEffectiveTo().isBefore(today)).toList();
    }

    private RatesView view(UUID companyId, Customer c) {
        List<CardView> found = live(companyId, c.getId()).stream().map(x -> new CardView(x.getCode(),
                zones.findByIdWithinCompany(x.getFromZoneId(), companyId).map(TariffZone::getCode).orElse(null),
                (int) slabs.findByCard(companyId, x.getId()).stream().map(TariffRateCardServiceImpl::laneKey).distinct().count())).toList();
        ZonedRateCopyService.Counts old = zonedRates.count(companyId, c.getId());
        return new RatesView(c.getId(), c.displayName(), found, old.zones(), old.structureRates(),
                bookingCharges.customerChargeCount(c.getId()));
    }

    private static String problem(Customer from, UUID toCustomerId, RatesView source) {
        if (from.getId().equals(toCustomerId)) return "Choose two different customers.";
        if (!source.hasRates()) return "%s has no rates of their own to copy.".formatted(from.displayName());
        if (!from.isUseBusinessRates()) {
            return "%s is set to use the company's rates, so their own rates are not in use. Switch them to business rates first."
                    .formatted(from.displayName());
        }
        return null;
    }

    private Customer customer(UUID companyId, UUID id) {
        return customers.findActiveBusinessCustomer(companyId, id)
                .orElseThrow(() -> new BusinessRuleException("Rates can be copied only between active business customers."));
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Rate cards belong to a company."));
    }
}
