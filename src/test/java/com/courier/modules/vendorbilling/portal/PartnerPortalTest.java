package com.courier.modules.vendorbilling.portal;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.User;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.LineDispute;
import com.courier.modules.vendorbilling.domain.LineDisputeRepository;
import com.courier.modules.vendorbilling.domain.PartnerInvoice;
import com.courier.modules.vendorbilling.domain.PartnerInvoiceRepository;
import com.courier.modules.vendorbilling.domain.PartnerStatement;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.modules.vendorbilling.statement.StatementService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PartnerPortalTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final byte[] PDF = "%PDF-1.4 invoice".getBytes();
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0};

    private final UserService users = mock(UserService.class);
    private final BranchService branches = mock(BranchService.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final PartnerStatementRepository statementRepo = mock(PartnerStatementRepository.class);
    private final StatementService statements = mock(StatementService.class);
    private final LineDisputeRepository disputes = mock(LineDisputeRepository.class);
    private final PartnerInvoiceRepository invoices = mock(PartnerInvoiceRepository.class);
    private final FileStoragePort storage = mock(FileStoragePort.class);
    private final Branch branch = mock(Branch.class);
    private PartnerPortalAccess access;
    private PartnerPortalService portal;
    private BillingPartner partner;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        access = new PartnerPortalAccess(users, branches, partners, statementRepo);
        portal = new PartnerPortalService(access, statements, statementRepo, disputes, invoices, storage);
        User u = mock(User.class);
        when(u.getBranchId()).thenReturn(BRANCH);
        when(users.getById(USER)).thenReturn(u);
        when(branches.getById(BRANCH)).thenReturn(branch);
        when(branch.getBranchType()).thenReturn(BranchType.PICKUP_DELIVERY_PARTNER);
        partner = new BillingPartner();
        partner.setId(UUID.randomUUID());
        partner.setCompanyId(COMPANY);
        partner.setName("Pune Express");
        partner.setVendorBranchId(BRANCH);
        when(partners.findByVendorBranch(COMPANY, BRANCH)).thenReturn(Optional.of(partner));
        when(disputes.save(any())).thenAnswer(i -> i.getArgument(0));
        when(invoices.save(any())).thenAnswer(i -> i.getArgument(0));
        when(storage.upload(any())).thenAnswer(i -> new FileStoragePort.StoredFile(
                "https://files/" + ((FileStoragePort.UploadRequest) i.getArgument(0)).filename(), "k"));
        signIn(Roles.BRANCH_MANAGER);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String... roles) {
        var u = new AuthenticatedUser(USER, COMPANY, "pm@test", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    private PartnerStatement statement(StatementStatus status, UUID partnerId) {
        PartnerStatement s = new PartnerStatement();
        s.setId(UUID.randomUUID());
        s.setCompanyId(COMPANY);
        s.setPartnerId(partnerId);
        s.setStatus(status);
        when(statementRepo.findWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    void onlyTheBranchManagerOfALinkedDeliveryPartnerIsAPartner() {
        assertThat(access.callerPartner()).contains(partner);

        signIn(Roles.OPERATOR);
        assertThat(access.callerPartner()).isEmpty();
        signIn(Roles.BRANCH_MANAGER, Roles.COMPANY_ADMIN);
        assertThat(access.callerPartner()).isEmpty();

        signIn(Roles.BRANCH_MANAGER);
        when(branch.getBranchType()).thenReturn(BranchType.BRANCH);
        assertThat(access.callerPartner()).isEmpty();
        assertThatThrownBy(access::requirePartner).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void aPartnerOwnsItsStatementsOnceSentButNeverADraftOrAnotherPartners() {
        assertThat(access.ownsStatement(statement(StatementStatus.SENT, partner.getId()).getId())).isTrue();
        assertThat(access.ownsStatement(statement(StatementStatus.PAID, partner.getId()).getId())).isTrue();
        assertThat(access.ownsStatement(statement(StatementStatus.DRAFT, partner.getId()).getId())).isFalse();
        assertThat(access.ownsStatement(statement(StatementStatus.SENT, UUID.randomUUID()).getId())).isFalse();
        assertThat(access.ownsStatement(UUID.randomUUID())).isFalse();
    }

    @Test
    void meCountsWhatWaitsForThePartner() {
        PartnerStatement sent = statement(StatementStatus.SENT, partner.getId());
        PartnerStatement acceptedGst = statement(StatementStatus.ACCEPTED, partner.getId());
        acceptedGst.setForwardGst(new BigDecimal("90.00"));
        PartnerStatement acceptedNoGst = statement(StatementStatus.ACCEPTED, partner.getId());
        PartnerStatement mismatch = statement(StatementStatus.INVOICE_RECEIVED, partner.getId());
        when(statementRepo.findSentToPartner(eq(COMPANY), eq(partner.getId()), any()))
                .thenReturn(new PageImpl<>(List.of(sent, acceptedGst, acceptedNoGst, mismatch)));
        var me = portal.me();
        assertThat(me.name()).isEqualTo("Pune Express");
        assertThat(me.toReview()).isEqualTo(1);
        assertThat(me.toInvoice()).isEqualTo(2);
    }

    @Test
    void aDisputeKeepsThePhotoAndIsMarkedAsThePartners() {
        UUID sid = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        when(statements.dispute(sid, lineId, "Delivered on the 2nd", new BigDecimal("40"))).thenReturn(new LineDispute());
        LineDispute d = portal.dispute(sid, lineId, "Delivered on the 2nd", new BigDecimal("40"), PNG);
        assertThat(d.isRaisedByPartner()).isTrue();
        assertThat(d.getEvidenceUrl()).startsWith("https://files/dispute-").endsWith(".png");

        when(statements.dispute(sid, lineId, "No photo", null)).thenReturn(new LineDispute());
        assertThat(portal.dispute(sid, lineId, "No photo", null, null).getEvidenceUrl()).isNull();
    }

    @Test
    void aBadFileIsRefusedBeforeAnythingChanges() {
        UUID sid = UUID.randomUUID();
        assertThatThrownBy(() -> portal.dispute(sid, UUID.randomUUID(), "x", null, "<html>".getBytes()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("PDF, JPEG or PNG");
        assertThatThrownBy(() -> portal.dispute(sid, UUID.randomUUID(), "x", new BigDecimal("-1"), null))
                .isInstanceOf(BusinessRuleException.class);
        byte[] big = new byte[PortalFiles.MAX_BYTES + 1];
        big[0] = '%'; big[1] = 'P'; big[2] = 'D'; big[3] = 'F'; big[4] = '-';
        assertThatThrownBy(() -> portal.invoice(sid, cmd(), big)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("5 MB");
        verify(statements, never()).dispute(any(), any(), any(), any());
        verify(statements, never()).recordInvoice(any(), any());
    }

    @Test
    void theInvoiceNeedsItsFileAndKeepsIt() {
        UUID sid = UUID.randomUUID();
        assertThatThrownBy(() -> portal.invoice(sid, cmd(), null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Attach the invoice");
        when(statements.recordInvoice(sid, cmd())).thenReturn(new PartnerInvoice());
        PartnerInvoice inv = portal.invoice(sid, cmd(), PDF);
        assertThat(inv.isSentByPartner()).isTrue();
        assertThat(inv.getFileUrl()).startsWith("https://files/invoice-").endsWith(".pdf");
    }

    @Test
    void fileLinksAreForAdminsAndTheOwningPartnerOnly() {
        PartnerStatement own = statement(StatementStatus.MATCHED, partner.getId());
        PartnerInvoice inv = new PartnerInvoice();
        inv.setFileUrl("https://files/invoice-1.pdf");
        when(invoices.findByStatement(eq(COMPANY), any())).thenReturn(Optional.of(inv));
        when(storage.presignGet(eq("https://files/invoice-1.pdf"), any())).thenReturn("https://signed");
        assertThat(portal.invoiceFileLink(own.getId())).isEqualTo("https://signed");

        PartnerStatement other = statement(StatementStatus.MATCHED, UUID.randomUUID());
        assertThatThrownBy(() -> portal.invoiceFileLink(other.getId())).isInstanceOf(ForbiddenException.class);
        signIn(Roles.COMPANY_ADMIN);
        assertThat(portal.invoiceFileLink(other.getId())).isEqualTo("https://signed");

        LineDispute d = new LineDispute();
        d.setPartnerId(UUID.randomUUID());
        d.setEvidenceUrl("https://files/dispute-1.png");
        UUID did = UUID.randomUUID();
        when(disputes.findWithinCompany(did, COMPANY)).thenReturn(Optional.of(d));
        when(storage.presignGet(eq("https://files/dispute-1.png"), any())).thenReturn("https://signed-photo");
        assertThat(portal.evidenceLink(did)).isEqualTo("https://signed-photo");
        signIn(Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> portal.evidenceLink(did)).isInstanceOf(ForbiddenException.class);
        d.setPartnerId(partner.getId());
        assertThat(portal.evidenceLink(did)).isEqualTo("https://signed-photo");
    }

    private static StatementService.InvoiceCmd cmd() {
        return new StatementService.InvoiceCmd("INV-7", LocalDate.of(2026, 12, 4), null, new BigDecimal("5000.00"), BigDecimal.ZERO);
    }
}
