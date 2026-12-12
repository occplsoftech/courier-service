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
import com.courier.modules.vendorbilling.domain.NoteStatus;
import com.courier.modules.vendorbilling.domain.NoteType;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdjustmentNoteServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final AdjustmentNoteRepository notes = mock(AdjustmentNoteRepository.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final CostLineRepository lines = mock(CostLineRepository.class);
    private final ApprovalService approvals = mock(ApprovalService.class);
    private AdjustmentNoteService service;
    private BillingPartner partner;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new AdjustmentNoteService(notes, partners, lines, approvals, mock(AuditService.class));
        partner = new BillingPartner();
        partner.setName("Pune Express");
        partner.setVendorBranchId(UUID.randomUUID());
        partner.setVendorGstType(GstType.FORWARD);
        partner.setVendorGstRate(new BigDecimal("18"));
        when(partners.findWithinCompany(partner.getId(), COMPANY)).thenReturn(Optional.of(partner));
        when(notes.save(any())).thenAnswer(i -> i.getArgument(0));
        when(notes.countNumbered(eq(COMPANY), anyString())).thenReturn(2L);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private AdjustmentNoteService.NoteCmd cmd(PartnerRole role, String amount) {
        return new AdjustmentNoteService.NoteCmd(partner.getId(), role, NoteType.CREDIT, amount == null ? null : new BigDecimal(amount),
                "Extra trip to Hinjewadi", null);
    }

    @Test
    void aNoteTakesTheRolesGstAndGoesForApproval() {
        AdjustmentNote n = service.raise(cmd(PartnerRole.VENDOR, "750.5"));

        assertThat(n.getNoteNo()).startsWith("CN").endsWith("-0003");
        assertThat(n.getAmount()).isEqualByComparingTo("750.50");
        assertThat(n.getGstType()).isEqualTo(GstType.FORWARD);
        assertThat(n.getGstRate()).isEqualByComparingTo("18");
        assertThat(n.getStatus()).isEqualTo(NoteStatus.PENDING_APPROVAL);
        verify(approvals).raise(eq(ApprovalSubjectType.ADJUSTMENT_NOTE), eq(n.getId()), anyString());
    }

    @Test
    void theNoteMustSuitThePartnerAndTheAmount() {
        assertThatThrownBy(() -> service.raise(cmd(PartnerRole.CO_LOADER, "10"))).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Pune Express is not a co-loader.");
        assertThatThrownBy(() -> service.raise(cmd(PartnerRole.VENDOR, "0"))).hasMessageContaining("above zero");
        assertThatThrownBy(() -> service.raise(cmd(PartnerRole.VENDOR, "1.005"))).hasMessageContaining("rupees and paise");
    }

    @Test
    void aLineFromAnotherPartnerIsRefused() {
        CostLine other = new CostLine();
        other.setPartnerId(UUID.randomUUID());
        when(lines.findWithinCompany(other.getId(), COMPANY)).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.raise(new AdjustmentNoteService.NoteCmd(partner.getId(), null, NoteType.DEBIT, BigDecimal.TEN,
                "x", other.getId()))).hasMessage("That cost line is not this partner's.");
    }

    @Test
    void approvalAndRejection() {
        AdjustmentNote n = service.raise(cmd(PartnerRole.VENDOR, "100"));
        when(notes.findWithinCompany(n.getId(), COMPANY)).thenReturn(Optional.of(n));
        ApprovalRequest r = new ApprovalRequest();
        r.setSubjectId(n.getId());
        r.setCompanyId(COMPANY);

        service.approved(r);
        assertThat(n.getStatus()).isEqualTo(NoteStatus.APPROVED);
        assertThat(n.getApprovedAt()).isNotNull();
        service.returned(r); // too late: already approved
        assertThat(n.getStatus()).isEqualTo(NoteStatus.APPROVED);
    }
}
