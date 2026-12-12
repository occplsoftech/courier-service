package com.courier.modules.vendorbilling.application;

import com.courier.modules.pdp.domain.PdpRateCard;
import com.courier.modules.pdp.domain.PdpRateCardRepository;
import com.courier.modules.pdp.domain.PdpRateSlab;
import com.courier.modules.pdp.domain.PdpRateSlabRepository;
import com.courier.modules.pdp.domain.PdpRateType;
import com.courier.modules.vendorbilling.application.RateCardCommand.AddonCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.SlabCmd;
import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateCardRepository;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Copies each vendor's current Pickup-Delivery Partner rates into a draft rate card, to check and send for approval.
 * The PDP rates stay in use for PDP billing until phase 3 moves earnings over; a partner that already has a vendor card
 * is skipped, so running it again adds nothing twice.
 *
 * <p>Mapping: a delivery card becomes a last-mile SLAB_KG line (its minimum chargeable weight as the line's minimum kg)
 * and, with a return fee, an RTO line at that amount per LR; a pickup card becomes a first-mile line. A card for a
 * district becomes a district lane, the partner's default card the default lane. Mathadi becomes a per-LR handling
 * add-on, ODA a per-LR ODA add-on and the failed-attempt fee a per-attempt reattempt add-on, from the default card (else
 * the first). Actual weight, no rounding (as PDP billing).
 */
@Service
@RequiredArgsConstructor
public class PdpRateCopyService {

    private final BillingPartnerRepository partners;
    private final RateCardRepository cards;
    private final PdpRateCardRepository pdpCards;
    private final PdpRateSlabRepository pdpSlabs;
    private final RateCardService rateCards;
    private final AuditService audit;

    public record PdpCard(PdpRateCard card, List<PdpRateSlab> slabs) {
    }

    public record CopyLine(String partner, String result, UUID cardId, int lines, List<String> notes) {
    }

    public record CopyReport(int created, int skipped, List<CopyLine> partners) {
    }

    @Transactional
    @PreAuthorize(RateCardService.ADMIN)
    public CopyReport copyAll() {
        UUID companyId = CompanyContext.requireCompanyId();
        LocalDate today = LocalDate.now();
        List<CopyLine> out = new ArrayList<>();
        int created = 0;
        for (BillingPartner p : partners.findAllInCompany(companyId)) {
            if (p.getVendorBranchId() == null) continue;
            if (!cards.findVersions(companyId, p.getId(), PartnerRole.VENDOR).isEmpty()) {
                out.add(new CopyLine(p.getName(), "SKIPPED", null, 0, List.of("Already has a vendor rate card.")));
                continue;
            }
            List<PdpCard> delivery = current(companyId, p.getVendorBranchId(), PdpRateType.DELIVERY, today);
            List<PdpCard> pickup = current(companyId, p.getVendorBranchId(), PdpRateType.PICKUP, today);
            if (delivery.isEmpty() && pickup.isEmpty()) {
                out.add(new CopyLine(p.getName(), "SKIPPED", null, 0, List.of("No current PDP rates.")));
                continue;
            }
            List<String> notes = new ArrayList<>();
            RateCardCommand cmd = fromPdp(p.getId(), delivery, pickup, today, notes);
            RateCard c = rateCards.create(cmd);
            c.setSource("PDP_COPY");
            cards.save(c);
            created++;
            out.add(new CopyLine(p.getName(), "CREATED", c.getId(), cmd.lines().size(), List.copyOf(notes)));
        }
        audit.record(AuditAction.RATE_CARD_COPIED_FROM_PDP, "RateCard", null, Map.of("created", created));
        return new CopyReport(created, out.size() - created, out);
    }

    private List<PdpCard> current(UUID companyId, UUID branchId, PdpRateType type, LocalDate today) {
        // the latest active card per district that hasn't ended
        Map<UUID, PdpRateCard> byDistrict = new LinkedHashMap<>();
        UUID none = new UUID(0, 0);
        pdpCards.findByBranchAndType(companyId, branchId, type).stream()
                .filter(PdpRateCard::isActive)
                .filter(r -> r.getEffectiveTo() == null || !r.getEffectiveTo().isBefore(today))
                .sorted(Comparator.comparing((PdpRateCard r) -> Objects.requireNonNullElse(r.getEffectiveFrom(), LocalDate.MIN)))
                .forEach(r -> byDistrict.put(Objects.requireNonNullElse(r.getDistrictId(), none), r));
        return byDistrict.values().stream().map(r -> new PdpCard(r, pdpSlabs.findByRate(companyId, r.getId()))).toList();
    }

    /** The draft card for one vendor from its PDP cards; {@code notes} collects what the admin should check. */
    static RateCardCommand fromPdp(UUID partnerId, List<PdpCard> delivery, List<PdpCard> pickup, LocalDate today,
                                   List<String> notes) {
        List<LineCmd> lines = new ArrayList<>();
        for (PdpCard d : sortedDefaultFirst(delivery)) {
            lines.add(slabLine(Leg.LAST_MILE, d));
            BigDecimal ret = d.card().getReturnFee();
            if (ret != null && ret.signum() > 0) {
                lines.add(new LineCmd(Leg.RTO, null, null, null, d.card().getDistrictId(), null, RateBasis.PER_LR, ret, null,
                        null, null, null, null, null, null, null, null, null, List.of()));
            }
        }
        for (PdpCard pk : sortedDefaultFirst(pickup)) lines.add(slabLine(Leg.FIRST_MILE, pk));

        List<AddonCmd> addons = new ArrayList<>();
        if (!delivery.isEmpty()) {
            PdpRateCard base = sortedDefaultFirst(delivery).get(0).card();
            add(addons, Leg.LAST_MILE, AddonCode.HANDLING, AddonCalc.PER_LR, base.getMathadiCharge());
            add(addons, Leg.LAST_MILE, AddonCode.ODA, AddonCalc.PER_LR, base.getOdaCharge());
            add(addons, Leg.LAST_MILE, AddonCode.REATTEMPT, AddonCalc.PER_ATTEMPT, base.getFailedAttemptFee());
            boolean differs = delivery.stream().map(PdpCard::card).anyMatch(r -> !same(r.getMathadiCharge(), base.getMathadiCharge())
                    || !same(r.getOdaCharge(), base.getOdaCharge()) || !same(r.getFailedAttemptFee(), base.getFailedAttemptFee()));
            if (differs) notes.add("District cards had different mathadi / ODA / failed-attempt amounts; the default card's were used.");
        }
        if (!pickup.isEmpty()) {
            add(addons, Leg.FIRST_MILE, AddonCode.REATTEMPT, AddonCalc.PER_ATTEMPT, sortedDefaultFirst(pickup).get(0).card().getFailedAttemptFee());
        }
        RateCardCommand cmd = new RateCardCommand(partnerId, PartnerRole.VENDOR, today, null, BillingUnit.SHIPMENT_LR, WeightType.ACTUAL, null,
                null, CompareLevel.PIECE, new BigDecimal("0.001"), null, null, "Copied from the PDP rate cards on " + today,
                lines, addons, List.of());
        // what the PDP rates don't satisfy (e.g. slabs not starting at 0 kg): fix in the draft before sending it
        RateCardRules.problems(cmd).forEach(p -> notes.add("To fix before sending: " + p));
        return cmd;
    }

    private static List<PdpCard> sortedDefaultFirst(List<PdpCard> cards) {
        return cards.stream().sorted(Comparator.comparing((PdpCard c) -> c.card().getDistrictId() != null)).toList();
    }

    private static LineCmd slabLine(Leg leg, PdpCard c) {
        List<SlabCmd> slabs = c.slabs().stream().sorted(Comparator.comparing(PdpRateSlab::getMinWeight))
                .map(s -> new SlabCmd(s.getMinWeight(), s.getMaxWeight(), s.getRatePerKg())).toList();
        BigDecimal minKg = c.card().getMinChargeableWeight();
        return new LineCmd(leg, null, null, null, c.card().getDistrictId(), null, RateBasis.SLAB_KG, null, null,
                minKg != null && minKg.signum() > 0 ? minKg : null, null, null, null, null, null, null, null, null, slabs);
    }

    private static void add(List<AddonCmd> out, Leg leg, AddonCode code, AddonCalc calc, BigDecimal v) {
        if (v != null && v.signum() > 0) out.add(new AddonCmd(leg, code, calc, v, null));
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return (a == null ? BigDecimal.ZERO : a).compareTo(b == null ? BigDecimal.ZERO : b) == 0;
    }
}
