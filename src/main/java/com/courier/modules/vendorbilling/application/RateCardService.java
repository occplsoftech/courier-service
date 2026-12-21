package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.application.LaneDirectory.PlaceRef;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.vendorbilling.application.RateCardCommand.AddonCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.FixedCustomerCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.ShareCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.SlabCmd;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateAddon;
import com.courier.modules.vendorbilling.domain.RateAddonRepository;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateCardRepository;
import com.courier.modules.vendorbilling.domain.RateCardStatus;
import com.courier.modules.vendorbilling.domain.RateCollectionShare;
import com.courier.modules.vendorbilling.domain.RateCollectionShareRepository;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateFixedCustomer;
import com.courier.modules.vendorbilling.domain.RateFixedCustomerRepository;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.modules.vendorbilling.domain.RateLineRepository;
import com.courier.modules.vendorbilling.domain.RateSlab;
import com.courier.modules.vendorbilling.domain.RateSlabRepository;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.modules.vendorbilling.rating.RateEngine;
import com.courier.modules.vendorbilling.rating.RateTerms;
import com.courier.modules.vendorbilling.rating.RatingResult;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Partner rate cards: drafts are edited freely; sending one for approval checks it; on approval it prices parcels and
 * the previous version of that partner's role ends the day before it starts. An approved card is never edited: a change
 * starts a new version.
 */
@Service
@RequiredArgsConstructor
public class RateCardService {

    static final String ADMIN = BillingPartnerService.ADMIN;
    static final int MAX_FIXED_CUSTOMERS = 200;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final RateCardRepository cards;
    private final RateLineRepository lines;
    private final RateSlabRepository slabs;
    private final RateAddonRepository addons;
    private final RateCollectionShareRepository shares;
    private final RateFixedCustomerRepository fixedCustomers;
    private final CustomerRepository customers;
    private final BillingPartnerRepository partners;
    private final ApprovalService approvals;
    private final LaneDirectory lanes;
    private final AuditService audit;

    /** A card with everything it holds. */
    public record Loaded(RateCard card, List<RateLine> lines, Map<UUID, List<RateSlab>> slabsByLine, List<RateAddon> addons,
                         List<RateCollectionShare> shares, Map<UUID, List<RateFixedCustomer>> fixedByLine) {

        public Loaded {
            fixedByLine = fixedByLine == null ? Map.of() : fixedByLine;
        }

        /** A card without monthly fixed customers. */
        public Loaded(RateCard card, List<RateLine> lines, Map<UUID, List<RateSlab>> slabsByLine, List<RateAddon> addons,
                      List<RateCollectionShare> shares) {
            this(card, lines, slabsByLine, addons, shares, Map.of());
        }

        /** The monthly fixed lines for {@code leg}. */
        public List<RateLine> fixedLines(Leg leg) {
            return lines.stream().filter(l -> l.getBasis() == RateBasis.MONTHLY_FIXED && l.getLeg() == leg).toList();
        }

        /** The monthly fixed line of {@code leg} covering {@code customerId} on {@code date}, with that customer's terms. */
        public Optional<Map.Entry<RateLine, RateFixedCustomer>> fixedFor(Leg leg, UUID customerId, LocalDate date) {
            if (customerId == null) return Optional.empty();
            for (RateLine l : fixedLines(leg)) {
                for (RateFixedCustomer f : fixedByLine.getOrDefault(l.getId(), List.of())) {
                    if (customerId.equals(f.getCustomerId()) && f.covers(date)) return Optional.of(Map.entry(l, f));
                }
            }
            return Optional.empty();
        }
    }

