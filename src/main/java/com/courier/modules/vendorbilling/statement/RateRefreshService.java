package com.courier.modules.vendorbilling.statement;

import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.domain.AdjustmentNoteRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.LineDisputeRepository;
import com.courier.modules.vendorbilling.domain.PartnerStatement;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Refresh rates: prices past handovers (manifests, DRS deliveries, pickups, returns) again with today's box weights and
 * the approved rate card for each handover's day, and brings their draft or sent statements up to date.
 *
 * <p>Only work that is still open changes. A handover is left as it is when any of its lines is on a statement the
 * partner has accepted (or later), or has a dispute or an adjustment note: those amounts are agreed, and a difference
 * there is settled with a note. Monthly fixed charges and reversed lines are never touched. Handovers in the period that
 * were never priced are priced too (as "Price past work" does, at most 62 days back).
 */
@Service
@RequiredArgsConstructor
public class RateRefreshService {

    static final String ADMIN = "hasRole('COMPANY_ADMIN')";
    /** How far back one refresh may reach. */
    static final int MAX_DAYS = 186;
    /** Price past work reaches at most this far back (see CostLineService#backfill). */
    private static final int BACKFILL_DAYS = 62;

    private final CostLineRepository lines;
    private final CostLineService costLines;
    private final PartnerStatementRepository statements;
    private final LineDisputeRepository disputes;
    private final AdjustmentNoteRepository notes;
    private final StatementService statementService;
    private final AuditService audit;

    /**
     * What a refresh did.
     *
     * @param handovers     handovers priced again
     * @param changed       of those, the ones whose amount changed
     * @param locked        handovers left alone: on an accepted (or later) statement, disputed, or with a note
     * @param unpriced      lines that still could not be priced (no card, lane or weight)
     * @param newlyPriced   lines written for work that had none yet
     * @param before        taxable of the repriced handovers before
     * @param after         taxable of the repriced handovers now
     * @param statements    draft or sent statements brought up to date
     */
    public record Result(int handovers, int changed, int locked, int unpriced, int newlyPriced, BigDecimal before,
                         BigDecimal after, List<String> statements) {
    }

    /** Refresh one partner (or all, when null) for handovers from {@code from} to {@code to} (India dates). */
    @Transactional
    @PreAuthorize(ADMIN)
    public Result refresh(LocalDate from, LocalDate to, UUID partnerId) {
        LocalDate today = StatementService.today();
        if (from == null) throw new BusinessRuleException("Choose the first day to refresh.");
        LocalDate end = to == null || to.isAfter(today) ? today : to;
        if (from.isAfter(end)) throw new BusinessRuleException("The first day must be on or before the last day.");
        if (from.isBefore(today.minusDays(MAX_DAYS))) {
            throw new BusinessRuleException("Refresh at most %d days back at a time.".formatted(MAX_DAYS));
        }
        UUID companyId = CompanyContext.requireCompanyId();
        // New work first, so it is not counted as repriced below.
        LocalDate backfillFrom = from.isBefore(today.minusDays(BACKFILL_DAYS)) ? today.minusDays(BACKFILL_DAYS) : from;
        CostLineService.Backfill fresh = costLines.backfill(backfillFrom);
        Result r = run(companyId, lines.findToRefresh(companyId, partnerId, from, end), fresh.priced() + fresh.unpriced());
        audit.record(AuditAction.PARTNER_RATES_REFRESHED, "CostLine", partnerId == null ? companyId : partnerId,
                Map.of("from", from.toString(), "to", end.toString(), "handovers", r.handovers(), "changed", r.changed(),
                        "locked", r.locked(), "before", r.before(), "after", r.after()));
        return r;
    }

