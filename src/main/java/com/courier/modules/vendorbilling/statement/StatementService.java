package com.courier.modules.vendorbilling.statement;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.costing.FixedChargeService;
import com.courier.modules.vendorbilling.domain.AdjustmentNote;
import com.courier.modules.vendorbilling.domain.PartnerCollection;
import com.courier.modules.vendorbilling.domain.PartnerCollectionRepository;
import com.courier.modules.vendorbilling.domain.AdjustmentNoteRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.DisputeOutcome;
import com.courier.modules.vendorbilling.domain.DisputeStatus;
import com.courier.modules.vendorbilling.domain.LineDispute;
import com.courier.modules.vendorbilling.domain.LineDisputeRepository;
import com.courier.modules.vendorbilling.domain.NoteType;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.modules.vendorbilling.domain.PartnerInvoice;
import com.courier.modules.vendorbilling.domain.PartnerInvoiceRepository;
import com.courier.modules.vendorbilling.domain.PartnerPayment;
import com.courier.modules.vendorbilling.domain.PartnerPaymentRepository;
import com.courier.modules.vendorbilling.domain.PartnerStatement;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
import com.courier.modules.vendorbilling.domain.PaymentDirection;
import com.courier.modules.vendorbilling.domain.PaymentMode;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Partner statements (design: phase 4): built from frozen priced cost lines and approved notes, then sent, accepted
 * (with disputed lines taken out), invoiced and matched, approved through the configured chain, and paid. Nobody types an
 * amount: totals are always worked out from the lines and notes on the statement.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StatementService {

    static final String ADMIN = "hasRole('COMPANY_ADMIN')";
    /** Phase 7: the partner itself, in the portal, on its own statement once sent. */
    static final String ADMIN_OR_PARTNER = "hasRole('COMPANY_ADMIN') or @partnerPortalAccess.ownsStatement(#id)";
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static final BigDecimal TOLERANCE = BigDecimal.ONE;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private final PartnerStatementRepository statements;
    private final CostLineRepository lines;
    private final AdjustmentNoteRepository notes;
    private final LineDisputeRepository disputes;
    private final PartnerInvoiceRepository invoices;
    private final PartnerPaymentRepository payments;
    private final BillingPartnerRepository partners;
    private final BillingPartnerBankRepository banks;
    private final ApprovalService approvals;
    private final CostLineService costLines;
    private final AdjustmentNoteService noteService;
    private final AuditService audit;
    private final ObjectMapper json;
    private final PartnerCollectionRepository shares;
    private final FixedChargeService fixedCharges;
    private final com.courier.modules.vendorbilling.portal.PartnerPortalAccess portal;

    public static LocalDate today() {
        return LocalDate.now(INDIA);
    }

    // ---------------------------------------------------------------- generating

    public record Generated(String period, int created, int existing, long unpriced, List<UUID> statementIds) {
    }

    /**
     * Builds the month's statement for every partner with something to bill (or one partner). Safe to run again: a
     * partner that already has the month's statement keeps it, and nothing is billed twice.
     */
    @Transactional
    @PreAuthorize(ADMIN)
    public Generated generate(YearMonth period, UUID partnerId) {
        return generateNow(period, partnerId);
    }

    /** For the monthly job (no user). */
    @Transactional
    public Generated generateNow(YearMonth period, UUID onlyPartner) {
        UUID companyId = CompanyContext.requireCompanyId();
        LocalDate end = period.atEndOfMonth();
        if (!end.isBefore(today())) {
            throw new BusinessRuleException("A month can be billed once it is over: %s ends on %s."
                    .formatted(period.format(MONTH), end.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))));
        }
        fixedCharges.generate(period, onlyPartner);
        Instant notesBefore = end.plusDays(1).atStartOfDay(INDIA).toInstant();
        Set<UUID> who = new LinkedHashSet<>();
        if (onlyPartner != null) {
            who.add(onlyPartner);
        } else {
            who.addAll(lines.partnersWithBillable(companyId, end));
            who.addAll(notes.partnersWithBillable(companyId, notesBefore));
        }
        int created = 0;
        int existing = 0;
        List<UUID> ids = new ArrayList<>();
        for (UUID pid : who) {
            BillingPartner p = partners.findWithinCompany(pid, companyId).orElseThrow(() -> new ResourceNotFoundException("BillingPartner", pid));
            Optional<PartnerStatement> had = statements.findForPeriod(companyId, pid, period.toString());
            if (had.isPresent()) {
                existing++;
                ids.add(had.get().getId());
                continue;
            }
            List<CostLine> ls = lines.findBillable(companyId, pid, end);
            List<AdjustmentNote> ns = notes.findBillable(companyId, pid, notesBefore);
            if (ls.isEmpty() && ns.isEmpty()) continue;
            PartnerStatement s = new PartnerStatement();
            s.setStatementNo(nextNumber(companyId, period));
            s.setPartnerId(pid);
            s.setPeriod(period.toString());
            s.setPeriodFrom(period.atDay(1));
            s.setPeriodTo(end);
            if (p.isCarryNegativeBalance()) {
                statements.findReceivables(companyId, pid, s.getPeriodFrom()).stream().findFirst().ifPresent(r -> {
                    s.setBroughtForward(r.getNet());
                    s.setBroughtFromId(r.getId());
                    r.setStatus(StatementStatus.CARRIED);
                    r.setClosedAt(Instant.now());
                    statements.save(r);
                });
            }
            PartnerStatement saved = statements.save(s);
            ls.forEach(l -> l.setStatementId(saved.getId()));
            lines.saveAll(ls);
            ns.forEach(n -> n.setStatementId(saved.getId()));
            notes.saveAll(ns);
            fill(saved, p, ls, ns);
            statements.save(saved);
            audit.record(AuditAction.STATEMENT_GENERATED, "PartnerStatement", saved.getId(),
                    Map.of("period", saved.getPeriod(), "lines", ls.size(), "notes", ns.size(), "net", saved.getNet()));
            created++;
            ids.add(saved.getId());
        }
        long unpriced = lines.countUnpricedUpTo(companyId, end);
        return new Generated(period.toString(), created, existing, unpriced, ids);
    }

    /** Works out the statement's money from its lines and notes (never typed). */
    void fill(PartnerStatement s, BillingPartner p, List<CostLine> ls, List<AdjustmentNote> ns) {
        List<StatementMath.Taxed> items = new ArrayList<>();
        BigDecimal linesTaxable = BigDecimal.ZERO;
        for (CostLine l : ls) {
            items.add(new StatementMath.Taxed(l.getGstType(), l.getGstRate(), l.getTaxable()));
            linesTaxable = linesTaxable.add(l.getTaxable());
        }
        BigDecimal sharesTaxable = BigDecimal.ZERO;
        BigDecimal collected = BigDecimal.ZERO;
        List<PartnerCollection> cs = ls.isEmpty() ? List.of()
                : shares.findActiveForLines(s.getCompanyId(), ls.stream().map(CostLine::getId).toList());
        for (PartnerCollection c : cs) {
            items.add(new StatementMath.Taxed(c.getGstType(), c.getGstRate(), c.getShareAmount()));
            sharesTaxable = sharesTaxable.add(c.getShareAmount());
            collected = collected.add(c.getAmount());
        }
        BigDecimal notesTaxable = BigDecimal.ZERO;
        for (AdjustmentNote n : ns) {
            items.add(new StatementMath.Taxed(n.getGstType(), n.getGstRate(), n.signedAmount()));
            notesTaxable = notesTaxable.add(n.signedAmount());
        }
        StatementMath.Totals t = StatementMath.totals(items);
        s.setLineCount(ls.size());
        s.setLinesTaxable(linesTaxable);
        s.setSharesTaxable(sharesTaxable);
        s.setCollected(collected);
        s.setNotesTaxable(notesTaxable);
        s.setTaxable(t.taxable());
        s.setForwardGst(t.forwardGst());
        s.setRcmGst(t.rcmGst());
        s.setGstJson(toJson(t.gst()));
        s.setInvoiceValue(t.invoiceValue());

        LocalDate fyFrom = financialYearStart(s.getPeriodFrom());
        Object[] year = statements.yearSoFar(s.getCompanyId(), s.getPartnerId(), fyFrom, s.getPeriodFrom()).get(0);
        Tds.Result tds = Tds.of(Tds.Terms.of(p), t.taxable(), (BigDecimal) year[0], (BigDecimal) year[1]);
        s.setTdsSection(tds.section());
        s.setTdsRate(tds.rate());
        s.setTdsBase(tds.base());
        s.setTdsAmount(tds.amount());
        s.setTdsWorking(tds.working());
        s.setNet(StatementMath.net(t.invoiceValue(), tds.amount(), s.getCollections(), s.getBroughtForward()));
    }

    static LocalDate financialYearStart(LocalDate d) {
        int y = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return LocalDate.of(y, 4, 1);
    }

    private String nextNumber(UUID companyId, YearMonth period) {
        String prefix = "ST%02d%02d-".formatted(period.getYear() % 100, period.getMonthValue());
        return prefix + "%04d".formatted(statements.countNumbered(companyId, prefix + "%") + 1);
    }

    // ---------------------------------------------------------------- partner review

    @Transactional
    @PreAuthorize(ADMIN)
    public PartnerStatement send(UUID id) {
        PartnerStatement s = load(id);
        require(s, StatementStatus.DRAFT, "Only a draft is sent.");
        s.setStatus(StatementStatus.SENT);
        s.setSentAt(Instant.now());
        audit.record(AuditAction.STATEMENT_SENT, "PartnerStatement", s.getId(), Map.of("net", s.getNet()));
        return statements.save(s);
    }

    /** The partner disputes one line: it leaves the statement until resolved; the rest goes on. */
    @Transactional
    @PreAuthorize(ADMIN_OR_PARTNER)
    public LineDispute dispute(UUID id, UUID lineId, String reason, BigDecimal partnerAmount) {
        PartnerStatement s = load(id);
        if (!s.isOpenForChanges()) throw new BusinessRuleException("A line can be disputed only before the statement is accepted.");
        if (reason == null || reason.isBlank()) throw new BusinessRuleException("Give the partner's reason.");
        UUID companyId = s.getCompanyId();
        CostLine l = lines.findWithinCompany(lineId, companyId).orElseThrow(() -> new ResourceNotFoundException("CostLine", lineId));
        if (!s.getId().equals(l.getStatementId())) throw new BusinessRuleException("That line is not on this statement.");
        LineDispute d = new LineDispute();
        d.setCostLineId(l.getId());
        d.setPartnerId(s.getPartnerId());
        d.setStatementId(s.getId());
        d.setReason(reason.trim().length() > 500 ? reason.trim().substring(0, 500) : reason.trim());
        d.setPartnerAmount(partnerAmount);
        d.setOpenLineId(l.getId());
        LineDispute saved = disputes.save(d);
        l.setStatementId(null);
        lines.save(l);
        refill(s);
        audit.record(AuditAction.STATEMENT_LINE_DISPUTED, "PartnerStatement", s.getId(),
                Map.of("line", l.getUnitRef(), "amount", l.getTaxable()));
        return saved;
    }

    /** The partner accepts the statement (as it now stands, without disputed lines). */
    @Transactional
    @PreAuthorize(ADMIN_OR_PARTNER)
    public PartnerStatement accept(UUID id) {
        PartnerStatement s = load(id);
        require(s, StatementStatus.SENT, "Send the statement to the partner first.");
        s.setStatus(StatementStatus.ACCEPTED);
        s.setAcceptedAt(Instant.now());
        s.setAcceptedBy(SecurityUtils.getCurrentUserId().orElse(null));
        audit.record(AuditAction.STATEMENT_ACCEPTED, "PartnerStatement", s.getId(), Map.of("net", s.getNet()));
        return statements.save(s);
    }

    /** Takes a draft or sent statement back: its lines and notes are free to bill again; a receivable it carried is restored. */
    @Transactional
    @PreAuthorize(ADMIN)
    public void withdraw(UUID id) {
        PartnerStatement s = load(id);
        if (!s.isOpenForChanges()) throw new BusinessRuleException("Only a draft or sent statement can be withdrawn.");
        UUID companyId = s.getCompanyId();
        List<CostLine> ls = lines.findOnStatement(companyId, s.getId());
        ls.forEach(l -> l.setStatementId(null));
        lines.saveAll(ls);
        List<AdjustmentNote> ns = notes.findOnStatement(companyId, s.getId());
        ns.forEach(n -> n.setStatementId(null));
        notes.saveAll(ns);
        List<LineDispute> ds = disputes.findByStatement(companyId, s.getId());
        ds.forEach(d -> d.setStatementId(null));
        disputes.saveAll(ds);
        if (s.getBroughtFromId() != null) {
            statements.findWithinCompany(s.getBroughtFromId(), companyId).ifPresent(r -> {
                r.setStatus(StatementStatus.APPROVED);
                r.setClosedAt(null);
                statements.save(r);
            });
        }
        audit.record(AuditAction.STATEMENT_WITHDRAWN, "PartnerStatement", s.getId(),
                Map.of("statementNo", s.getStatementNo(), "lines", ls.size()));
        statements.delete(s);
        statements.flush();
    }

    private void refill(PartnerStatement s) {
        UUID companyId = s.getCompanyId();
        BillingPartner p = partners.findWithinCompany(s.getPartnerId(), companyId).orElseThrow();
        fill(s, p, lines.findOnStatement(companyId, s.getId()), notes.findOnStatement(companyId, s.getId()));
        statements.save(s);
    }

    // ---------------------------------------------------------------- invoice

    public record InvoiceCmd(String invoiceNo, LocalDate invoiceDate, String gstin, BigDecimal taxable, BigDecimal gst) {
    }

    /** Records the partner's GST invoice and matches it: taxable and GST within ₹1, and the partner's GSTIN. */
    @Transactional
    @PreAuthorize(ADMIN_OR_PARTNER)
    public PartnerInvoice recordInvoice(UUID id, InvoiceCmd cmd) {
        PartnerStatement s = load(id);
        if (s.getStatus() != StatementStatus.ACCEPTED && s.getStatus() != StatementStatus.INVOICE_RECEIVED
                && s.getStatus() != StatementStatus.MATCHED) {
            throw new BusinessRuleException("Record the invoice once the partner has accepted the statement.");
        }
        if (cmd.invoiceNo() == null || cmd.invoiceNo().isBlank()) throw new BusinessRuleException("Enter the invoice number.");
        if (cmd.invoiceDate() == null || cmd.invoiceDate().isAfter(today())) throw new BusinessRuleException("Enter the invoice date (not in the future).");
        if (cmd.taxable() == null) throw new BusinessRuleException("Enter the invoice's taxable value.");
        BillingPartner p = partners.findWithinCompany(s.getPartnerId(), s.getCompanyId()).orElseThrow();
        PartnerInvoice inv = invoices.findByStatement(s.getCompanyId(), s.getId()).orElseGet(PartnerInvoice::new);
        inv.setStatementId(s.getId());
        inv.setInvoiceNo(cmd.invoiceNo().trim());
        inv.setInvoiceDate(cmd.invoiceDate());
        inv.setGstin(cmd.gstin() == null || cmd.gstin().isBlank() ? null : cmd.gstin().trim().toUpperCase(Locale.ROOT));
        inv.setTaxable(cmd.taxable());
        inv.setGst(cmd.gst() == null ? BigDecimal.ZERO : cmd.gst());
        List<String> why = mismatches(s, p, inv);
        inv.setMatched(why.isEmpty());
        inv.setMismatch(why.isEmpty() ? null : String.join("\n", why));
        PartnerInvoice saved = invoices.save(inv);
        s.setStatus(why.isEmpty() ? StatementStatus.MATCHED : StatementStatus.INVOICE_RECEIVED);
        statements.save(s);
        audit.record(AuditAction.STATEMENT_INVOICE_RECORDED, "PartnerStatement", s.getId(),
                Map.of("invoiceNo", saved.getInvoiceNo(), "matched", saved.isMatched()));
        return saved;
    }

    static List<String> mismatches(PartnerStatement s, BillingPartner p, PartnerInvoice inv) {
        List<String> why = new ArrayList<>();
        BigDecimal dt = inv.getTaxable().subtract(s.getTaxable());
        if (dt.abs().compareTo(TOLERANCE) > 0) {
            why.add("Taxable value %s differs from the statement's %s by %s.".formatted(Money.inr(inv.getTaxable()),
                    Money.inr(s.getTaxable()), Money.inr(dt.abs())));
        }
        BigDecimal dg = inv.getGst().subtract(s.getForwardGst());
        if (dg.abs().compareTo(TOLERANCE) > 0) {
            why.add(s.getForwardGst().signum() == 0
                    ? "The invoice charges GST %s, but this partner's GST is not charged forward (RCM or none).".formatted(Money.inr(inv.getGst()))
                    : "GST %s differs from the statement's %s.".formatted(Money.inr(inv.getGst()), Money.inr(s.getForwardGst())));
        }
        if (s.getForwardGst().signum() > 0) {
            if (p.getGstin() == null || p.getGstin().isBlank()) {
                why.add("The partner has no GSTIN on file: add it under Billing Partners.");
            } else if (inv.getGstin() == null || !inv.getGstin().equalsIgnoreCase(p.getGstin().trim())) {
                why.add("Invoice GSTIN %s is not the partner's %s.".formatted(inv.getGstin() == null ? "(none)" : inv.getGstin(), p.getGstin()));
            }
        }
        return why;
    }

    // ---------------------------------------------------------------- approval

    /** Sends a matched statement (or an accepted one that needs no GST invoice) through the approval chain. */
    @Transactional
    @PreAuthorize(ADMIN)
    public PartnerStatement submit(UUID id) {
        PartnerStatement s = load(id);
        boolean noInvoiceNeeded = s.getStatus() == StatementStatus.ACCEPTED && s.getForwardGst().signum() == 0;
        if (s.getStatus() != StatementStatus.MATCHED && !noInvoiceNeeded) {
            throw new BusinessRuleException(s.getForwardGst().signum() > 0
                    ? "Record a matching GST invoice before sending this for approval."
                    : "The partner must accept the statement first.");
        }
        BillingPartner p = partners.findWithinCompany(s.getPartnerId(), s.getCompanyId()).orElseThrow();
        s.setStatus(StatementStatus.PENDING_APPROVAL);
        statements.save(s);
        approvals.raise(ApprovalSubjectType.STATEMENT, s.getId(), "Statement %s for %s, %s: %s %s".formatted(s.getStatementNo(),
                p.getName(), YearMonth.parse(s.getPeriod()).format(MONTH), s.getNet().signum() < 0 ? "receivable" : "net payable",
                Money.inr(s.getNet().abs())));
        audit.record(AuditAction.STATEMENT_SUBMITTED, "PartnerStatement", s.getId(), Map.of("net", s.getNet()));
        return s;
    }

    /** Called by the approval: payable from now (due after the partner's credit days); nothing to pay settles it. */
    @Transactional
    void approved(ApprovalRequest r) {
        PartnerStatement s = statements.findWithinCompany(r.getSubjectId(), r.getCompanyId()).orElseThrow();
        if (s.getStatus() != StatementStatus.PENDING_APPROVAL) return;
        BillingPartner p = partners.findWithinCompany(s.getPartnerId(), s.getCompanyId()).orElseThrow();
        s.setApprovedAt(Instant.now());
        s.setDueDate(today().plusDays(Math.max(0, p.getCreditDays())));
        if (s.getNet().signum() == 0) {
            s.setStatus(StatementStatus.SETTLED);
            s.setClosedAt(Instant.now());
        } else {
            s.setStatus(StatementStatus.APPROVED);
        }
        statements.save(s);
        audit.record(AuditAction.STATEMENT_APPROVED, "PartnerStatement", s.getId(), Map.of("net", s.getNet()));
    }

    /** Rejected or withdrawn: back to where it was before approval. */
    @Transactional
    void returned(ApprovalRequest r) {
        statements.findWithinCompany(r.getSubjectId(), r.getCompanyId()).ifPresent(s -> {
            if (s.getStatus() != StatementStatus.PENDING_APPROVAL) return;
            boolean matched = invoices.findByStatement(s.getCompanyId(), s.getId()).map(PartnerInvoice::isMatched).orElse(false);
            s.setStatus(matched ? StatementStatus.MATCHED : StatementStatus.ACCEPTED);
            statements.save(s);
            audit.record(AuditAction.STATEMENT_RETURNED, "PartnerStatement", s.getId(), Map.of("status", s.getStatus().name()));
        });
    }

    // ---------------------------------------------------------------- money

    public record PaymentCmd(BigDecimal amount, LocalDate paidOn, PaymentMode mode, String reference, String remarks) {
    }

    /** Records the payment of an approved statement: the exact net, to the partner's approved bank account. */
    @Transactional
    @PreAuthorize(ADMIN)
    public PartnerPayment pay(UUID id, PaymentCmd cmd) {
        PartnerStatement s = load(id);
        require(s, StatementStatus.APPROVED, "Only an approved statement is paid.");
        if (s.getNet().signum() <= 0) throw new BusinessRuleException("Nothing is payable on this statement: record a receipt instead.");
        checkMoney(cmd, s.getNet());
        UUID bankId = null;
        if (cmd.mode() != PaymentMode.CASH && cmd.mode() != PaymentMode.CHEQUE) {
            BillingPartnerBank bank = banks.findByStatus(s.getCompanyId(), s.getPartnerId(), PartnerBankStatus.ACTIVE).stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("The partner has no approved bank account: add one and have it approved first."));
            bankId = bank.getId();
        }
        PartnerPayment pmt = savePayment(s, PaymentDirection.PAID, cmd, bankId);
        s.setStatus(StatementStatus.PAID);
        s.setClosedAt(Instant.now());
        statements.save(s);
        audit.record(AuditAction.STATEMENT_PAID, "PartnerStatement", s.getId(),
                Map.of("amount", cmd.amount(), "mode", cmd.mode().name(), "reference", String.valueOf(cmd.reference())));
        return pmt;
    }

    /** Records money received from a partner for an approved receivable (negative net). */
    @Transactional
    @PreAuthorize(ADMIN)
    public PartnerPayment receive(UUID id, PaymentCmd cmd) {
        PartnerStatement s = load(id);
        require(s, StatementStatus.APPROVED, "Only an approved statement is settled.");
        if (s.getNet().signum() >= 0) throw new BusinessRuleException("The partner owes nothing on this statement.");
        checkMoney(cmd, s.getNet().negate());
        PartnerPayment pmt = savePayment(s, PaymentDirection.RECEIVED, cmd, null);
        s.setStatus(StatementStatus.SETTLED);
        s.setClosedAt(Instant.now());
        statements.save(s);
        audit.record(AuditAction.STATEMENT_RECEIPT_RECORDED, "PartnerStatement", s.getId(),
                Map.of("amount", cmd.amount(), "mode", cmd.mode().name()));
        return pmt;
    }

    private void checkMoney(PaymentCmd cmd, BigDecimal due) {
        if (cmd.mode() == null) throw new BusinessRuleException("Choose how it was paid.");
        if (cmd.paidOn() == null || cmd.paidOn().isAfter(today())) throw new BusinessRuleException("Enter the payment date (not in the future).");
        if (cmd.amount() == null || cmd.amount().compareTo(due) != 0) {
            throw new BusinessRuleException("The amount must be the statement's %s exactly.".formatted(Money.inr(due)));
        }
        if (cmd.mode() != PaymentMode.CASH && (cmd.reference() == null || cmd.reference().isBlank())) {
            throw new BusinessRuleException(cmd.mode() == PaymentMode.CHEQUE ? "Enter the cheque number." : "Enter the UTR or reference.");
        }
    }

    private PartnerPayment savePayment(PartnerStatement s, PaymentDirection dir, PaymentCmd cmd, UUID bankId) {
        PartnerPayment p = new PartnerPayment();
        p.setStatementId(s.getId());
        p.setPartnerId(s.getPartnerId());
        p.setDirection(dir);
        p.setAmount(cmd.amount());
        p.setPaidOn(cmd.paidOn());
        p.setMode(cmd.mode());
        p.setReference(cmd.reference() == null || cmd.reference().isBlank() ? null : cmd.reference().trim());
        p.setBankId(bankId);
        p.setRemarks(cmd.remarks() == null || cmd.remarks().isBlank() ? null : cmd.remarks().trim());
        return payments.save(p);
    }

    // ---------------------------------------------------------------- disputes

    public record ResolveCmd(DisputeOutcome outcome, String resolution, NoteType noteType, BigDecimal noteAmount) {
    }

    /**
     * Settles a dispute: our amount stands (the line bills on the next statement), a note for the difference (raised
     * for approval; the line bills as priced), or the line is withdrawn (reversed, never billed).
     */
    @Transactional
    @PreAuthorize(ADMIN)
    public LineDispute resolve(UUID disputeId, ResolveCmd cmd) {
        UUID companyId = CompanyContext.requireCompanyId();
        LineDispute d = disputes.findWithinCompany(disputeId, companyId).orElseThrow(() -> new ResourceNotFoundException("LineDispute", disputeId));
        if (d.getStatus() != DisputeStatus.OPEN) throw new BusinessRuleException("This dispute is already resolved.");
        if (cmd.outcome() == null) throw new BusinessRuleException("Choose how the dispute is resolved.");
        if (cmd.resolution() == null || cmd.resolution().isBlank()) throw new BusinessRuleException("Say how it was resolved.");
        CostLine l = lines.findWithinCompany(d.getCostLineId(), companyId).orElseThrow();
        switch (cmd.outcome()) {
            case OURS_STANDS -> { }
            case NOTE -> {
                AdjustmentNote n = noteService.raiseForDispute(d, l, cmd.noteType(), cmd.noteAmount(), cmd.resolution().trim());
                d.setNoteId(n.getId());
            }
            case WITHDRAWN -> costLines.reverse(l, "Withdrawn after dispute: " + cmd.resolution().trim());
        }
        d.setStatus(DisputeStatus.RESOLVED);
        d.setOutcome(cmd.outcome());
        d.setResolution(cmd.resolution().trim().length() > 500 ? cmd.resolution().trim().substring(0, 500) : cmd.resolution().trim());
        d.setOpenLineId(null);
        d.setResolvedAt(Instant.now());
        d.setResolvedBy(SecurityUtils.getCurrentUserId().orElse(null));
        LineDispute saved = disputes.save(d);
        audit.record(AuditAction.LINE_DISPUTE_RESOLVED, "LineDispute", d.getId(),
                Map.of("outcome", cmd.outcome().name(), "line", l.getUnitRef()));
        return saved;
    }

    // ---------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public PartnerStatement read(UUID id) {
        PartnerStatement s = load(id);
        if (!SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)
                && !approvals.canDecideNow(ApprovalSubjectType.STATEMENT, s.getId())
                && !portal.ownsStatement(s.getId())) {
            throw new ForbiddenException("Only a company admin, whoever approves it, or the partner once it is sent can open this statement.");
        }
        return s;
    }

    PartnerStatement load(UUID id) {
        return statements.findWithinCompany(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("PartnerStatement", id));
    }

    private static void require(PartnerStatement s, StatementStatus st, String message) {
        if (s.getStatus() != st) throw new BusinessRuleException(message);
    }

    private String toJson(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
