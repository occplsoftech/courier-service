package com.courier.modules.vendorbilling.statement;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.domain.AdjustmentNote;
import com.courier.modules.vendorbilling.domain.AdjustmentNoteRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.costing.FixedChargeService;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.PartnerCollectionRepository;
import com.courier.modules.vendorbilling.domain.PartnerCollection;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.DisputeOutcome;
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
import com.courier.modules.vendorbilling.domain.PaymentMode;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatementServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final YearMonth LAST = YearMonth.from(StatementService.today()).minusMonths(1);

    private final PartnerStatementRepository statements = mock(PartnerStatementRepository.class);
    private final CostLineRepository lines = mock(CostLineRepository.class);
    private final AdjustmentNoteRepository notes = mock(AdjustmentNoteRepository.class);
    private final LineDisputeRepository disputes = mock(LineDisputeRepository.class);
    private final PartnerInvoiceRepository invoices = mock(PartnerInvoiceRepository.class);
    private final PartnerPaymentRepository payments = mock(PartnerPaymentRepository.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final BillingPartnerBankRepository banks = mock(BillingPartnerBankRepository.class);
    private final ApprovalService approvals = mock(ApprovalService.class);
    private final CostLineService costLines = mock(CostLineService.class);
    private final AdjustmentNoteService noteService = mock(AdjustmentNoteService.class);
    private final PartnerCollectionRepository shares = mock(PartnerCollectionRepository.class);
    private final FixedChargeService fixedCharges = mock(FixedChargeService.class);
    private final Map<UUID, PartnerStatement> saved = new HashMap<>();
    private final List<CostLine> pool = new ArrayList<>();
    private StatementService service;
    private BillingPartner partner;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new StatementService(statements, lines, notes, disputes, invoices, payments, partners, banks, approvals, costLines,
                noteService, mock(AuditService.class), new ObjectMapper(), shares, fixedCharges,
                mock(com.courier.modules.vendorbilling.portal.PartnerPortalAccess.class));
        partner = new BillingPartner();
        partner.setName("Pune Express");
        partner.setCompanyId(COMPANY);
        partner.setVendorBranchId(UUID.randomUUID());
        partner.setPan("ABCPE1234F");
        partner.setConstitution(Constitution.INDIVIDUAL);
        partner.setGstin("27ABCPE1234F1Z5");
        partner.setCreditDays(15);
        when(partners.findWithinCompany(partner.getId(), COMPANY)).thenReturn(Optional.of(partner));
        when(statements.save(any())).thenAnswer(i -> {
            PartnerStatement s = i.getArgument(0);
            s.setCompanyId(COMPANY);
            saved.put(s.getId(), s);
            return s;
        });
        when(statements.findWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> Optional.ofNullable(saved.get((UUID) i.getArgument(0))));
        when(statements.findForPeriod(any(), any(), anyString())).thenAnswer(i -> saved.values().stream()
                .filter(s -> s.getPartnerId().equals(i.getArgument(1)) && s.getPeriod().equals(i.getArgument(2))).findFirst());
        when(statements.yearSoFar(any(), any(), any(), any())).thenReturn(List.<Object[]>of(new Object[] {new BigDecimal("200000"), new BigDecimal("200000")}));
        when(statements.findReceivables(any(), any(), any())).thenReturn(List.of());
        when(lines.partnersWithBillable(any(), any())).thenAnswer(i -> pool.stream().filter(l -> l.getStatementId() == null)
                .map(CostLine::getPartnerId).distinct().toList());
        when(lines.findBillable(any(), any(), any())).thenAnswer(i -> pool.stream().filter(l -> l.getStatementId() == null).toList());
        when(lines.findOnStatement(any(), any())).thenAnswer(i -> pool.stream().filter(l -> i.getArgument(1).equals(l.getStatementId())).toList());
        when(lines.findWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> pool.stream().filter(l -> l.getId().equals(i.getArgument(0))).findFirst());
        when(notes.partnersWithBillable(any(), any())).thenReturn(List.of());
        when(shares.findActiveForLines(any(), any())).thenReturn(List.of());
        when(notes.findBillable(any(), any(), any())).thenReturn(List.of());
        when(notes.findOnStatement(any(), any())).thenReturn(List.of());
        when(disputes.save(any())).thenAnswer(i -> i.getArgument(0));
        when(invoices.findByStatement(any(), any())).thenReturn(Optional.empty());
        when(invoices.save(any())).thenAnswer(i -> i.getArgument(0));
        when(payments.save(any())).thenAnswer(i -> i.getArgument(0));
        when(approvals.raise(any(), any(), anyString())).thenReturn(new ApprovalRequest());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private CostLine line(String ref, String taxable, GstType gst, String rate) {
        CostLine l = new CostLine();
        l.setCompanyId(COMPANY);
        l.setPartnerId(partner.getId());
        l.setPartnerRole(PartnerRole.VENDOR);
        l.setLeg(Leg.LAST_MILE);
        l.setUnitRef(ref);
        l.setStatus(CostLineStatus.PRICED);
        l.setEventDate(LAST.atDay(5));
        l.setTaxable(new BigDecimal(taxable));
        l.setGstType(gst);
        l.setGstRate(new BigDecimal(rate));
        pool.add(l);
        return l;
    }

    private PartnerStatement generateOne() {
        StatementService.Generated g = service.generate(LAST, null);
        assertThat(g.created()).isEqualTo(1);
        return saved.get(g.statementIds().get(0));
    }

    @Test
    void buildsTheMonthFromPricedLinesWithGstTdsAndNet() {
        line("AWB1", "3000", GstType.FORWARD, "18");
        line("AWB2", "2100", GstType.FORWARD, "18");

        PartnerStatement s = generateOne();

        assertThat(s.getStatementNo()).isEqualTo("ST%02d%02d-0001".formatted(LAST.getYear() % 100, LAST.getMonthValue()));
        assertThat(s.getStatus()).isEqualTo(StatementStatus.DRAFT);
        assertThat(s.getLineCount()).isEqualTo(2);
        assertThat(s.getTaxable()).isEqualByComparingTo("5100");
        assertThat(s.getForwardGst()).isEqualByComparingTo("918");
        assertThat(s.getInvoiceValue()).isEqualByComparingTo("6018");
        assertThat(s.getTdsAmount()).isEqualByComparingTo("51");
        assertThat(s.getNet()).isEqualByComparingTo("5967");
        assertThat(pool).allSatisfy(l -> assertThat(l.getStatementId()).isEqualTo(s.getId()));
        verify(fixedCharges).generate(LAST, null);
    }

    @Test
    void collectionSharesAreEarnedLikeTheirLineAndCollectionsAreShownButNotDeducted() {
        CostLine l = line("AWB1", "3000", GstType.FORWARD, "18");
        PartnerCollection charge = share(l, CollectionComponent.TOPAY_CHARGE, "100", "50");
        PartnerCollection docket = share(l, CollectionComponent.DOCKET, "100", "50");
        PartnerCollection freight = share(l, CollectionComponent.TOPAY_FREIGHT, "1000", "0");
        when(shares.findActiveForLines(eq(COMPANY), any())).thenAnswer(i -> ((java.util.Collection<?>) i.getArgument(1)).contains(l.getId())
                ? List.of(freight, charge, docket) : List.of());

        PartnerStatement s = generateOne();

        assertThat(s.getLinesTaxable()).isEqualByComparingTo("3000");
        assertThat(s.getSharesTaxable()).isEqualByComparingTo("100");
        assertThat(s.getCollected()).isEqualByComparingTo("1200");
        assertThat(s.getTaxable()).isEqualByComparingTo("3100");
        assertThat(s.getForwardGst()).isEqualByComparingTo("558");
        assertThat(s.getTdsAmount()).isEqualByComparingTo("31");
        assertThat(s.getNet()).isEqualByComparingTo("3627");
    }

    private static PartnerCollection share(CostLine l, CollectionComponent c, String amount, String pct) {
        PartnerCollection p = new PartnerCollection();
        p.setCostLineId(l.getId());
        p.setComponent(c);
        p.setAmount(new BigDecimal(amount));
        p.setSharePct(new BigDecimal(pct));
        p.setShareAmount(new BigDecimal(amount).multiply(new BigDecimal(pct)).movePointLeft(2));
        p.setGstType(l.getGstType());
        p.setGstRate(l.getGstRate());
        return p;
    }

    @Test
    void generatingTwiceGivesTheSameStatement() {
        line("AWB1", "100", GstType.NONE, "0");
        PartnerStatement first = generateOne();
        line("AWB9", "50", GstType.NONE, "0"); // priced after the statement: waits for next month's

        StatementService.Generated again = service.generate(LAST, null);

        assertThat(again.created()).isZero();
        assertThat(again.existing()).isEqualTo(1);
        assertThat(again.statementIds()).containsExactly(first.getId());
        assertThat(first.getLineCount()).isEqualTo(1);
    }

    @Test
    void aMonthIsBilledOnlyOnceItIsOver() {
        assertThatThrownBy(() -> service.generate(YearMonth.from(StatementService.today()), null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("once it is over");
    }

    @Test
    void aReceivableFromAnEarlierMonthIsCarriedIn() {
        PartnerStatement old = new PartnerStatement();
        old.setPartnerId(partner.getId());
        old.setPeriod(LAST.minusMonths(1).toString());
        old.setStatus(StatementStatus.APPROVED);
        old.setNet(new BigDecimal("-450"));
        when(statements.findReceivables(any(), eq(partner.getId()), any())).thenReturn(List.of(old));
        line("AWB1", "300", GstType.NONE, "0");

        PartnerStatement s = generateOne();

        assertThat(s.getBroughtForward()).isEqualByComparingTo("-450");
        assertThat(s.getBroughtFromId()).isEqualTo(old.getId());
        assertThat(s.getNet()).isEqualByComparingTo("-153"); // 300 less 1% TDS less the 450 carried in
        assertThat(old.getStatus()).isEqualTo(StatementStatus.CARRIED);
    }

    @Test
    void aDisputedLineLeavesTheStatementAndTheRestGoesOn() {
        CostLine a = line("AWB1", "3000", GstType.NONE, "0");
        CostLine b = line("AWB2", "2000", GstType.NONE, "0");
        PartnerStatement s = generateOne();
        service.send(s.getId());

        LineDispute d = service.dispute(s.getId(), b.getId(), "Weighed 8 kg, not 12", new BigDecimal("1500"));

        assertThat(d.getStatus()).isEqualTo(DisputeStatus.OPEN);
        assertThat(d.getOpenLineId()).isEqualTo(b.getId());
        assertThat(b.getStatementId()).isNull();
        assertThat(a.getStatementId()).isEqualTo(s.getId());
        assertThat(s.getLineCount()).isEqualTo(1);
        assertThat(s.getTaxable()).isEqualByComparingTo("3000");
        service.accept(s.getId());
        assertThat(s.getStatus()).isEqualTo(StatementStatus.ACCEPTED);
    }

    @Test
    void theInvoiceMustMatchWithinOneRupeeAndCarryThePartnersGstin() {
        line("AWB1", "5100", GstType.FORWARD, "18");
        PartnerStatement s = generateOne();
        service.send(s.getId());
        service.accept(s.getId());

        PartnerInvoice bad = service.recordInvoice(s.getId(), new StatementService.InvoiceCmd("INV-7", LAST.atEndOfMonth(),
                "27AAAAA0000A1Z5", new BigDecimal("5102"), new BigDecimal("918")));
        assertThat(bad.isMatched()).isFalse();
        assertThat(bad.getMismatch()).contains("Taxable value ₹5,102.00 differs from the statement's ₹5,100.00 by ₹2.00.")
                .contains("Invoice GSTIN 27AAAAA0000A1Z5 is not the partner's 27ABCPE1234F1Z5.");
        assertThat(s.getStatus()).isEqualTo(StatementStatus.INVOICE_RECEIVED);
        assertThatThrownBy(() -> service.submit(s.getId())).hasMessageContaining("matching GST invoice");

        when(invoices.findByStatement(COMPANY, s.getId())).thenReturn(Optional.of(bad));
        PartnerInvoice good = service.recordInvoice(s.getId(), new StatementService.InvoiceCmd("INV-7", LAST.atEndOfMonth(),
                "27abcpe1234f1z5", new BigDecimal("5100.60"), new BigDecimal("918.10")));
        assertThat(good.isMatched()).isTrue();
        assertThat(s.getStatus()).isEqualTo(StatementStatus.MATCHED);
    }

    @Test
    void withoutForwardGstNoInvoiceIsNeededAndApprovalMakesItPayable() {
        line("AWB1", "40000", GstType.RCM, "5");
        PartnerStatement s = generateOne();
        assertThat(s.getRcmGst()).isEqualByComparingTo("2000");
        assertThat(s.getInvoiceValue()).isEqualByComparingTo("40000"); // RCM GST never paid to the partner
        service.send(s.getId());
        service.accept(s.getId());

        service.submit(s.getId());
        verify(approvals).raise(eq(ApprovalSubjectType.STATEMENT), eq(s.getId()), anyString());
        assertThat(s.getStatus()).isEqualTo(StatementStatus.PENDING_APPROVAL);

        ApprovalRequest r = new ApprovalRequest();
        r.setSubjectId(s.getId());
        r.setCompanyId(COMPANY);
        service.approved(r);
        assertThat(s.getStatus()).isEqualTo(StatementStatus.APPROVED);
        assertThat(s.getDueDate()).isEqualTo(StatementService.today().plusDays(15));
    }

    @Test
    void aRejectedStatementGoesBackToAccepted() {
        line("AWB1", "100", GstType.NONE, "0");
        PartnerStatement s = generateOne();
        s.setStatus(StatementStatus.PENDING_APPROVAL);
        ApprovalRequest r = new ApprovalRequest();
        r.setSubjectId(s.getId());
        r.setCompanyId(COMPANY);
        service.returned(r);
        assertThat(s.getStatus()).isEqualTo(StatementStatus.ACCEPTED);
    }

    @Test
    void paymentIsTheExactNetToTheApprovedAccount() {
        line("AWB1", "1000", GstType.NONE, "0");
        PartnerStatement s = generateOne();
        s.setStatus(StatementStatus.APPROVED);
        StatementService.PaymentCmd wrong = new StatementService.PaymentCmd(new BigDecimal("1000"), StatementService.today(),
                PaymentMode.NEFT, "UTR1", null);
        assertThatThrownBy(() -> service.pay(s.getId(), wrong)).hasMessageContaining("exactly");
        StatementService.PaymentCmd ok = new StatementService.PaymentCmd(new BigDecimal("990"), StatementService.today(),
                PaymentMode.NEFT, "UTR1", null);
        when(banks.findByStatus(COMPANY, partner.getId(), PartnerBankStatus.ACTIVE)).thenReturn(List.of());
        assertThatThrownBy(() -> service.pay(s.getId(), ok)).hasMessageContaining("no approved bank account");

        BillingPartnerBank bank = new BillingPartnerBank();
        when(banks.findByStatus(COMPANY, partner.getId(), PartnerBankStatus.ACTIVE)).thenReturn(List.of(bank));
        PartnerPayment p = service.pay(s.getId(), ok);
        assertThat(p.getBankId()).isEqualTo(bank.getId());
        assertThat(s.getStatus()).isEqualTo(StatementStatus.PAID);
        assertThat(s.getClosedAt()).isNotNull();
    }

    @Test
    void aReceivableIsSettledByAReceipt() {
        line("AWB1", "100", GstType.NONE, "0");
        PartnerStatement s = generateOne();
        s.setNet(new BigDecimal("-250"));
        s.setStatus(StatementStatus.APPROVED);
        assertThatThrownBy(() -> service.pay(s.getId(), new StatementService.PaymentCmd(new BigDecimal("250"), StatementService.today(),
                PaymentMode.CASH, null, null))).hasMessageContaining("record a receipt");
        service.receive(s.getId(), new StatementService.PaymentCmd(new BigDecimal("250"), StatementService.today(), PaymentMode.CASH, null, null));
        assertThat(s.getStatus()).isEqualTo(StatementStatus.SETTLED);
    }

    @Test
    void resolvingADispute() {
        CostLine l = line("AWB2", "2000", GstType.NONE, "0");
        LineDispute d = new LineDispute();
        d.setCompanyId(COMPANY);
        d.setCostLineId(l.getId());
        d.setPartnerId(partner.getId());
        d.setOpenLineId(l.getId());
        when(disputes.findWithinCompany(d.getId(), COMPANY)).thenReturn(Optional.of(d));
        AdjustmentNote n = new AdjustmentNote();
        when(noteService.raiseForDispute(eq(d), eq(l), eq(NoteType.DEBIT), any(), anyString())).thenReturn(n);

        service.resolve(d.getId(), new StatementService.ResolveCmd(DisputeOutcome.NOTE, "Reweighed: 8 kg", NoteType.DEBIT, new BigDecimal("500")));

        assertThat(d.getStatus()).isEqualTo(DisputeStatus.RESOLVED);
        assertThat(d.getOpenLineId()).isNull();
        assertThat(d.getNoteId()).isEqualTo(n.getId());
        verify(costLines, never()).reverse(any(), anyString());
        assertThatThrownBy(() -> service.resolve(d.getId(), new StatementService.ResolveCmd(DisputeOutcome.OURS_STANDS, "x", null, null)))
                .hasMessageContaining("already resolved");
    }

    @Test
    void aWithdrawnDisputeReversesTheLine() {
        CostLine l = line("AWB2", "2000", GstType.NONE, "0");
        LineDispute d = new LineDispute();
        d.setCompanyId(COMPANY);
        d.setCostLineId(l.getId());
        d.setOpenLineId(l.getId());
        when(disputes.findWithinCompany(d.getId(), COMPANY)).thenReturn(Optional.of(d));
        service.resolve(d.getId(), new StatementService.ResolveCmd(DisputeOutcome.WITHDRAWN, "Delivered by our own rider", null, null));
        verify(costLines).reverse(l, "Withdrawn after dispute: Delivered by our own rider");
    }

    @Test
    void withdrawingADraftFreesItsLinesAndRestoresACarriedReceivable() {
        PartnerStatement old = new PartnerStatement();
        old.setStatus(StatementStatus.APPROVED);
        old.setNet(new BigDecimal("-100"));
        old.setPartnerId(partner.getId());
        old.setPeriod(LAST.minusMonths(1).toString());
        saved.put(old.getId(), old);
        when(statements.findReceivables(any(), eq(partner.getId()), any())).thenReturn(List.of(old));
        CostLine l = line("AWB1", "300", GstType.NONE, "0");
        PartnerStatement s = generateOne();
        assertThat(old.getStatus()).isEqualTo(StatementStatus.CARRIED);

        service.withdraw(s.getId());

        assertThat(l.getStatementId()).isNull();
        assertThat(old.getStatus()).isEqualTo(StatementStatus.APPROVED);
        verify(statements).delete(s);
    }

    @Test
    void approvedNotesAreBilledWithTheirSign() {
        line("AWB1", "1000", GstType.FORWARD, "18");
        AdjustmentNote debit = new AdjustmentNote();
        debit.setNoteType(NoteType.DEBIT);
        debit.setAmount(new BigDecimal("200"));
        debit.setGstType(GstType.FORWARD);
        debit.setGstRate(new BigDecimal("18"));
        debit.setStatus(NoteStatus.APPROVED);
        when(notes.findBillable(any(), eq(partner.getId()), any())).thenReturn(List.of(debit));

        PartnerStatement s = generateOne();

        assertThat(debit.getStatementId()).isEqualTo(s.getId());
        assertThat(s.getNotesTaxable()).isEqualByComparingTo("-200");
        assertThat(s.getTaxable()).isEqualByComparingTo("800");
        assertThat(s.getForwardGst()).isEqualByComparingTo("144");
    }

    @Test
    void financialYearStartsInApril() {
        assertThat(StatementService.financialYearStart(LocalDate.of(2027, 3, 31))).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(StatementService.financialYearStart(LocalDate.of(2026, 4, 1))).isEqualTo(LocalDate.of(2026, 4, 1));
    }
}
