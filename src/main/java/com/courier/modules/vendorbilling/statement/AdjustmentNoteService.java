package com.courier.modules.vendorbilling.statement;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.domain.AdjustmentNote;
import com.courier.modules.vendorbilling.domain.AdjustmentNoteRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.LineDispute;
import com.courier.modules.vendorbilling.domain.NoteStatus;
import com.courier.modules.vendorbilling.domain.NoteType;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Credit and debit notes: the only way to change what a partner is paid once a line is priced. Each note goes through
 * the configured approval chain and is billed on the partner's next statement. GST follows the partner's role.
 */
@Service
@RequiredArgsConstructor
public class AdjustmentNoteService {

    private final AdjustmentNoteRepository notes;
    private final BillingPartnerRepository partners;
    private final CostLineRepository lines;
    private final ApprovalService approvals;
    private final AuditService audit;

    public record NoteCmd(UUID partnerId, PartnerRole role, NoteType type, BigDecimal amount, String reason, UUID costLineId) {
    }

    @Transactional
    @PreAuthorize(StatementService.ADMIN)
    public AdjustmentNote raise(NoteCmd cmd) {
        UUID companyId = CompanyContext.requireCompanyId();
        if (cmd.partnerId() == null) throw new BusinessRuleException("Choose the partner.");
        BillingPartner p = partners.findWithinCompany(cmd.partnerId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("BillingPartner", cmd.partnerId()));
        CostLine line = null;
        if (cmd.costLineId() != null) {
            line = lines.findWithinCompany(cmd.costLineId(), companyId).orElseThrow(() -> new ResourceNotFoundException("CostLine", cmd.costLineId()));
            if (!p.getId().equals(line.getPartnerId())) throw new BusinessRuleException("That cost line is not this partner's.");
        }
        PartnerRole role = cmd.role() != null ? cmd.role() : line != null ? line.getPartnerRole() : null;
        return save(p, role, cmd.type(), cmd.amount(), cmd.reason(), line, null);
    }

    /** A note settling a dispute (raised by {@link StatementService#resolve}). */
    AdjustmentNote raiseForDispute(LineDispute d, CostLine l, NoteType type, BigDecimal amount, String reason) {
        BillingPartner p = partners.findWithinCompany(d.getPartnerId(), d.getCompanyId()).orElseThrow();
        return save(p, l.getPartnerRole(), type, amount, "Dispute on " + l.getUnitRef() + ": " + reason, l, d.getId());
    }

    private AdjustmentNote save(BillingPartner p, PartnerRole role, NoteType type, BigDecimal amount, String reason, CostLine line,
                                UUID disputeId) {
        if (type == null) throw new BusinessRuleException("Choose a credit note (pay more) or a debit note (pay less).");
        if (role == null) throw new BusinessRuleException("Choose the role (vendor or co-loader) the note is for.");
        if (role == PartnerRole.VENDOR && p.getVendorBranchId() == null) throw new BusinessRuleException(p.getName() + " is not a vendor.");
        if (role == PartnerRole.CO_LOADER && p.getCoLoaderId() == null) throw new BusinessRuleException(p.getName() + " is not a co-loader.");
        if (amount == null || amount.signum() <= 0) throw new BusinessRuleException("Enter an amount above zero (before GST).");
        if (amount.scale() > 2) throw new BusinessRuleException("Enter the amount in rupees and paise.");
        if (reason == null || reason.isBlank()) throw new BusinessRuleException("Give the reason for the note.");
        AdjustmentNote n = new AdjustmentNote();
        n.setNoteNo(nextNumber(type));
        n.setPartnerId(p.getId());
        n.setPartnerRole(role);
        n.setNoteType(type);
        n.setAmount(amount.setScale(2, RoundingMode.UNNECESSARY));
        GstType gst = role == PartnerRole.VENDOR ? p.getVendorGstType() : p.getCoLoaderGstType();
        BigDecimal rate = role == PartnerRole.VENDOR ? p.getVendorGstRate() : p.getCoLoaderGstRate();
        n.setGstType(gst == null ? GstType.NONE : gst);
        n.setGstRate(gst == null || gst == GstType.NONE || rate == null ? BigDecimal.ZERO : rate);
        String r = reason.trim();
        n.setReason(r.length() > 500 ? r.substring(0, 500) : r);
        n.setCostLineId(line == null ? null : line.getId());
        n.setDisputeId(disputeId);
        AdjustmentNote saved = notes.save(n);
        approvals.raise(ApprovalSubjectType.ADJUSTMENT_NOTE, saved.getId(), "%s %s for %s: %s, %s".formatted(
                type == NoteType.CREDIT ? "Credit note" : "Debit note", saved.getNoteNo(), p.getName(), Money.inr(saved.getAmount()), r));
        audit.record(AuditAction.ADJUSTMENT_NOTE_RAISED, "AdjustmentNote", saved.getId(),
                Map.of("type", type.name(), "amount", saved.getAmount(), "partner", p.getName()));
        return saved;
    }

    private String nextNumber(NoteType type) {
        LocalDate d = StatementService.today();
        String prefix = "%s%02d%02d-".formatted(type == NoteType.CREDIT ? "CN" : "DN", d.getYear() % 100, d.getMonthValue());
        return prefix + "%04d".formatted(notes.countNumbered(CompanyContext.requireCompanyId(), prefix + "%") + 1);
    }

    @Transactional
    void approved(ApprovalRequest r) {
        notes.findWithinCompany(r.getSubjectId(), r.getCompanyId()).ifPresent(n -> {
            if (n.getStatus() != NoteStatus.PENDING_APPROVAL) return;
            n.setStatus(NoteStatus.APPROVED);
            n.setApprovedAt(Instant.now());
            notes.save(n);
            audit.record(AuditAction.ADJUSTMENT_NOTE_APPROVED, "AdjustmentNote", n.getId(), Map.of("amount", n.getAmount()));
        });
    }

    @Transactional
    void returned(ApprovalRequest r) {
        notes.findWithinCompany(r.getSubjectId(), r.getCompanyId()).ifPresent(n -> {
            if (n.getStatus() != NoteStatus.PENDING_APPROVAL) return;
            n.setStatus(NoteStatus.REJECTED);
            notes.save(n);
            audit.record(AuditAction.ADJUSTMENT_NOTE_REJECTED, "AdjustmentNote", n.getId(), Map.of("amount", n.getAmount()));
        });
    }

    @Transactional(readOnly = true)
    @PreAuthorize(StatementService.ADMIN)
    public Page<AdjustmentNote> search(UUID partnerId, NoteStatus status, Pageable page) {
        return notes.search(CompanyContext.requireCompanyId(), partnerId, status, page);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public AdjustmentNote read(UUID id) {
        AdjustmentNote n = notes.findWithinCompany(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("AdjustmentNote", id));
        if (!SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)
                && !approvals.canDecideNow(ApprovalSubjectType.ADJUSTMENT_NOTE, n.getId())) {
            throw new ForbiddenException("Only a company admin, or whoever approves it, can open this note.");
        }
        return n;
    }
}
