package com.courier.modules.vendorbilling.portal;

import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.LineDispute;
import com.courier.modules.vendorbilling.domain.LineDisputeRepository;
import com.courier.modules.vendorbilling.domain.PartnerInvoice;
import com.courier.modules.vendorbilling.domain.PartnerInvoiceRepository;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.modules.vendorbilling.statement.StatementService;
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
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Phase 7: what a delivery partner does in its portal. The rules are the statement service's own (the partner accepts
 * or disputes a sent statement and sends its GST invoice once accepted); this adds the files: a dispute may carry a
 * photo, and the partner's invoice must carry the invoice itself. Files are links into object storage, handed out
 * signed for a few minutes.
 */
@Service
@RequiredArgsConstructor
public class PartnerPortalService {

    static final Duration LINK_TTL = Duration.ofMinutes(10);

    private final PartnerPortalAccess access;
    private final StatementService statements;
    private final PartnerStatementRepository statementRepo;
    private final LineDisputeRepository disputes;
    private final PartnerInvoiceRepository invoices;
    private final FileStoragePort storage;

    /** The partner the caller manages, and how many of its statements wait for it. */
    public record Me(UUID partnerId, String name, List<PartnerRole> roles, long toReview, long toInvoice) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Me me() {
        BillingPartner p = access.requirePartner();
        UUID companyId = CompanyContext.requireCompanyId();
        var all = statementRepo.findSentToPartner(companyId, p.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent();
        long review = all.stream().filter(s -> s.getStatus() == StatementStatus.SENT).count();
        long invoice = all.stream().filter(s -> s.getStatus() == StatementStatus.INVOICE_RECEIVED
                || (s.getStatus() == StatementStatus.ACCEPTED && s.getForwardGst().signum() > 0)).count();
        return new Me(p.getId(), p.getName(), p.roles().stream().sorted().toList(), review, invoice);
    }

    /** The partner disputes one line of its sent statement, with an optional photo or PDF. */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public LineDispute dispute(UUID statementId, UUID lineId, String reason, BigDecimal partnerAmount, byte[] file) {
        access.requirePartner();
        if (partnerAmount != null && partnerAmount.signum() < 0) throw new BusinessRuleException("The amount you expected can't be negative.");
        if (file != null && file.length > 0) PortalFiles.kindOf(file); // refuse a bad file before anything changes
        LineDispute d = statements.dispute(statementId, lineId, reason, partnerAmount);
        // Stored once the dispute is accepted; a storage failure rolls the dispute back.
        d.setEvidenceUrl(file == null || file.length == 0 ? null : store(file, statementId, "dispute"));
        d.setRaisedByPartner(true);
        return disputes.save(d);
    }

    @Transactional
    @PreAuthorize("isAuthenticated()")
    public void accept(UUID statementId) {
        access.requirePartner();
        statements.accept(statementId);
    }

    /** The partner sends its GST invoice for an accepted statement, with the invoice file. */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public PartnerInvoice invoice(UUID statementId, StatementService.InvoiceCmd cmd, byte[] file) {
        access.requirePartner();
        if (file == null || file.length == 0) throw new BusinessRuleException("Attach the invoice (PDF or photo).");
        PortalFiles.kindOf(file);
        PartnerInvoice inv = statements.recordInvoice(statementId, cmd);
        inv.setFileUrl(store(file, statementId, "invoice"));
        inv.setSentByPartner(true);
        return invoices.save(inv);
    }

    // ---------------------------------------------------------------- files (admins and the partner itself)

    /** A short-lived link to the invoice file of a statement. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public String invoiceFileLink(UUID statementId) {
        allowed(statementId);
        PartnerInvoice inv = invoices.findByStatement(CompanyContext.requireCompanyId(), statementId)
                .filter(i -> i.getFileUrl() != null)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice file", statementId));
        return storage.presignGet(inv.getFileUrl(), LINK_TTL);
    }

    /** A short-lived link to the photo or PDF attached to a dispute. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public String evidenceLink(UUID disputeId) {
        LineDispute d = disputes.findWithinCompany(disputeId, CompanyContext.requireCompanyId())
                .filter(x -> x.getEvidenceUrl() != null)
                .orElseThrow(() -> new ResourceNotFoundException("Dispute photo", disputeId));
        if (!isAdmin() && access.callerPartner().map(p -> !p.getId().equals(d.getPartnerId())).orElse(true)) {
            throw new ForbiddenException(PartnerPortalAccess.NOT_A_PARTNER);
        }
        return storage.presignGet(d.getEvidenceUrl(), LINK_TTL);
    }

    private void allowed(UUID statementId) {
        if (!isAdmin() && !access.ownsStatement(statementId)) throw new ForbiddenException(PartnerPortalAccess.NOT_A_PARTNER);
    }

    private static boolean isAdmin() {
        return SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN);
    }

    private String store(byte[] file, UUID statementId, String what) {
        PortalFiles.Kind k = PortalFiles.kindOf(file);
        String key = what + "-" + UUID.randomUUID() + "." + k.extension();
        return storage.upload(new FileStoragePort.UploadRequest(file, key, k.contentType(),
                "vendor-billing/" + CompanyContext.requireCompanyId() + "/" + statementId)).url();
    }
}
