package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.application.ApprovalHandler;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A partner's bank change, once decided: approved = the new account replaces the old; otherwise it is dropped. */
@Component
@RequiredArgsConstructor
class PartnerBankApproval implements ApprovalHandler {

    private final BillingPartnerRepository partners;
    private final BillingPartnerBankRepository banks;
    private final AuditService audit;

    @Override
    public ApprovalSubjectType type() {
        return ApprovalSubjectType.PARTNER_BANK;
    }

    @Override
    public void onApproved(ApprovalRequest r) {
        BillingPartner p = partner(r);
        List<BillingPartnerBank> pending = banks.findByStatus(r.getCompanyId(), p.getId(), PartnerBankStatus.PENDING);
        if (pending.isEmpty()) throw new IllegalStateException("No bank account waits for approval for partner " + p.getId());
        Instant now = Instant.now();
        for (BillingPartnerBank old : banks.findByStatus(r.getCompanyId(), p.getId(), PartnerBankStatus.ACTIVE)) {
            old.setStatus(PartnerBankStatus.REPLACED);
            old.setDecidedAt(now);
            banks.save(old);
        }
        BillingPartnerBank b = pending.get(0);
        b.setStatus(PartnerBankStatus.ACTIVE);
        b.setDecidedAt(now);
        banks.save(b);
        p.setBankReviewRequired(false);
        partners.save(p);
        audit.record(AuditAction.BILLING_PARTNER_BANK_ACTIVATED, "BillingPartner", p.getId(), Map.of("account", b.maskedNumber()));
    }

    @Override
    public void onClosedWithoutApproval(ApprovalRequest r) {
        BillingPartner p = partner(r);
        Instant now = Instant.now();
        for (BillingPartnerBank b : banks.findByStatus(r.getCompanyId(), p.getId(), PartnerBankStatus.PENDING)) {
            b.setStatus(PartnerBankStatus.REJECTED);
            b.setDecidedAt(now);
            banks.save(b);
            audit.record(AuditAction.BILLING_PARTNER_BANK_REJECTED, "BillingPartner", p.getId(), Map.of("account", b.maskedNumber()));
        }
        p.setBankReviewRequired(false);
        partners.save(p);
    }

    private BillingPartner partner(ApprovalRequest r) {
        return partners.findWithinCompany(r.getSubjectId(), r.getCompanyId())
                .orElseThrow(() -> new IllegalStateException("Partner " + r.getSubjectId() + " is gone"));
    }
}
