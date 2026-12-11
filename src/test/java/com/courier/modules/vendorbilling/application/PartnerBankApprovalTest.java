package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.shared.audit.application.AuditService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PartnerBankApprovalTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final BillingPartnerBankRepository banks = mock(BillingPartnerBankRepository.class);
    private final PartnerBankApproval handler = new PartnerBankApproval(partners, banks, mock(AuditService.class));

    private BillingPartner partner;
    private BillingPartnerBank oldBank;
    private BillingPartnerBank newBank;
    private ApprovalRequest request;

    private void given() {
        partner = new BillingPartner();
        partner.setId(UUID.randomUUID());
        partner.setBankReviewRequired(true);
        oldBank = bank(PartnerBankStatus.ACTIVE);
        newBank = bank(PartnerBankStatus.PENDING);
        request = new ApprovalRequest();
        request.setCompanyId(COMPANY);
        request.setSubjectId(partner.getId());
        when(partners.findWithinCompany(partner.getId(), COMPANY)).thenReturn(Optional.of(partner));
        when(banks.findByStatus(COMPANY, partner.getId(), PartnerBankStatus.ACTIVE)).thenReturn(List.of(oldBank));
        when(banks.findByStatus(COMPANY, partner.getId(), PartnerBankStatus.PENDING)).thenReturn(List.of(newBank));
        when(banks.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static BillingPartnerBank bank(PartnerBankStatus s) {
        BillingPartnerBank b = new BillingPartnerBank();
        b.setAccountNumber("123456789");
        b.setStatus(s);
        return b;
    }

    @Test
    void approvedReplacesTheOldAccount() {
        given();
        handler.onApproved(request);
        assertThat(newBank.getStatus()).isEqualTo(PartnerBankStatus.ACTIVE);
        assertThat(oldBank.getStatus()).isEqualTo(PartnerBankStatus.REPLACED);
        assertThat(partner.isBankReviewRequired()).isFalse();
    }

    @Test
    void rejectedKeepsTheOldAccount() {
        given();
        handler.onClosedWithoutApproval(request);
        assertThat(newBank.getStatus()).isEqualTo(PartnerBankStatus.REJECTED);
        assertThat(oldBank.getStatus()).isEqualTo(PartnerBankStatus.ACTIVE);
        assertThat(partner.isBankReviewRequired()).isFalse();
    }
}