    /** Refresh the lines of one draft or sent statement and bring its totals up to date. */
    @Transactional
    @PreAuthorize(ADMIN)
    public Result refreshStatement(UUID statementId) {
        UUID companyId = CompanyContext.requireCompanyId();
        PartnerStatement s = statements.findWithinCompany(statementId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("PartnerStatement", statementId));
        if (!s.isOpenForChanges()) {
            throw new BusinessRuleException("Statement %s is %s: its amounts are agreed. Correct a line with an adjustment note."
                    .formatted(s.getStatementNo(), s.getStatus().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')));
        }
        Result r = run(companyId, lines.findOnStatement(companyId, s.getId()), 0);
        // Always recompute: TDS or a note may have moved even when no line did.
        if (!r.statements().contains(s.getStatementNo())) statementService.refill(s);
        audit.record(AuditAction.PARTNER_RATES_REFRESHED, "PartnerStatement", s.getId(),
                Map.of("statementNo", s.getStatementNo(), "handovers", r.handovers(), "changed", r.changed(),
                        "locked", r.locked(), "before", r.before(), "after", r.after(), "net", s.getNet()));
        return r;
    }

    private Result run(UUID companyId, List<CostLine> candidates, int newlyPriced) {
        Map<String, CostLine> firstOfSource = new LinkedHashMap<>();
        for (CostLine l : candidates) {
            if (l.getSourceType() == CostSourceType.MONTHLY_FIXED || l.getStatus() == CostLineStatus.REVERSED) continue;
            firstOfSource.putIfAbsent(l.getSourceType() + ":" + l.getSourceId(), l);
        }
        Map<UUID, Optional<PartnerStatement>> statementCache = new HashMap<>();
        Map<UUID, PartnerStatement> touched = new LinkedHashMap<>();
        int handovers = 0;
        int changed = 0;
        int locked = 0;
        int unpriced = 0;
        BigDecimal before = BigDecimal.ZERO;
        BigDecimal after = BigDecimal.ZERO;
        for (CostLine first : firstOfSource.values()) {
            List<CostLine> live = lines.findBySource(companyId, first.getSourceType(), first.getSourceId()).stream()
                    .filter(l -> l.getStatus() != CostLineStatus.REVERSED).toList();
            if (live.isEmpty()) continue;
            boolean isLocked = false;
            UUID onStatement = null;
            for (CostLine l : live) {
                if (l.getStatementId() != null) {
                    Optional<PartnerStatement> st = statementCache.computeIfAbsent(l.getStatementId(),
                            id -> statements.findWithinCompany(id, companyId));
                    if (st.isEmpty() || !st.get().isOpenForChanges()) isLocked = true;
                    else onStatement = l.getStatementId();
                }
                if (disputes.existsForLine(companyId, l.getId()) || notes.existsForLine(companyId, l.getId())) isLocked = true;
            }
            if (isLocked) {
                locked++;
                continue;
            }
            BigDecimal was = sum(live);
            List<String> oldKey = live.stream().map(RateRefreshService::fingerprint).sorted().toList();
            Optional<List<CostLine>> written = costLines.reprice(first.getSourceType(), first.getSourceId(), live);
            if (written.isEmpty()) continue;
            handovers++;
            BigDecimal now = sum(written.get());
            before = before.add(was);
            after = after.add(now);
            if (!oldKey.equals(written.get().stream().map(RateRefreshService::fingerprint).sorted().toList())) changed++;
            for (CostLine l : written.get()) {
                if (l.getStatus() == CostLineStatus.UNPRICED) unpriced++;
            }
            if (onStatement != null) {
                PartnerStatement st = statementCache.get(onStatement).get();
                List<CostLine> keep = new ArrayList<>();
                for (CostLine l : written.get()) {
                    // Only priced work for the statement's partner goes back on it; anything else waits for a later statement.
                    if (l.getStatus() == CostLineStatus.PRICED && Objects.equals(l.getPartnerId(), st.getPartnerId())) {
                        l.setStatementId(onStatement);
                        keep.add(l);
                    }
                }
                lines.saveAll(keep);
                touched.put(onStatement, st);
            }
        }
        lines.flush();
        touched.values().forEach(statementService::refill);
        return new Result(handovers, changed, locked, unpriced, newlyPriced, before, after,
                touched.values().stream().map(PartnerStatement::getStatementNo).toList());
    }

    private static BigDecimal sum(List<CostLine> ls) {
        return ls.stream().map(CostLine::getTaxable).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** What a line bills (to tell a changed handover from one priced the same). */
    private static String fingerprint(CostLine l) {
        return String.join("|", String.valueOf(l.getPartnerId()), String.valueOf(l.getLeg()), String.valueOf(l.getUnitId()),
                String.valueOf(l.getStatus()), plain(l.getBilledKg()), plain(l.getTaxable()), plain(l.getGstAmount()),
                String.valueOf(l.getBoxes()), String.valueOf(l.getCardVersion()));
    }

    private static String plain(BigDecimal b) {
        return b == null ? "-" : b.stripTrailingZeros().toPlainString();
    }
}