    // ---------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<RateCard> list() {
        return cards.findAllInCompany(CompanyContext.requireCompanyId());
    }

    /** The legs each card prices (distinct, in leg order), for the list's Leg column and filter. */
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public Map<UUID, List<Leg>> legsByCard(Collection<UUID> cardIds) {
        if (cardIds.isEmpty()) return Map.of();
        Map<UUID, java.util.TreeSet<Leg>> out = new HashMap<>();
        lines.findByCards(CompanyContext.requireCompanyId(), cardIds)
                .forEach(l -> out.computeIfAbsent(l.getCardId(), k -> new java.util.TreeSet<>()).add(l.getLeg()));
        Map<UUID, List<Leg>> res = new HashMap<>();
        out.forEach((k, v) -> res.put(k, List.copyOf(v)));
        return res;
    }

    /** A company admin, or whoever may decide the card's open approval, reads it. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Loaded get(UUID id) {
        RateCard c = load(id);
        requireReader(c);
        return loaded(c);
    }

    @Transactional(readOnly = true)
    public Optional<ApprovalRequest> openApproval(UUID cardId) {
        return approvals.pendingFor(ApprovalSubjectType.RATE_CARD, cardId);
    }

    /** The approved card of a partner's role that covers {@code date}: what prices its parcels (phase 3). */
    @Transactional(readOnly = true)
    public Optional<Loaded> applicable(UUID partnerId, PartnerRole role, LocalDate date) {
        return cards.findVersions(CompanyContext.requireCompanyId(), partnerId, role).stream()
                .filter(c -> c.getStatus() == RateCardStatus.APPROVED && c.covers(date))
                .findFirst().map(this::loaded);
    }

    // ---------------------------------------------------------------- drafting

    @Transactional
    @PreAuthorize(ADMIN)
    public RateCard create(RateCardCommand cmd) {
        UUID companyId = CompanyContext.requireCompanyId();
        if (cmd.partnerId() == null || cmd.partnerRole() == null) throw new BusinessRuleException("Choose the partner and its role.");
        BillingPartner p = partners.findWithinCompany(cmd.partnerId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("BillingPartner", cmd.partnerId()));
        if (!p.roles().contains(cmd.partnerRole())) {
            throw new BusinessRuleException("%s is not a %s.".formatted(p.getName(), roleLabel(cmd.partnerRole())));
        }
        List<RateCard> versions = cards.findVersionsForUpdate(companyId, p.getId(), cmd.partnerRole());
        refuseOpenDraft(versions);
        RateCard c = new RateCard();
        c.setPartnerId(p.getId());
        c.setPartnerRole(cmd.partnerRole());
        c.setCardVersion(nextVersion(versions));
        applyHeader(c, cmd, p);
        RateCard saved = cards.save(c);
        replaceContents(saved, cmd);
        audit.record(AuditAction.RATE_CARD_CREATED, "RateCard", saved.getId(),
                Map.of("partner", p.getName(), "role", cmd.partnerRole().name(), "version", saved.getCardVersion()));
        return saved;
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public RateCard update(UUID id, RateCardCommand cmd) {
        RateCard c = lockEditable(id);
        BillingPartner p = partner(c.getPartnerId());
        applyHeader(c, cmd, p);
        cards.save(c);
        replaceContents(c, cmd);
        audit.record(AuditAction.RATE_CARD_UPDATED, "RateCard", c.getId(), Map.of("lines", cmd.lines().size()));
        return c;
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public void deleteDraft(UUID id) {
        RateCard c = lockEditable(id);
        clearContents(c);
        cards.delete(c);
        audit.record(AuditAction.RATE_CARD_DELETED, "RateCard", c.getId(), Map.of("version", c.getCardVersion()));
    }

    /** A new draft version copied from an approved card, starting no earlier than tomorrow. */
    @Transactional
    @PreAuthorize(ADMIN)
    public RateCard newVersion(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        RateCard src = load(id);
        if (src.getStatus() != RateCardStatus.APPROVED) throw new BusinessRuleException("Start a new version from an approved card.");
        List<RateCard> versions = cards.findVersionsForUpdate(companyId, src.getPartnerId(), src.getPartnerRole());
        refuseOpenDraft(versions);
        Loaded from = loaded(src);
        RateCardCommand copy = toCommand(from);
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        LocalDate start = src.getValidFrom().plusDays(1).isAfter(tomorrow) ? src.getValidFrom().plusDays(1) : tomorrow;
        RateCard c = new RateCard();
        c.setPartnerId(src.getPartnerId());
        c.setPartnerRole(src.getPartnerRole());
        c.setCardVersion(nextVersion(versions));
        c.setSource("NEW_VERSION");
        c.setPreviousCardId(src.getId());
        applyHeader(c, copy, partner(src.getPartnerId()));
        c.setValidFrom(start);
        c.setValidTo(null);
        RateCard saved = cards.save(c);
        replaceContents(saved, copy);
        audit.record(AuditAction.RATE_CARD_VERSIONED, "RateCard", saved.getId(),
                Map.of("from", src.getId().toString(), "version", saved.getCardVersion()));
        return saved;
    }

    // ---------------------------------------------------------------- approval

    /** Checks the draft and sends it for approval; it can't be edited while it waits. */
    @Transactional
    @PreAuthorize(ADMIN)
    public RateCard submit(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        RateCard c = lockEditable(id);
        Loaded l = loaded(c);
        List<String> problems = RateCardRules.problems(toCommand(l));
        if (!problems.isEmpty()) throw new BusinessRuleException(String.join(" ", problems));
        List<RateCard> versions = cards.findVersionsForUpdate(companyId, c.getPartnerId(), c.getPartnerRole());
        String clash = startClash(c, versions);
        if (clash != null) throw new BusinessRuleException(clash);
        BillingPartner p = partner(c.getPartnerId());
        c.setStatus(RateCardStatus.PENDING_APPROVAL);
        c.setSubmittedAt(Instant.now());
        c.setSubmittedBy(SecurityUtils.getCurrentUserId().orElse(null));
        cards.save(c);
        approvals.raise(ApprovalSubjectType.RATE_CARD, c.getId(), "Rate card v%d for %s (%s) from %s: %d line(s)%s"
                .formatted(c.getCardVersion(), p.getName(), roleLabel(c.getPartnerRole()), c.getValidFrom().format(DAY),
                        l.lines().size(), c.getValidTo() == null ? "" : ", until " + c.getValidTo().format(DAY)));
        audit.record(AuditAction.RATE_CARD_SUBMITTED, "RateCard", c.getId(), Map.of("version", c.getCardVersion()));
        return c;
    }

    /** Called by the approval: the card goes live; the version it replaces ends the day before. */
    @Transactional
    void approved(ApprovalRequest r) {
        RateCard c = cards.findForUpdate(r.getSubjectId(), r.getCompanyId()).orElseThrow();
        if (c.getStatus() != RateCardStatus.PENDING_APPROVAL) return;
        List<RateCard> versions = cards.findVersionsForUpdate(r.getCompanyId(), c.getPartnerId(), c.getPartnerRole());
        String clash = startClash(c, versions);
        if (clash != null) throw new BusinessRuleException(clash);
        for (RateCard v : versions) {
            if (v.getId().equals(c.getId()) || v.getStatus() != RateCardStatus.APPROVED) continue;
            if (v.getValidTo() == null || !v.getValidTo().isBefore(c.getValidFrom())) {
                v.setValidTo(c.getValidFrom().minusDays(1));
                cards.save(v);
            }
        }
        c.setStatus(RateCardStatus.APPROVED);
        c.setApprovedAt(Instant.now());
        c.setApprovedBy(SecurityUtils.getCurrentUserId().orElse(null));
        cards.save(c);
        audit.record(AuditAction.RATE_CARD_APPROVED, "RateCard", c.getId(), Map.of("version", c.getCardVersion()));
    }

    /** Rejected or withdrawn: back to a draft to fix. */
    @Transactional
    void returned(ApprovalRequest r) {
        cards.findForUpdate(r.getSubjectId(), r.getCompanyId()).ifPresent(c -> {
            if (c.getStatus() != RateCardStatus.PENDING_APPROVAL) return;
            c.setStatus(RateCardStatus.DRAFT);
            cards.save(c);
            audit.record(AuditAction.RATE_CARD_RETURNED, "RateCard", c.getId(), Map.of("request", r.getStatus().name()));
        });
    }

    /**
     * Why the card can't take effect next to its other versions, or null. Only one draft or waiting card at a time, and a
     * new card starts after every approved one started (an approved card is closed, never overlapped from inside).
     */
    static String startClash(RateCard c, List<RateCard> versions) {
        for (RateCard v : versions) {
            if (v.getId().equals(c.getId())) continue;
            if (v.getStatus() == RateCardStatus.PENDING_APPROVAL) {
                return "Version %d of this card is already waiting for approval.".formatted(v.getCardVersion());
            }
            if (v.getStatus() == RateCardStatus.APPROVED && !c.getValidFrom().isAfter(v.getValidFrom())) {
                return "The card must start after version %d, which starts on %s.".formatted(v.getCardVersion(),
                        v.getValidFrom().format(DAY));
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- simulator

    /** One sample unit for the simulator. ODA null = as the destination pincode says. */
    public record SimParcel(String ref, List<RateTerms.Piece> pieces, BigDecimal declaredValue, Boolean oda, int attempts,
                            int demurrageDays, boolean appointment, boolean officePickup, BigDecimal forwardFreight) {
    }

    public record SimCommand(Leg leg, String destPincode, String originPincode, List<SimParcel> parcels, Integer trips) {
    }

    public record SimResult(PlaceRef destination, PlaceRef origin, RatingResult result) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public SimResult simulate(UUID id, SimCommand s) {
        RateCard c = load(id);
        requireReader(c);
        if (s.leg() == null) throw new BusinessRuleException("Choose the leg to price.");
        if (s.parcels() == null || s.parcels().isEmpty()) throw new BusinessRuleException("Add a sample shipment.");
        PlaceRef dest = s.destPincode() == null || s.destPincode().isBlank() ? null : lanes.place(s.destPincode())
                .orElseThrow(() -> new BusinessRuleException("Pincode " + s.destPincode().trim() + " is not in the pincode master."));
        PlaceRef origin = s.originPincode() == null || s.originPincode().isBlank() ? null : lanes.place(s.originPincode())
                .orElseThrow(() -> new BusinessRuleException("Pincode " + s.originPincode().trim() + " is not in the pincode master."));
        RateTerms.Destination d = new RateTerms.Destination(dest == null ? null : dest.pincode(), origin == null ? null : origin.cityId(),
                dest == null ? null : dest.cityId(), dest == null ? null : dest.districtId(), dest == null ? null : dest.zone());
        int n = 0;
        List<RateTerms.Parcel> ps = new ArrayList<>();
        for (SimParcel p : s.parcels()) {
            n++;
            boolean oda = p.oda() != null ? p.oda() : dest != null && dest.oda();
            ps.add(new RateTerms.Parcel(p.ref() == null || p.ref().isBlank() ? "Sample " + n : p.ref().trim(), p.pieces(),
                    p.declaredValue(), oda, Math.max(0, p.attempts()), Math.max(0, p.demurrageDays()), p.appointment(),
                    p.officePickup(), p.forwardFreight()));
        }
        RatingResult r = RateEngine.price(RateCardMapper.terms(loaded(c)),
                new RateTerms.Unit(s.leg(), d, ps, s.trips() == null ? 1 : s.trips()));
        return new SimResult(dest, origin, r);
    }

    // ---------------------------------------------------------------- helpers

    private void applyHeader(RateCard c, RateCardCommand cmd, BillingPartner p) {
        c.setValidFrom(cmd.validFrom() != null ? cmd.validFrom() : Optional.ofNullable(c.getValidFrom()).orElse(LocalDate.now()));
        c.setValidTo(cmd.validTo());
        c.setBillingUnit(cmd.billingUnit() != null ? cmd.billingUnit()
                : c.getPartnerRole() == PartnerRole.CO_LOADER ? BillingUnit.MANIFEST_LR : BillingUnit.SHIPMENT_LR);
        c.setWeightType(cmd.weightType() != null ? cmd.weightType() : WeightType.CHARGEABLE);
        c.setVolumetricDivisor(cmd.volumetricDivisor());
        c.setCftFactor(cmd.cftFactor());
        c.setCompareLevel(cmd.compareLevel() != null ? cmd.compareLevel() : CompareLevel.PIECE);
        c.setRoundingStep(cmd.roundingStep() != null ? cmd.roundingStep() : BigDecimal.ONE);
        if (cmd.gstType() != null) {
            c.setGstType(cmd.gstType());
            c.setGstRate(cmd.gstType() == GstType.NONE ? BigDecimal.ZERO : Optional.ofNullable(cmd.gstRate()).orElse(BigDecimal.ZERO));
        } else {
            boolean vendor = c.getPartnerRole() == PartnerRole.VENDOR;
            c.setGstType(vendor ? p.getVendorGstType() : p.getCoLoaderGstType());
            c.setGstRate(Optional.ofNullable(vendor ? p.getVendorGstRate() : p.getCoLoaderGstRate()).orElse(BigDecimal.ZERO));
        }
        c.setNotes(BillingPartnerService.clean(cmd.notes(), 500));
    }

    private void replaceContents(RateCard c, RateCardCommand cmd) {
        if (cmd.lines().size() > RateCardRules.MAX_LINES) throw new BusinessRuleException("A card holds at most " + RateCardRules.MAX_LINES + " lines.");
        clearContents(c);
        int no = 0;
        for (LineCmd lc : cmd.lines()) {
            RateLine l = new RateLine();
            l.setCardId(c.getId());
            l.setSortNo(++no);
            l.setLeg(lc.leg() != null ? lc.leg() : Leg.LAST_MILE);
            String pins = String.join(",", RateCardRules.pincodes(lc.destPincodes()));
            if (pins.length() > 2000) throw new BusinessRuleException("Line " + no + ": too many pincodes (at most about 280).");
            l.setDestPincodes(pins.isEmpty() ? null : pins);
            l.setOriginCityId(lc.originCityId());
            l.setDestCityId(lc.destCityId());
            l.setDestDistrictId(lc.destDistrictId());
            l.setDestZone(lc.destZone() == null || lc.destZone().isBlank() ? null : lc.destZone().trim().toUpperCase(Locale.ROOT));
            l.setLaneLabel(RateCardRules.laneLabel(lc, lanes::cityName, lanes::districtName));
            l.setBasis(lc.basis() != null ? lc.basis() : RateBasis.PER_KG);
            l.setRate(lc.rate());
            l.setBoxRate(lc.boxRate());
            l.setMinKg(lc.minKg());
            l.setMinCharge(lc.minCharge());
            l.setExcessRate(lc.excessRate());
            l.setBaseAmount(lc.baseAmount());
            l.setBaseKg(lc.baseKg());
            l.setExtraKgStep(lc.extraKgStep());
            l.setPct(lc.pct());
            l.setFallbackBasis(lc.fallbackBasis());
            l.setFallbackRate(lc.fallbackRate());
            boolean fixed = l.getBasis() == RateBasis.MONTHLY_FIXED;
            if (fixed) {
                l.setLaneLabel("Monthly fixed");
                l.setFixedMode(lc.fixedMode());
                l.setGroupAmount(lc.groupAmount());
                l.setGroupProrate(lc.groupProrate());
                l.setGroupLrCap(lc.groupLrCap());
                l.setGroupOverCapRate(lc.groupOverCapRate());
            }
            RateLine saved = lines.save(l);
            if (fixed) saveFixedCustomers(c, saved, lc, no);
            for (SlabCmd sc : lc.slabs()) {
                if (sc.fromKg() == null || sc.rate() == null) continue;
                RateSlab s = new RateSlab();
                s.setLineId(saved.getId());
                s.setFromKg(sc.fromKg());
                s.setToKg(sc.toKg());
                s.setRate(sc.rate());
                slabs.save(s);
            }
        }
        for (AddonCmd ac : cmd.addons()) {
            if (ac.code() == null || ac.calc() == null || ac.value() == null) continue;
            RateAddon a = new RateAddon();
            a.setCardId(c.getId());
            a.setLeg(ac.leg());
            a.setCode(ac.code());
            a.setCalc(ac.calc());
            a.setValue(ac.value());
            a.setMinValue(ac.minValue());
            addons.save(a);
        }
        for (ShareCmd sc : cmd.shares()) {
            if (sc.component() == null || sc.vendorSharePct() == null) continue;
            RateCollectionShare s = new RateCollectionShare();
            s.setCardId(c.getId());
            s.setComponent(sc.component());
            s.setVendorSharePct(sc.vendorSharePct());
            shares.save(s);
        }
    }

    /** The ticked customers of a monthly fixed line: each must be one of the company's business customers. */
    private void saveFixedCustomers(RateCard c, RateLine line, LineCmd lc, int no) {
        UUID companyId = CompanyContext.requireCompanyId();
        if (lc.customers().size() > MAX_FIXED_CUSTOMERS) {
            throw new BusinessRuleException("Line %d: at most %d customers on one fixed line.".formatted(no, MAX_FIXED_CUSTOMERS));
        }
        Set<UUID> seen = new java.util.HashSet<>();
        for (FixedCustomerCmd fc : lc.customers()) {
            if (fc.customerId() == null || !seen.add(fc.customerId())) continue;
            Customer cu = customers.findByIdWithinCompany(fc.customerId(), companyId)
                    .orElseThrow(() -> new BusinessRuleException("Line %d: a ticked customer was not found.".formatted(no)));
            if (cu.getCustomerType() != CustomerType.BUSINESS) {
                throw new BusinessRuleException("Line %d: %s is not a business customer.".formatted(no, cu.displayName()));
            }
            RateFixedCustomer f = new RateFixedCustomer();
            f.setCardId(c.getId());
            f.setLineId(line.getId());
            f.setCustomerId(fc.customerId());
            f.setMonthlyAmount(lc.fixedMode() == FixedMode.GROUP ? null : fc.monthlyAmount());
            f.setCoveredFrom(fc.coveredFrom() != null ? fc.coveredFrom() : c.getValidFrom());
            f.setCoveredTo(fc.coveredTo());
            f.setProrate(fc.prorate() == null || fc.prorate());
            f.setLrCap(lc.fixedMode() == FixedMode.GROUP ? null : fc.lrCap());
            f.setOverCapRate(lc.fixedMode() == FixedMode.GROUP ? null : fc.overCapRate());
            fixedCustomers.save(f);
        }
    }

    private void clearContents(RateCard c) {
        UUID companyId = c.getCompanyId() != null ? c.getCompanyId() : CompanyContext.requireCompanyId();
        fixedCustomers.deleteAll(fixedCustomers.findByCard(companyId, c.getId()));
        fixedCustomers.flush();
        List<RateLine> old = lines.findByCard(companyId, c.getId());
        if (!old.isEmpty()) {
            slabs.deleteAll(slabs.findByLines(companyId, old.stream().map(RateLine::getId).toList()));
            slabs.flush();
            lines.deleteAll(old);
        }
        addons.deleteAll(addons.findByCard(companyId, c.getId()));
        shares.deleteAll(shares.findByCard(companyId, c.getId()));
        shares.flush();
    }

    public Loaded loaded(RateCard c) {
        UUID companyId = c.getCompanyId();
        List<RateLine> ls = lines.findByCard(companyId, c.getId());
        Map<UUID, List<RateSlab>> byLine = ls.isEmpty() ? Map.of()
                : slabs.findByLines(companyId, ls.stream().map(RateLine::getId).toList()).stream()
                .collect(Collectors.groupingBy(RateSlab::getLineId));
        Map<UUID, List<RateFixedCustomer>> fixed = fixedCustomers.findByCard(companyId, c.getId()).stream()
                .collect(Collectors.groupingBy(RateFixedCustomer::getLineId));
        return new Loaded(c, ls, byLine, addons.findByCard(companyId, c.getId()), shares.findByCard(companyId, c.getId()), fixed);
    }

    static RateCardCommand toCommand(Loaded l) {
        RateCard c = l.card();
        List<LineCmd> ls = l.lines().stream().map(x -> new LineCmd(x.getLeg(), x.getDestPincodes(), x.getOriginCityId(),
                x.getDestCityId(), x.getDestDistrictId(), x.getDestZone(), x.getBasis(), x.getRate(), x.getBoxRate(), x.getMinKg(),
                x.getMinCharge(), x.getExcessRate(), x.getBaseAmount(), x.getBaseKg(), x.getExtraKgStep(), x.getPct(),
                x.getFallbackBasis(), x.getFallbackRate(), l.slabsByLine().getOrDefault(x.getId(), List.of()).stream()
                .map(s -> new SlabCmd(s.getFromKg(), s.getToKg(), s.getRate())).toList(), x.getFixedMode(), x.getGroupAmount(),
                x.getGroupProrate(), x.getGroupLrCap(), x.getGroupOverCapRate(),
                l.fixedByLine().getOrDefault(x.getId(), List.of()).stream().map(f -> new FixedCustomerCmd(f.getCustomerId(),
                        f.getMonthlyAmount(), f.getCoveredFrom(), f.getCoveredTo(), f.isProrate(), f.getLrCap(), f.getOverCapRate()))
                        .toList())).toList();
        List<AddonCmd> as = l.addons().stream().map(a -> new AddonCmd(a.getLeg(), a.getCode(), a.getCalc(), a.getValue(), a.getMinValue())).toList();
        List<ShareCmd> ss = l.shares().stream().map(s -> new ShareCmd(s.getComponent(), s.getVendorSharePct())).toList();
        return new RateCardCommand(c.getPartnerId(), c.getPartnerRole(), c.getValidFrom(), c.getValidTo(), c.getBillingUnit(),
                c.getWeightType(), c.getVolumetricDivisor(), c.getCftFactor(), c.getCompareLevel(), c.getRoundingStep(),
                c.getGstType(), c.getGstRate(), c.getNotes(), ls, as, ss);
    }

    private void requireReader(RateCard c) {
        if (SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)) return;
        if (approvals.canDecideNow(ApprovalSubjectType.RATE_CARD, c.getId())) return;
        throw new ForbiddenException("Only a company admin, or whoever approves it, can open this rate card.");
    }

    private RateCard lockEditable(UUID id) {
        RateCard c = cards.findForUpdate(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("RateCard", id));
        if (!c.isEditable()) {
            throw new BusinessRuleException(c.getStatus() == RateCardStatus.PENDING_APPROVAL
                    ? "The card is waiting for approval; withdraw the request to change it."
                    : "An approved card can't be changed; start a new version.");
        }
        return c;
    }

    private static void refuseOpenDraft(List<RateCard> versions) {
        versions.stream().filter(v -> v.getStatus() == RateCardStatus.DRAFT || v.getStatus() == RateCardStatus.PENDING_APPROVAL)
                .findFirst().ifPresent(v -> {
                    throw new BusinessRuleException("Version %d of this card is still %s; finish it first.".formatted(v.getCardVersion(),
                            v.getStatus() == RateCardStatus.DRAFT ? "a draft" : "waiting for approval"));
                });
    }

    private static int nextVersion(List<RateCard> versions) {
        return versions.stream().mapToInt(RateCard::getCardVersion).max().orElse(0) + 1;
    }

    RateCard load(UUID id) {
        return cards.findWithinCompany(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("RateCard", id));
    }

    private BillingPartner partner(UUID id) {
        return partners.findWithinCompany(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("BillingPartner", id));
    }

    /** Partner names by id, for lists. */
    @Transactional(readOnly = true)
    public Map<UUID, String> partnerNames(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<UUID, String> out = new HashMap<>();
        partners.findAllInCompany(CompanyContext.requireCompanyId()).forEach(p -> {
            if (ids.contains(p.getId())) out.put(p.getId(), p.getName());
        });
        return out;
    }

    static String roleLabel(PartnerRole r) {
        return r == PartnerRole.VENDOR ? "vendor" : "co-loader";
    }

    /** City and district names for a card's lines (for the editor). */
    @Transactional(readOnly = true)
    /** The names of the business customers ticked on the card's monthly fixed lines. */
    public Map<UUID, String> customerNames(Loaded l) {
        UUID companyId = l.card().getCompanyId();
        Map<UUID, String> out = new HashMap<>();
        l.fixedByLine().values().stream().flatMap(List::stream).map(RateFixedCustomer::getCustomerId).distinct()
                .forEach(id -> customers.findByIdWithinCompany(id, companyId).ifPresent(c -> out.put(id, c.displayName())));
        return out;
    }

    public Map<UUID, String> placeNames(Loaded l) {
        Map<UUID, String> out = new HashMap<>();
        Function<UUID, String> city = lanes::cityName;
        for (RateLine x : l.lines()) {
            if (x.getOriginCityId() != null) out.computeIfAbsent(x.getOriginCityId(), city);
            if (x.getDestCityId() != null) out.computeIfAbsent(x.getDestCityId(), city);
            if (x.getDestDistrictId() != null) out.computeIfAbsent(x.getDestDistrictId(), lanes::districtName);
        }
        return out;
    }
}
