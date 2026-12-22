package com.courier.modules.vendorbilling.statement;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.domain.AdjustmentNote;
import com.courier.modules.vendorbilling.domain.AdjustmentNoteRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.PartnerCollectionRepository;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.DisputeStatus;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.LineDispute;
import com.courier.modules.vendorbilling.domain.LineDisputeRepository;
import com.courier.modules.vendorbilling.domain.NoteStatus;
import com.courier.modules.vendorbilling.domain.NoteType;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.modules.vendorbilling.domain.PartnerInvoice;
import com.courier.modules.vendorbilling.domain.PartnerInvoiceRepository;
import com.courier.modules.vendorbilling.domain.PartnerPayment;
import com.courier.modules.vendorbilling.domain.PartnerPaymentRepository;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.PartnerStatement;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
import com.courier.modules.vendorbilling.domain.PaymentDirection;
import com.courier.modules.vendorbilling.domain.PaymentMode;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reading statements, notes and disputes for people, and the payment and TDS reports. */
@Service
@RequiredArgsConstructor
public class StatementQueryService {

    private final StatementService statementService;
    private final AdjustmentNoteService noteService;
    private final PartnerStatementRepository statements;
    private final CostLineRepository lines;
    private final AdjustmentNoteRepository notes;
    private final LineDisputeRepository disputes;
    private final PartnerInvoiceRepository invoices;
    private final PartnerPaymentRepository payments;
    private final BillingPartnerRepository partners;
    private final BillingPartnerBankRepository banks;
    private final ApprovalService approvals;
    private final AuditService audit;
    private final ObjectMapper json;
    private final PartnerCollectionRepository collections;
    private final com.courier.modules.vendorbilling.portal.PartnerPortalAccess portal;

    public record StatementRow(UUID id, String statementNo, UUID partnerId, String partnerName, String period, StatementStatus status,
                               int lineCount, BigDecimal taxable, BigDecimal forwardGst, BigDecimal rcmGst, BigDecimal invoiceValue,
                               BigDecimal tdsAmount, BigDecimal broughtForward, BigDecimal net, LocalDate dueDate, Instant approvedAt) {
    }

    public record GstGroupView(GstType type, BigDecimal rate, BigDecimal taxable, BigDecimal gst) {
    }

    public record LineRow(UUID id, Leg leg, PartnerRole role, String source, String unitRef, LocalDate eventDate, String laneLabel,
                          String basis, BigDecimal billedKg, Integer boxes, Integer cardVersion, GstType gstType, BigDecimal gstRate,
                          BigDecimal taxable, Integer fixedLrs, Integer fixedDays) {
    }

    public record NoteRow(UUID id, String noteNo, UUID partnerId, String partnerName, PartnerRole role, NoteType type,
                          BigDecimal amount, GstType gstType, BigDecimal gstRate, String reason, String lineRef, NoteStatus status,
                          Instant createdAt, Instant approvedAt, UUID statementId, String statementNo) {
    }

    public record DisputeRow(UUID id, UUID costLineId, String lineRef, Leg leg, BigDecimal lineAmount, String reason,
                             BigDecimal partnerAmount, DisputeStatus status, String outcome, String resolution, String noteNo,
                             Instant createdAt, UUID statementId, String statementNo, String partnerName, boolean evidence,
                             boolean byPartner) {
    }

    public record InvoiceView(String invoiceNo, LocalDate invoiceDate, String gstin, BigDecimal taxable, BigDecimal gst,
                              boolean matched, List<String> mismatch, boolean file, boolean byPartner) {
    }

    public record PaymentView(PaymentDirection direction, BigDecimal amount, LocalDate paidOn, PaymentMode mode, String reference,
                              String bankLabel, String remarks) {
    }

