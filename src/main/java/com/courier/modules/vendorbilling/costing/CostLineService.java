package com.courier.modules.vendorbilling.costing;

import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.vendorbilling.application.LaneDirectory;
import com.courier.modules.vendorbilling.application.LaneDirectory.PlaceRef;
import com.courier.modules.vendorbilling.application.RateCardMapper;
import com.courier.modules.vendorbilling.application.RateCardService;
import com.courier.modules.vendorbilling.application.RateCardService.Loaded;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateFixedCustomer;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.modules.vendorbilling.domain.CostLineBox;
import com.courier.modules.vendorbilling.domain.CostLineBoxRepository;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.CostUnitType;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.rating.RateEngine;
import com.courier.modules.vendorbilling.rating.RateTerms;
import com.courier.modules.vendorbilling.rating.RatingResult;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Writes the cost lines for one handover and keeps them frozen. A line is priced with the partner's approved card for
 * the event date; when it can't be (no partner record, no card, no lane, no weight) it is written UNPRICED with the
 * reason and its boxes are still claimed, so nothing is billed twice while it waits. Pricing unpriced lines again
 * deletes them and writes the work afresh; a priced line is never priced again.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CostLineService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final CostLineRepository lines;
    private final CostLineBoxRepository lineBoxes;
    private final CostSources sources;
    private final BillingPartnerRepository partners;
    private final RateCardService rateCards;
    private final ShipmentBoxService boxService;
    private final LaneDirectory lanes;
    private final ObjectMapper json;
    private final CollectionShareService collections;

    /** Prices a handover; does nothing when it is not partner work or is already written. Returns the lines written now. */
    @Transactional
    public List<CostLine> record(CostSourceType type, UUID sourceId) {
        List<CostLine> written = sources.load(type, sourceId).map(this::write).orElse(List.of());
        written.forEach(collections::recordFor);
        return written;
    }

    /** Prices again every unpriced line (e.g. after adding a partner or approving a card). Returns [priced, still unpriced]. */
    @Transactional
    public int[] priceUnpriced() {
        UUID companyId = CompanyContext.requireCompanyId();
        Map<CostSourceType, Set<UUID>> todo = new HashMap<>();
        for (CostLine l : lines.findUnpriced(companyId)) {
            todo.computeIfAbsent(l.getSourceType(), k -> new java.util.LinkedHashSet<>()).add(l.getSourceId());
            lineBoxes.deleteAll(lineBoxes.findByLine(companyId, l.getId()));
            lines.delete(l);
        }
        lineBoxes.flush();
        lines.flush();
        int priced = 0;
        int unpriced = 0;
        for (Map.Entry<CostSourceType, Set<UUID>> e : todo.entrySet()) {
            for (UUID id : e.getValue()) {
                for (CostLine l : record(e.getKey(), id)) {
                    if (l.getStatus() != CostLineStatus.UNPRICED) priced++; else unpriced++;
                }
            }
        }
        return new int[] {priced, unpriced};
    }

    /**
     * Prices one handover again with today's boxes, weights and the approved card (refresh rates). The handover's
     * {@code live} lines are deleted with their boxes and collection shares and the work is written afresh; reversed
     * lines are left as they are, so a cancelled unit stays cancelled. Returns empty, changing nothing, when the
     * handover is no longer partner work (e.g. its DRS was taken off the co-loader): the old lines are then kept.
     * The caller decides which lines may change (not on a closed statement, no dispute or note).
     */
    @Transactional
    public Optional<List<CostLine>> reprice(CostSourceType type, UUID sourceId, List<CostLine> live) {
        Optional<CostWork> work = sources.load(type, sourceId);
        if (work.isEmpty()) return Optional.empty();
        UUID companyId = CompanyContext.requireCompanyId();
        for (CostLine l : live) {
            lineBoxes.deleteAll(lineBoxes.findByLine(companyId, l.getId()));
            collections.deleteFor(l);
            lines.delete(l);
        }
        lineBoxes.flush();
        lines.flush();
        List<CostLine> written = write(work.get());
        written.forEach(collections::recordFor);
        return Optional.of(written);
    }

    /** What {@link #backfill} did: lines written (priced / unpriced) and handovers looked at. */
    public record Backfill(int priced, int unpriced, int handovers) {
    }

    /**
     * Prices past handovers from {@code from} (India) to now, for a parallel run that starts on a chosen day. Work
     * already written is skipped, so it is safe to run again. At most 62 days back.
     */
    @Transactional
    public Backfill backfill(java.time.LocalDate from) {
        java.time.LocalDate today = java.time.LocalDate.now(CostSources.INDIA);
        if (from == null || from.isAfter(today)) throw new BusinessRuleException("Choose a day up to today.");
        if (from.isBefore(today.minusDays(62))) throw new BusinessRuleException("Price at most 62 days back at a time.");
        UUID companyId = CompanyContext.requireCompanyId();
        Instant since = from.atStartOfDay(CostSources.INDIA).toInstant();
        int[] n = new int[3];
        java.util.function.BiConsumer<CostSourceType, List<UUID>> run = (type, ids) -> {
            for (UUID id : ids) {
                n[2]++;
                for (CostLine l : record(type, id)) n[l.getStatus() == CostLineStatus.PRICED ? 0 : 1]++;
            }
        };
        run.accept(CostSourceType.PICKUP, lines.findPickupsSince(companyId, since));
        run.accept(CostSourceType.MANIFEST_DISPATCH, lines.findManifestsDispatchedSince(companyId, since));
        run.accept(CostSourceType.DELIVERY, lines.findShipmentsDeliveredSince(companyId, since));
        run.accept(CostSourceType.RTO, lines.findRtoStartedSince(companyId, since));
        return new Backfill(n[0], n[1], n[2]);
    }

    /**
     * Writes the lines of one delivery user's deliveries and returns from a day (India) to now: the user was linked to a
     * vendor or co-loader. Work already written is skipped. Returns [priced or provisional, unpriced].
     */
    @Transactional
    public int[] recordForDeliveryUser(UUID userId, java.time.LocalDate from) {
        UUID companyId = CompanyContext.requireCompanyId();
        Instant since = from.atStartOfDay(CostSources.INDIA).toInstant();
        List<CostLine> written = new ArrayList<>();
        lines.findDeliveredByUserSince(companyId, userId, since).forEach(id -> written.addAll(record(CostSourceType.DELIVERY, id)));
        lines.findRtoStartedWithUserSince(companyId, userId, since).forEach(id -> written.addAll(record(CostSourceType.RTO, id)));
        int unpriced = (int) written.stream().filter(l -> l.getStatus() == CostLineStatus.UNPRICED).count();
        return new int[] {written.size() - unpriced, unpriced};
    }

    /** A cancelled shipment: its open pickup and delivery lines are no longer owed. Linehaul stays (it was carried). */
    @Transactional
    public int reverseForShipment(UUID shipmentId, String reason) {
        UUID companyId = CompanyContext.requireCompanyId();
        int n = 0;
        for (CostLine l : lines.findForShipment(companyId, shipmentId)) {
            if (!l.isOpen() || (l.getLeg() != Leg.FIRST_MILE && l.getLeg() != Leg.LAST_MILE)) continue;
            reverse(l, reason);
            n++;
        }
        return n;
    }

    /** A delivery taken back (owner, 2026-12-19): its open delivery lines are no longer owed; a real delivery writes them again. */
    @Transactional
    public int reverseDelivery(UUID shipmentId, String reason) {
        UUID companyId = CompanyContext.requireCompanyId();
        int n = 0;
        for (CostLine l : lines.findForShipment(companyId, shipmentId)) {
            if (!l.isOpen() || l.getSourceType() != CostSourceType.DELIVERY) continue;
            reverse(l, reason);
            n++;
        }
        return n;
    }

    /** Reverses one open line (a cancelled shipment, or a line withdrawn after a dispute); its boxes may be billed again. */
    public void reverse(CostLine l, String reason) {
        l.setStatus(CostLineStatus.REVERSED);
        l.setReason(reason);
        l.setReversedAt(Instant.now());
        l.setReversedBy(SecurityUtils.getCurrentUserId().orElse(null));
        lines.save(l);
        List<CostLineBox> bs = lineBoxes.findByLine(l.getCompanyId(), l.getId());
        bs.forEach(b -> b.setLive(null));
        lineBoxes.saveAll(bs);
        collections.reverseFor(l);
    }

    // ---------------------------------------------------------------- writing

    List<CostLine> write(CostWork w) {
        UUID companyId = CompanyContext.requireCompanyId();
        BillingPartner partner = (w.role() == PartnerRole.VENDOR
                ? partners.findByVendorBranch(companyId, w.vendorBranchId())
                : partners.findByCoLoader(companyId, w.coLoaderId())).orElse(null);
        Optional<Loaded> card = partner == null ? Optional.empty() : rateCards.applicable(partner.getId(), w.role(), w.cardDate());
        boolean asOneLr = w.manifestId() != null && card.map(c -> c.card().getBillingUnit() == BillingUnit.MANIFEST_LR)
                .orElse(w.role() == PartnerRole.CO_LOADER);

        // 1. A monthly fixed line covering the shipment's customer wins: the shipment gets a 0 line so its volume counts,
        //    and is left out of what is priced here (a co-loader manifest LR is priced on the other shipments' weight).
        List<CostLine> out = new ArrayList<>();
        List<Shipment> priced = w.shipments();
        if (card.isPresent() && !card.get().fixedLines(w.leg()).isEmpty()) {
            priced = new ArrayList<>();
            for (Shipment s : w.shipments()) {
                Optional<Map.Entry<RateLine, RateFixedCustomer>> f = card.get().fixedFor(w.leg(), s.getBusinessCustomerId(), w.cardDate());
                if (f.isEmpty()) priced.add(s);
                else writeFixedZero(companyId, w, partner, card.get(), f.get().getKey(), f.get().getValue(), s).ifPresent(out::add);
            }
            if (priced.isEmpty()) return out;
        }
        List<List<Shipment>> units = asOneLr ? List.of(priced) : priced.stream().map(List::of).toList();
        for (List<Shipment> unit : units) {
            CostUnitType unitType = asOneLr ? CostUnitType.MANIFEST : CostUnitType.SHIPMENT;
            UUID unitId = asOneLr ? w.manifestId() : unit.get(0).getId();
            UUID segment = w.manifestId() != null ? w.manifestId() : unit.get(0).getId();
            if (exists(companyId, w.leg(), unitType, unitId, segment)) continue;

            Map<UUID, List<ShipmentBox>> boxes = new java.util.LinkedHashMap<>();
            List<UUID> all = new ArrayList<>();
            for (Shipment s : unit) {
                List<ShipmentBox> active = boxService.ensure(s.getId()).stream().filter(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE).toList();
                boxes.put(s.getId(), active);
                active.forEach(b -> all.add(b.getId()));
            }
            Set<UUID> taken = all.isEmpty() ? Set.of() : lineBoxes.findLive(companyId, w.leg(), segment, 1, all).stream()
                    .map(CostLineBox::getBoxId).collect(Collectors.toSet());
            boxes.replaceAll((sid, list) -> list.stream().filter(b -> !taken.contains(b.getId())).toList());
            List<Shipment> billable = unit.stream().filter(s -> !boxes.get(s.getId()).isEmpty()).toList();
            if (billable.isEmpty()) {
                log.info("Cost line skipped: every box of {} is already billed on {}", unitRef(w, unit), w.leg());
                continue;
            }
            out.add(writeLine(w, partner, card, unitType, unitId, segment, billable, boxes));
        }
        return out;
    }

    /** A covered customer's shipment: a 0 line marked MONTHLY_FIXED, which claims its boxes on the leg and counts its LR. */
    private Optional<CostLine> writeFixedZero(UUID companyId, CostWork w, BillingPartner partner, Loaded card, RateLine line,
                                              RateFixedCustomer f, Shipment s) {
        UUID segment = w.manifestId() != null ? w.manifestId() : s.getId();
        if (exists(companyId, w.leg(), CostUnitType.SHIPMENT, s.getId(), segment)) return Optional.empty();
        List<ShipmentBox> active = boxService.ensure(s.getId()).stream().filter(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE).toList();
        List<UUID> ids = active.stream().map(ShipmentBox::getId).toList();
        Set<UUID> taken = ids.isEmpty() ? Set.of() : lineBoxes.findLive(companyId, w.leg(), segment, 1, ids).stream()
                .map(CostLineBox::getBoxId).collect(Collectors.toSet());
        List<ShipmentBox> free = active.stream().filter(b -> !taken.contains(b.getId())).toList();
        if (free.isEmpty()) return Optional.empty();

        CostLine l = new CostLine();
        l.setPartnerId(partner.getId());
        l.setPartnerRole(w.role());
        l.setVendorBranchId(w.vendorBranchId());
        l.setCoLoaderId(w.coLoaderId());
        l.setLeg(w.leg());
        l.setSourceType(w.source());
        l.setSourceId(w.sourceId());
        l.setUnitType(CostUnitType.SHIPMENT);
        l.setUnitId(s.getId());
        l.setUnitRef(truncate(ref(s), 60));
        l.setSegmentId(segment);
        l.setAttempt(1);
        l.setEventDate(w.eventDate());
        l.setStatus(w.provisional() ? CostLineStatus.PROVISIONAL : CostLineStatus.PRICED);
        l.setCardId(card.card().getId());
        l.setCardVersion(card.card().getCardVersion());
        l.setRateLineId(line.getId());
        l.setLaneLabel("Monthly fixed");
        l.setBasis(RateBasis.MONTHLY_FIXED);
        l.setBoxes(free.size());
        l.setFreight(BigDecimal.ZERO);
        l.setAddonsTotal(BigDecimal.ZERO);
        l.setTaxable(BigDecimal.ZERO);
        GstType gst = card.card().getGstType() == null ? GstType.NONE : card.card().getGstType();
        l.setGstType(gst);
        l.setGstRate(gst == GstType.NONE || card.card().getGstRate() == null ? BigDecimal.ZERO : card.card().getGstRate());
        l.setGstAmount(BigDecimal.ZERO);
        l.setWorking(("The customer is covered by a monthly fixed charge on card v%d from %s: this shipment is counted in the "
                + "month's fixed line, not priced on its own.").formatted(card.card().getCardVersion(), f.getCoveredFrom().format(DAY)));
        l.setPricedAt(Instant.now());
        CostLine saved = lines.save(l);
        for (ShipmentBox b : free) {
            CostLineBox x = new CostLineBox();
            x.setCostLineId(saved.getId());
            x.setBoxId(b.getId());
            x.setShipmentId(s.getId());
            x.setLeg(w.leg());
            x.setSegmentId(segment);
            x.setAttempt(1);
            x.setAmount(BigDecimal.ZERO);
            x.setLive(1);
            lineBoxes.save(x);
        }
        return Optional.of(saved);
    }

    private boolean exists(UUID companyId, Leg leg, CostUnitType type, UUID unitId, UUID segment) {
        return lines.findUnit(companyId, leg, type, unitId, segment, 1).isPresent();
    }

    private CostLine writeLine(CostWork w, BillingPartner partner, Optional<Loaded> card, CostUnitType unitType, UUID unitId,
                               UUID segment, List<Shipment> unit, Map<UUID, List<ShipmentBox>> boxes) {
        CostLine l = new CostLine();
        l.setPartnerId(partner == null ? null : partner.getId());
        l.setPartnerRole(w.role());
        l.setVendorBranchId(w.vendorBranchId());
        l.setCoLoaderId(w.coLoaderId());
        l.setLeg(w.leg());
        l.setSourceType(w.source());
        l.setSourceId(w.sourceId());
        l.setUnitType(unitType);
        l.setUnitId(unitId);
        l.setUnitRef(truncate(unitType == CostUnitType.MANIFEST ? w.manifestRef() : unitRef(w, unit), 60));
        l.setSegmentId(segment);
        l.setAttempt(1);
        l.setEventDate(w.eventDate());

        Rated rated = rate(w, partner, card, unit, boxes);
        List<String> notes = rated.notes();
        RatingResult r = rated.result();
        String why = rated.why();

        List<CostSplit.BoxShare> shares;
        if (r == null) {
            l.setStatus(CostLineStatus.UNPRICED);
            l.setReason(truncate(why, 500));
            shares = boxes.values().stream().flatMap(List::stream).map(b -> new CostSplit.BoxShare(b.getId(), null, null)).toList();
        } else {
            Loaded c = card.get();
            l.setStatus(w.provisional() ? CostLineStatus.PROVISIONAL : CostLineStatus.PRICED);
            l.setCardId(c.card().getId());
            l.setCardVersion(c.card().getCardVersion());
            l.setRateLineId(r.lineId());
            l.setLaneLabel(truncate(r.laneLabel(), 255));
            l.setBasis(r.basis());
            l.setBilledKg(r.billedKg());
            l.setBoxes(r.boxes());
            l.setFreight(r.freight());
            BigDecimal addons = r.addons().stream().map(RatingResult.AddonAmount::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            l.setAddonsTotal(addons);
            l.setTaxable(r.total());
            GstType gst = c.card().getGstType() == null ? GstType.NONE : c.card().getGstType();
            BigDecimal rate = gst == GstType.NONE || c.card().getGstRate() == null ? BigDecimal.ZERO : c.card().getGstRate();
            l.setGstType(gst);
            l.setGstRate(rate);
            l.setGstAmount(r.total().multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
            l.setAddonsJson(toJson(r.addons()));
            List<String> steps = new ArrayList<>(notes);
            steps.addAll(r.steps());
            if (w.leg() == Leg.RTO) {
                steps.add(0, "Return started on %s; priced with the card in force that day.".formatted(w.cardDate().format(DAY)));
                if (w.provisional()) steps.add("Provisional: billed once the booking branch scans the parcel in.");
            }
            l.setWorking(String.join("\n", steps));
            l.setPricedAt(Instant.now());
            List<CostSplit.BoxIn> in = new ArrayList<>();
            for (Shipment s : unit) {
                for (ShipmentBox b : boxes.get(s.getId())) in.add(new CostSplit.BoxIn(b.getId(), ref(s), b.getActualKg()));
            }
            shares = CostSplit.split(r.total(), r.billedKgByParcel(), in);
        }
        CostLine saved = lines.save(l);

        Map<UUID, UUID> shipmentOfBox = new HashMap<>();
        boxes.forEach((sid, list) -> list.forEach(b -> shipmentOfBox.put(b.getId(), sid)));
        for (CostSplit.BoxShare sh : shares) {
            CostLineBox b = new CostLineBox();
            b.setCostLineId(saved.getId());
            b.setBoxId(sh.boxId());
            b.setShipmentId(shipmentOfBox.get(sh.boxId()));
            b.setLeg(w.leg());
            b.setSegmentId(segment);
            b.setAttempt(1);
            b.setBilledKg(sh.billedKg());
            b.setAmount(sh.amount());
            b.setLive(1);
            lineBoxes.save(b);
        }
        if (saved.getStatus() == CostLineStatus.UNPRICED) {
            log.info("Cost line {} {} for {} unpriced: {}", w.leg(), saved.getUnitRef(), w.role(), saved.getReason());
        }
        return saved;
    }

    /** A unit's rating: the result, or why it could not be priced; and the notes made on the way. */
    record Rated(RatingResult result, String why, List<String> notes) {
    }

    private Rated rate(CostWork w, BillingPartner partner, Optional<Loaded> card, List<Shipment> unit,
                       Map<UUID, List<ShipmentBox>> boxes) {
        List<String> notes = new ArrayList<>();
        if (partner == null) {
            return new Rated(null, w.role() == PartnerRole.VENDOR
                    ? "No billing partner is linked to this Pickup-Delivery Partner branch. Add it under Vendor > Partner Master."
                    : "No billing partner is linked to this co-loader. Add it under Vendor > Partner Master.", notes);
        }
        if (card.isEmpty()) {
            return new Rated(null, "%s has no approved %s rate card covering %s.".formatted(partner.getName(),
                    w.role() == PartnerRole.VENDOR ? "vendor" : "co-loader", w.cardDate().format(DAY)), notes);
        }
        try {
            RateTerms.Card terms = RateCardMapper.terms(card.get());
            RateTerms.Unit u = unitOf(w, unit, boxes, notes);
            return new Rated(RateEngine.price(terms, w.leg() == Leg.RTO ? withForwardFreight(terms, u, notes) : u), null, notes);
        } catch (BusinessRuleException e) {
            return new Rated(null, e.getMessage(), notes);
        }
    }

    // ---------------------------------------------------------------- quoting (nothing is written)

    /**
     * What a handover would cost, unit by unit, without writing anything (phase 8: the forwarding manifest's estimate and
     * close check). Same partner, card, fixed-customer and pricing rules as {@link #write}.
     *
     * @param partnerId null when no billing partner is linked (then every quote says so and nothing is payable)
     * @param problem   why it cannot be priced; null when priced
     */
    public record Quote(Leg leg, PartnerRole role, UUID partnerId, String partnerName, String ref, BigDecimal taxable,
                        BigDecimal gst, String problem, boolean fixed) {
    }

    List<Quote> quote(CostWork w) {
        UUID companyId = CompanyContext.requireCompanyId();
        BillingPartner partner = (w.role() == PartnerRole.VENDOR
                ? partners.findByVendorBranch(companyId, w.vendorBranchId())
                : partners.findByCoLoader(companyId, w.coLoaderId())).orElse(null);
        Optional<Loaded> card = partner == null ? Optional.empty() : rateCards.applicable(partner.getId(), w.role(), w.cardDate());
        boolean asOneLr = w.manifestId() != null && card.map(c -> c.card().getBillingUnit() == BillingUnit.MANIFEST_LR)
                .orElse(w.role() == PartnerRole.CO_LOADER);
        UUID pid = partner == null ? null : partner.getId();
        String pname = partner == null ? null : partner.getName();

        List<Quote> out = new ArrayList<>();
        List<Shipment> priced = w.shipments();
        if (card.isPresent() && !card.get().fixedLines(w.leg()).isEmpty()) {
            priced = new ArrayList<>();
            for (Shipment s : w.shipments()) {
                if (card.get().fixedFor(w.leg(), s.getBusinessCustomerId(), w.cardDate()).isEmpty()) priced.add(s);
                else out.add(new Quote(w.leg(), w.role(), pid, pname, ref(s), BigDecimal.ZERO, BigDecimal.ZERO, null, true));
            }
        }
        if (priced.isEmpty()) return out;
        List<List<Shipment>> units = asOneLr ? List.of(priced) : priced.stream().map(List::of).toList();
        for (List<Shipment> unit : units) {
            Map<UUID, List<ShipmentBox>> boxes = new java.util.LinkedHashMap<>();
            for (Shipment s : unit) {
                boxes.put(s.getId(), boxService.ensure(s.getId()).stream().filter(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE).toList());
            }
            Rated r = rate(w, partner, card, unit, boxes);
            String ref = asOneLr ? w.manifestRef() : unitRef(w, unit);
            if (r.result() == null) {
                out.add(new Quote(w.leg(), w.role(), pid, pname, ref, null, null, r.why(), false));
            } else {
                GstType gst = card.get().card().getGstType() == null ? GstType.NONE : card.get().card().getGstType();
                BigDecimal rate = gst == GstType.NONE || card.get().card().getGstRate() == null ? BigDecimal.ZERO : card.get().card().getGstRate();
                BigDecimal total = r.result().total();
                out.add(new Quote(w.leg(), w.role(), pid, pname, ref, total,
                        total.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP), null, false));
            }
        }
        return out;
    }

    /**
     * An RTO unit with each parcel's forward freight: what the same card would pay to deliver it (last mile, freight
     * without add-ons), for a percentage-of-forward RTO rate. Unknown (the card has no last-mile lane for it) leaves the
     * line's fallback rate to apply.
     */
    static RateTerms.Unit withForwardFreight(RateTerms.Card terms, RateTerms.Unit u, List<String> notes) {
        List<RateTerms.Parcel> ps = new ArrayList<>();
        for (RateTerms.Parcel p : u.parcels()) {
            BigDecimal fwd = null;
            try {
                fwd = RateEngine.price(terms, new RateTerms.Unit(Leg.LAST_MILE, u.destination(), List.of(p), 1)).freight();
                notes.add("%s: forward (last mile) freight on this card would be %s.".formatted(p.ref(), fwd.toPlainString()));
            } catch (BusinessRuleException e) {
                notes.add("%s: no forward (last mile) freight on this card: %s".formatted(p.ref(), e.getMessage()));
            }
            ps.add(new RateTerms.Parcel(p.ref(), p.pieces(), p.declaredValue(), p.oda(), p.attempts(), p.demurrageDays(),
                    p.appointment(), p.officePickup(), fwd));
        }
        return new RateTerms.Unit(u.leg(), u.destination(), ps, u.trips());
    }

    /**
     * The returning parcel is back at its booking branch: its provisional RTO line becomes billable in this month (an
     * unpriced one moves to this day too). Writes the line first when there is none yet.
     */
    @Transactional
    public void confirmRto(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<CostLine> existing = lines.findBySource(companyId, CostSourceType.RTO, shipmentId);
        if (existing.isEmpty()) {
            record(CostSourceType.RTO, shipmentId);
            return;
        }
        Optional<CostWork> w = sources.load(CostSourceType.RTO, shipmentId);
        if (w.isEmpty() || w.get().provisional()) return;
        for (CostLine l : existing) {
            if (l.getStatus() != CostLineStatus.PROVISIONAL && l.getStatus() != CostLineStatus.UNPRICED) continue;
            l.setEventDate(w.get().eventDate());
            if (l.getStatus() == CostLineStatus.PROVISIONAL) {
                l.setStatus(CostLineStatus.PRICED);
                String done = "Scanned in at the booking branch on %s: billable.".formatted(w.get().eventDate().format(DAY));
                l.setWorking(l.getWorking() == null ? done
                        : l.getWorking().replace("Provisional: billed once the booking branch scans the parcel in.", done));
            }
            lines.save(l);
        }
    }

    /** The engine's unit: each shipment a parcel, each box a piece (unweighed boxes share the shipment's weight). */
    RateTerms.Unit unitOf(CostWork w, List<Shipment> unit, Map<UUID, List<ShipmentBox>> boxes, List<String> notes) {
        Shipment first = unit.get(0);
        String destPin = w.destPincode() != null ? w.destPincode() : first.getDeliveryPincode();
        PlaceRef dest = destPin == null ? null : lanes.place(destPin).orElse(null);
        PlaceRef origin = w.originPincode() == null ? null : lanes.place(w.originPincode()).orElse(null);
        RateTerms.Destination d = new RateTerms.Destination(destPin == null ? null : destPin.trim(),
                origin == null ? null : origin.cityId(), dest == null ? null : dest.cityId(), dest == null ? null : dest.districtId(),
                dest == null ? null : dest.zone());

        List<RateTerms.Parcel> parcels = new ArrayList<>();
        for (Shipment s : unit) {
            List<ShipmentBox> bs = boxes.get(s.getId());
            BigDecimal shipmentKg = s.getActualWeight() != null && s.getActualWeight().signum() > 0 ? s.getActualWeight()
                    : s.getChargeableWeight() != null && s.getChargeableWeight().signum() > 0 ? s.getChargeableWeight() : null;
            int total = Math.max(1, s.getNumberOfPackages() == null ? bs.size() : s.getNumberOfPackages());
            boolean anyUnweighed = bs.stream().anyMatch(b -> b.getActualKg() == null || b.getActualKg().signum() <= 0);
            if (anyUnweighed && shipmentKg == null) {
                throw new BusinessRuleException("Shipment %s has no weight: weigh its boxes or enter its weight.".formatted(ref(s)));
            }
            if (anyUnweighed) {
                notes.add("%s: box weights not captured, so its %s kg is shared equally by its %d box(es).".formatted(ref(s),
                        shipmentKg.stripTrailingZeros().toPlainString(), total));
            }
            List<RateTerms.Piece> pieces = bs.stream().map(b -> {
                boolean weighed = b.getActualKg() != null && b.getActualKg().signum() > 0;
                BigDecimal kg = weighed ? b.getActualKg() : shipmentKg.divide(BigDecimal.valueOf(total), 3, RoundingMode.HALF_UP);
                return new RateTerms.Piece(kg, b.getLengthCm(), b.getWidthCm(), b.getHeightCm());
            }).toList();
            PlaceRef own = s.getDeliveryPincode() == null ? null : lanes.place(s.getDeliveryPincode()).orElse(null);
            boolean lastMile = w.leg() == Leg.LAST_MILE;
            parcels.add(new RateTerms.Parcel(ref(s), pieces, s.getDeclaredValue(), own != null && own.oda(),
                    lastMile ? Math.max(0, s.getFailedAttempts()) : 0, 0, lastMile && s.isAppointmentDelivery(), false, null));
        }
        return new RateTerms.Unit(w.leg(), d, parcels, 1);
    }

    private static String ref(Shipment s) {
        return s.getShipmentNumber() != null ? s.getShipmentNumber() : s.getId().toString();
    }

    private static String unitRef(CostWork w, List<Shipment> unit) {
        if (w.manifestRef() != null) return ref(unit.get(0)) + " · " + w.manifestRef();
        return ref(unit.get(0));
    }

    private String toJson(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