    public record Detail(StatementRow statement, String partnerGstin, String partnerPan, boolean partnerHasBank,
                         List<GstGroupView> gst, String tdsSection, BigDecimal tdsRate, BigDecimal tdsBase, String tdsWorking,
                         BigDecimal collections, String broughtFromNo, List<LineRow> lines, List<NoteRow> notes,
                         List<DisputeRow> disputes, InvoiceView invoice, PaymentView payment, UUID approvalId,
                         BigDecimal linesTaxable, BigDecimal notesTaxable, BigDecimal sharesTaxable, BigDecimal collected,
                         List<ShareRow> shares) {
    }

    /** A to-pay or COD amount the partner collected on a line on the statement, with its share (earned, not deducted). */
    public record ShareRow(UUID costLineId, String shipmentRef, CollectionComponent component, BigDecimal amount, BigDecimal sharePct,
                           BigDecimal shareAmount, GstType gstType, BigDecimal gstRate) {
    }

    // ---------------------------------------------------------------- statements

    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public Page<StatementRow> search(String period, StatementStatus status, UUID partnerId, Pageable page) {
        Page<PartnerStatement> p = statements.search(CompanyContext.requireCompanyId(), blank(period), status, partnerId, page);
        Map<UUID, String> names = partnerNames(p.getContent().stream().map(PartnerStatement::getPartnerId).toList());
        return p.map(s -> row(s, names));
    }

    /** Phase 7: the caller's own partner's statements, every one but drafts. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Page<StatementRow> forPartner(Pageable page) {
        BillingPartner p = portal.requirePartner();
        return statements.findSentToPartner(CompanyContext.requireCompanyId(), p.getId(), page)
                .map(s -> row(s, Map.of(p.getId(), p.getName())));
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID id) {
        PartnerStatement s = statementService.read(id);
        UUID companyId = s.getCompanyId();
        BillingPartner p = partners.findWithinCompany(s.getPartnerId(), companyId).orElseThrow();
        Map<UUID, String> names = Map.of(p.getId(), p.getName());
        List<CostLine> onStatement = lines.findOnStatement(companyId, s.getId());
        List<LineRow> ls = onStatement.stream().map(StatementQueryService::lineRow).toList();
        List<ShareRow> sh = onStatement.isEmpty() ? List.of()
                : collections.findActiveForLines(companyId, onStatement.stream().map(CostLine::getId).toList()).stream()
                        .map(c -> new ShareRow(c.getCostLineId(), c.getShipmentRef(), c.getComponent(), c.getAmount(), c.getSharePct(),
                                c.getShareAmount(), c.getGstType(), c.getGstRate())).toList();
        List<NoteRow> ns = notes.findOnStatement(companyId, s.getId()).stream().map(n -> noteRow(n, names, Map.of(s.getId(), s.getStatementNo()))).toList();
        List<DisputeRow> ds = disputeRows(disputes.findByStatement(companyId, s.getId()), Map.of(s.getId(), s.getStatementNo()), names);
        InvoiceView inv = invoices.findByStatement(companyId, s.getId()).map(StatementQueryService::invoiceView).orElse(null);
        PaymentView pay = payments.findByStatement(companyId, s.getId()).map(this::paymentView).orElse(null);
        boolean hasBank = !banks.findByStatus(companyId, p.getId(), PartnerBankStatus.ACTIVE).isEmpty();
        String fromNo = s.getBroughtFromId() == null ? null
                : statements.findWithinCompany(s.getBroughtFromId(), companyId).map(PartnerStatement::getStatementNo).orElse(null);
        UUID approvalId = approvals.pendingFor(ApprovalSubjectType.STATEMENT, s.getId()).map(ApprovalRequest::getId).orElse(null);
        return new Detail(row(s, names), p.getGstin(), p.getPan(), hasBank, gstGroups(s.getGstJson()), s.getTdsSection(), s.getTdsRate(),
                s.getTdsBase(), s.getTdsWorking(), s.getCollections(), fromNo, ls, ns, ds, inv, pay, approvalId,
                s.getLinesTaxable(), s.getNotesTaxable(), s.getSharesTaxable(), s.getCollected(), sh);
    }

    // ---------------------------------------------------------------- notes and disputes

    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public Page<NoteRow> notes(UUID partnerId, NoteStatus status, Pageable page) {
        Page<AdjustmentNote> p = noteService.search(partnerId, status, page);
        Map<UUID, String> names = partnerNames(p.getContent().stream().map(AdjustmentNote::getPartnerId).toList());
        Map<UUID, String> nos = statementNos(p.getContent().stream().map(AdjustmentNote::getStatementId).toList());
        Map<UUID, String> refs = lineRefs(p.getContent().stream().map(AdjustmentNote::getCostLineId).toList());
        return p.map(n -> withLineRef(noteRow(n, names, nos), refs.get(n.getCostLineId())));
    }

    @Transactional(readOnly = true)
    public NoteRow note(UUID id) {
        AdjustmentNote n = noteService.read(id);
        NoteRow r = noteRow(n, partnerNames(List.of(n.getPartnerId())), statementNos(java.util.Collections.singletonList(n.getStatementId())));
        return withLineRef(r, lineRefs(java.util.Collections.singletonList(n.getCostLineId())).get(n.getCostLineId()));
    }

    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public List<DisputeRow> disputes(DisputeStatus status, UUID partnerId) {
        List<LineDispute> ds = disputes.search(CompanyContext.requireCompanyId(), status, partnerId);
        return disputeRows(ds, statementNos(ds.stream().map(LineDispute::getStatementId).toList()),
                partnerNames(ds.stream().map(LineDispute::getPartnerId).toList()));
    }

    // ---------------------------------------------------------------- reports

    public record ToPay(UUID statementId, String statementNo, String partnerName, String period, BigDecimal net, LocalDate dueDate,
                        boolean hasBank, String accountHolder, String accountMasked, String ifsc) {
    }

    /** Approved statements waiting for payment, earliest due first, with whether the partner has an approved account. */
    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public List<ToPay> toPay() {
        UUID companyId = CompanyContext.requireCompanyId();
        List<PartnerStatement> ss = statements.findToPay(companyId);
        Map<UUID, String> names = partnerNames(ss.stream().map(PartnerStatement::getPartnerId).toList());
        Map<UUID, BillingPartnerBank> bank = activeBanks(companyId, ss.stream().map(PartnerStatement::getPartnerId).toList());
        return ss.stream().map(s -> {
            BillingPartnerBank b = bank.get(s.getPartnerId());
            return new ToPay(s.getId(), s.getStatementNo(), names.get(s.getPartnerId()), s.getPeriod(), s.getNet(), s.getDueDate(),
                    b != null, b == null ? null : b.getAccountHolder(), b == null ? null : mask(b.getAccountNumber()),
                    b == null ? null : b.getIfsc());
        }).toList();
    }

    /** A bank upload file (CSV) for the chosen approved statements whose partner has an approved account. */
    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public byte[] bankFile(Collection<UUID> ids) {
        UUID companyId = CompanyContext.requireCompanyId();
        Set<UUID> want = new HashSet<>(ids);
        List<PartnerStatement> ss = statements.findToPay(companyId).stream().filter(s -> want.isEmpty() || want.contains(s.getId())).toList();
        Map<UUID, String> names = partnerNames(ss.stream().map(PartnerStatement::getPartnerId).toList());
        Map<UUID, BillingPartnerBank> bank = activeBanks(companyId, ss.stream().map(PartnerStatement::getPartnerId).toList());
        StringBuilder csv = new StringBuilder("Beneficiary name,Account number,IFSC,Bank,Amount,Reference,Partner,Due date\n");
        int n = 0;
        for (PartnerStatement s : ss) {
            BillingPartnerBank b = bank.get(s.getPartnerId());
            if (b == null) continue;
            csv.append(String.join(",", cell(b.getAccountHolder()), cell(b.getAccountNumber()), cell(b.getIfsc()),
                    cell(b.getBankName()), s.getNet().toPlainString(), cell(s.getStatementNo()), cell(names.get(s.getPartnerId())),
                    s.getDueDate() == null ? "" : s.getDueDate().toString())).append('\n');
            n++;
        }
        audit.record(AuditAction.STATEMENT_BANK_FILE_EXPORTED, "PartnerStatement", null, Map.of("rows", n));
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    public record TdsRow(String statementNo, String period, String partnerName, String pan, String section, BigDecimal rate,
                         BigDecimal base, BigDecimal tds, StatementStatus status, LocalDate paidOn) {
    }

    /** TDS deducted on approved statements in a financial year (April {@code fy} to March {@code fy + 1}). */
    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public List<TdsRow> tdsRegister(int fy) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<PartnerStatement> ss = statements.findWithTds(companyId, LocalDate.of(fy, 4, 1), LocalDate.of(fy + 1, 3, 31),
                EnumSet.of(StatementStatus.APPROVED, StatementStatus.PAID, StatementStatus.SETTLED, StatementStatus.CARRIED));
        Map<UUID, BillingPartner> ps = partners.findAllInCompany(companyId).stream().collect(Collectors.toMap(BillingPartner::getId, Function.identity()));
        return ss.stream().map(s -> {
            BillingPartner p = ps.get(s.getPartnerId());
            LocalDate paid = payments.findByStatement(companyId, s.getId()).map(PartnerPayment::getPaidOn).orElse(null);
            return new TdsRow(s.getStatementNo(), s.getPeriod(), p == null ? null : p.getName(), p == null ? null : p.getPan(),
                    s.getTdsSection(), s.getTdsRate(), s.getTdsBase(), s.getTdsAmount(), s.getStatus(), paid);
        }).toList();
    }

    // ---------------------------------------------------------------- mapping

    private StatementRow row(PartnerStatement s, Map<UUID, String> names) {
        return new StatementRow(s.getId(), s.getStatementNo(), s.getPartnerId(), names.get(s.getPartnerId()), s.getPeriod(), s.getStatus(),
                s.getLineCount(), s.getTaxable(), s.getForwardGst(), s.getRcmGst(), s.getInvoiceValue(), s.getTdsAmount(),
                s.getBroughtForward(), s.getNet(), s.getDueDate(), s.getApprovedAt());
    }

    private static LineRow lineRow(CostLine l) {
        return new LineRow(l.getId(), l.getLeg(), l.getPartnerRole(), l.getSourceType().name(), l.getUnitRef(), l.getEventDate(),
                l.getLaneLabel(), l.getBasis() == null ? null : l.getBasis().name(), l.getBilledKg(), l.getBoxes(), l.getCardVersion(),
                l.getGstType(), l.getGstRate(), l.getTaxable(), l.getFixedLrs(), l.getFixedDays());
    }

    private static NoteRow noteRow(AdjustmentNote n, Map<UUID, String> names, Map<UUID, String> statementNos) {
        return new NoteRow(n.getId(), n.getNoteNo(), n.getPartnerId(), names.get(n.getPartnerId()), n.getPartnerRole(), n.getNoteType(),
                n.getAmount(), n.getGstType(), n.getGstRate(), n.getReason(), null, n.getStatus(), n.getCreatedAt(), n.getApprovedAt(),
                n.getStatementId(), n.getStatementId() == null ? null : statementNos.get(n.getStatementId()));
    }

    private static NoteRow withLineRef(NoteRow r, String ref) {
        return new NoteRow(r.id(), r.noteNo(), r.partnerId(), r.partnerName(), r.role(), r.type(), r.amount(), r.gstType(), r.gstRate(),
                r.reason(), ref, r.status(), r.createdAt(), r.approvedAt(), r.statementId(), r.statementNo());
    }

    private List<DisputeRow> disputeRows(List<LineDispute> ds, Map<UUID, String> statementNos, Map<UUID, String> names) {
        UUID companyId = CompanyContext.requireCompanyId();
        Map<UUID, CostLine> ls = ds.isEmpty() ? Map.of() : lines.findAllWithin(companyId, ds.stream().map(LineDispute::getCostLineId).toList())
                .stream().collect(Collectors.toMap(CostLine::getId, Function.identity()));
        Map<UUID, String> noteNos = new HashMap<>();
        ds.stream().map(LineDispute::getNoteId).filter(java.util.Objects::nonNull).distinct()
                .forEach(id -> notes.findWithinCompany(id, companyId).ifPresent(n -> noteNos.put(id, n.getNoteNo())));
        return ds.stream().map(d -> {
            CostLine l = ls.get(d.getCostLineId());
            return new DisputeRow(d.getId(), d.getCostLineId(), l == null ? null : l.getUnitRef(), l == null ? null : l.getLeg(),
                    l == null ? null : l.getTaxable(), d.getReason(), d.getPartnerAmount(), d.getStatus(),
                    d.getOutcome() == null ? null : d.getOutcome().name(), d.getResolution(), noteNos.get(d.getNoteId()), d.getCreatedAt(),
                    d.getStatementId(), d.getStatementId() == null ? null : statementNos.get(d.getStatementId()), names.get(d.getPartnerId()),
                    d.getEvidenceUrl() != null, d.isRaisedByPartner());
        }).toList();
    }

    private static InvoiceView invoiceView(PartnerInvoice i) {
        return new InvoiceView(i.getInvoiceNo(), i.getInvoiceDate(), i.getGstin(), i.getTaxable(), i.getGst(), i.isMatched(),
                i.getMismatch() == null ? List.of() : List.of(i.getMismatch().split("\n")), i.getFileUrl() != null, i.isSentByPartner());
    }

    private PaymentView paymentView(PartnerPayment p) {
        String label = p.getBankId() == null ? null : banks.findWithinCompany(p.getBankId(), p.getCompanyId())
                .map(b -> b.getAccountHolder() + " · " + mask(b.getAccountNumber()) + " · " + b.getIfsc()).orElse(null);
        return new PaymentView(p.getDirection(), p.getAmount(), p.getPaidOn(), p.getMode(), p.getReference(), label, p.getRemarks());
    }

    private List<GstGroupView> gstGroups(String js) {
        if (js == null || js.isBlank()) return List.of();
        try {
            return json.readValue(js, new TypeReference<List<GstGroupView>>() { });
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<UUID, String> partnerNames(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return partners.findAllInCompany(CompanyContext.requireCompanyId()).stream()
                .collect(Collectors.toMap(BillingPartner::getId, BillingPartner::getName));
    }

    private Map<UUID, String> statementNos(Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        UUID companyId = CompanyContext.requireCompanyId();
        ids.stream().filter(java.util.Objects::nonNull).distinct()
                .forEach(id -> statements.findWithinCompany(id, companyId).ifPresent(s -> out.put(id, s.getStatementNo())));
        return out;
    }

    /** Looked up with a null id for a note raised by hand (no cost line), which {@code Map.of()} refuses. */
    private Map<UUID, String> lineRefs(Collection<UUID> ids) {
        List<UUID> want = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (want.isEmpty()) return new HashMap<>();
        return lines.findAllWithin(CompanyContext.requireCompanyId(), want).stream()
                .collect(Collectors.toMap(CostLine::getId, CostLine::getUnitRef));
    }

    private Map<UUID, BillingPartnerBank> activeBanks(UUID companyId, Collection<UUID> partnerIds) {
        Map<UUID, BillingPartnerBank> out = new HashMap<>();
        for (UUID pid : new HashSet<>(partnerIds)) {
            Optional<BillingPartnerBank> b = banks.findByStatus(companyId, pid, PartnerBankStatus.ACTIVE).stream().findFirst();
            b.ifPresent(x -> out.put(pid, x));
        }
        return out;
    }

    static String mask(String account) {
        if (account == null || account.length() <= 4) return account;
        return "XXXX" + account.substring(account.length() - 4);
    }

    private static String cell(String v) {
        if (v == null) return "";
        String s = v.replace("\"", "\"\"");
        // keep spreadsheet formulas out of the file
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s + "\"" : s;
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
