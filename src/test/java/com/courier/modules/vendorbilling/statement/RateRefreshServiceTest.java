package com.courier.modules.vendorbilling.statement;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.costing.FixedChargeService;
import com.courier.modules.vendorbilling.domain.AdjustmentNoteRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBankRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.LineDisputeRepository;
import com.courier.modules.vendorbilling.domain.PartnerCollectionRepository;
import com.courier.modules.vendorbilling.domain.PartnerInvoiceRepository;
import com.courier.modules.vendorbilling.domain.PartnerPaymentRepository;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.PartnerStatement;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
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

class RateRefreshServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final YearMonth LAST = YearMonth.from(StatementService.today()).minusMonths(1);

    private final PartnerStatementRepository statements = mock(PartnerStatementRepository.class);
    private final CostLineRepository lines = mock(CostLineRepository.class);
    private final AdjustmentNoteRepository notes = mock(AdjustmentNoteRepository.class);
    private final LineDisputeRepository disputes = mock(LineDisputeRepository.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final CostLineService costLines = mock(CostLineService.class);
    private final PartnerCollectionRepository shares = mock(PartnerCollectionRepository.class);
    private final Map<UUID, PartnerStatement> saved = new HashMap<>();
    private final List<CostLine> pool = new ArrayList<>();
    private StatementService statementService;
    private RateRefreshService service;
    private BillingPartner partner;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        statementService = new StatementService(statements, lines, notes, disputes, mock(PartnerInvoiceRepository.class),
                mock(PartnerPaymentRepository.class), partners, mock(BillingPartnerBankRepository.class), mock(ApprovalService.class),
                costLines, mock(AdjustmentNoteService.class), mock(AuditService.class), new ObjectMapper(), shares,
                mock(FixedChargeService.class), mock(com.courier.modules.vendorbilling.portal.PartnerPortalAccess.class));
        service = new RateRefreshService(lines, costLines, statements, disputes, notes, statementService, mock(AuditService.class));
        partner = new BillingPartner();
        partner.setName("S T Logistics");
        partner.setCompanyId(COMPANY);
        partner.setCoLoaderId(UUID.randomUUID());
        partner.setPan("ABCPT1234F");
        partner.setConstitution(Constitution.INDIVIDUAL);
        when(partners.findWithinCompany(partner.getId(), COMPANY)).thenReturn(Optional.of(partner));
        when(statements.save(any())).thenAnswer(i -> {
            PartnerStatement s = i.getArgument(0);
            s.setCompanyId(COMPANY);
            saved.put(s.getId(), s);
            return s;
        });
        when(statements.findWithinCompany(any(), eq(COMPANY))).thenAnswer(i -> Optional.ofNullable(saved.get((UUID) i.getArgument(0))));
        when(statements.findForPeriod(any(), any(), anyString())).thenReturn(Optional.empty());
        when(statements.yearSoFar(any(), any(), any(), any())).thenReturn(List.<Object[]>of(new Object[] {new BigDecimal("200000"), new BigDecimal("200000")}));
        when(statements.findReceivables(any(), any(), any())).thenReturn(List.of());
        when(lines.partnersWithBillable(any(), any())).thenAnswer(i -> pool.stream().filter(l -> l.getStatementId() == null)
                .map(CostLine::getPartnerId).distinct().toList());
        when(lines.findBillable(any(), any(), any())).thenAnswer(i -> pool.stream()
                .filter(l -> l.getStatementId() == null && l.getStatus() == CostLineStatus.PRICED).toList());
        when(lines.findOnStatement(any(), any())).thenAnswer(i -> pool.stream().filter(l -> i.getArgument(1).equals(l.getStatementId())).toList());
        when(lines.findBySource(any(), any(), any())).thenAnswer(i -> pool.stream()
                .filter(l -> l.getSourceType() == i.getArgument(1) && l.getSourceId().equals(i.getArgument(2))).toList());
        when(lines.findToRefresh(any(), any(), any(), any())).thenAnswer(i -> List.copyOf(pool));
        when(notes.partnersWithBillable(any(), any())).thenReturn(List.of());
        when(notes.findBillable(any(), any(), any())).thenReturn(List.of());
        when(notes.findOnStatement(any(), any())).thenReturn(List.of());
        when(shares.findActiveForLines(any(), any())).thenReturn(List.of());
        when(costLines.backfill(any())).thenReturn(new CostLineService.Backfill(0, 0, 0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private CostLine line(String ref, String taxable) {
        CostLine l = new CostLine();
        l.setCompanyId(COMPANY);
        l.setPartnerId(partner.getId());
        l.setPartnerRole(PartnerRole.CO_LOADER);
        l.setLeg(Leg.LAST_MILE);
        l.setSourceType(CostSourceType.DELIVERY);
        l.setSourceId(UUID.randomUUID());
        l.setUnitId(l.getSourceId());
        l.setUnitRef(ref);
        l.setStatus(CostLineStatus.PRICED);
        l.setEventDate(LAST.atDay(5));
        l.setTaxable(new BigDecimal(taxable));
        l.setBilledKg(new BigDecimal("10"));
        l.setGstType(GstType.NONE);
        l.setGstRate(BigDecimal.ZERO);
        l.setGstAmount(BigDecimal.ZERO);
        pool.add(l);
        return l;
    }

    /** The source is priced again at {@code taxable} (with {@code kg}): the old line goes, a new one takes its place. */
    private void repricesTo(CostLine old, String taxable, String kg, CostLineStatus status) {
        when(costLines.reprice(eq(old.getSourceType()), eq(old.getSourceId()), any())).thenAnswer(i -> {
            pool.remove(old);
            CostLine n = new CostLine();
            n.setCompanyId(COMPANY);
            n.setPartnerId(old.getPartnerId());
            n.setPartnerRole(old.getPartnerRole());
            n.setLeg(old.getLeg());
            n.setSourceType(old.getSourceType());
            n.setSourceId(old.getSourceId());
            n.setUnitId(old.getUnitId());
            n.setUnitRef(old.getUnitRef());
            n.setStatus(status);
            n.setEventDate(old.getEventDate());
            n.setTaxable(status == CostLineStatus.UNPRICED ? null : new BigDecimal(taxable));
            n.setBilledKg(new BigDecimal(kg));
            n.setGstType(GstType.NONE);
            n.setGstRate(BigDecimal.ZERO);
            n.setGstAmount(BigDecimal.ZERO);
            pool.add(n);
            return Optional.of(List.of(n));
        });
    }

    private PartnerStatement draft() {
        StatementService.Generated g = statementService.generate(LAST, null);
        return saved.get(g.statementIds().get(0));
    }

    @Test
    void reweighedDeliveryIsPricedAgainAndItsDraftStatementFollows() {
        CostLine a = line("706705", "100.00");
        CostLine b = line("706706", "50.00");
        PartnerStatement s = draft();
        assertThat(s.getLinesTaxable()).isEqualByComparingTo("150");
        repricesTo(a, "180.00", "18", CostLineStatus.PRICED);
        repricesTo(b, "50.00", "10", CostLineStatus.PRICED);

        RateRefreshService.Result r = service.refreshStatement(s.getId());

        assertThat(r.handovers()).isEqualTo(2);
        assertThat(r.changed()).isEqualTo(1);
        assertThat(r.before()).isEqualByComparingTo("150");
        assertThat(r.after()).isEqualByComparingTo("230");
        assertThat(r.statements()).containsExactly(s.getStatementNo());
        assertThat(s.getLineCount()).isEqualTo(2);
        assertThat(s.getLinesTaxable()).isEqualByComparingTo("230");
        assertThat(s.getStatus()).isEqualTo(StatementStatus.DRAFT);
    }

    @Test
    void acceptedStatementIsNotTouched() {
        CostLine a = line("706705", "100.00");
        PartnerStatement s = draft();
        s.setStatus(StatementStatus.ACCEPTED);

        RateRefreshService.Result r = service.refresh(LAST.atDay(1), null, null);

        assertThat(r.locked()).isEqualTo(1);
        assertThat(r.handovers()).isZero();
        verify(costLines, never()).reprice(any(), any(), any());
        assertThat(a.getStatementId()).isEqualTo(s.getId());
        assertThatThrownBy(() -> service.refreshStatement(s.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("adjustment note");
    }

    @Test
    void disputedOrNotedLinesAreLeftAlone() {
        CostLine disputed = line("706705", "100.00");
        CostLine noted = line("706706", "50.00");
        when(disputes.existsForLine(COMPANY, disputed.getId())).thenReturn(true);
        when(notes.existsForLine(COMPANY, noted.getId())).thenReturn(true);

        RateRefreshService.Result r = service.refresh(LocalDate.now().minusDays(30), null, null);

        assertThat(r.locked()).isEqualTo(2);
        verify(costLines, never()).reprice(any(), any(), any());
    }

    @Test
    void workThatIsNoLongerThePartnersKeepsItsLine() {
        CostLine a = line("706705", "100.00");
        when(costLines.reprice(any(), any(), any())).thenReturn(Optional.empty());

        RateRefreshService.Result r = service.refresh(LocalDate.now().minusDays(30), null, null);

        assertThat(r.handovers()).isZero();
        assertThat(pool).containsExactly(a);
    }

    @Test
    void lineThatCanNoLongerBePricedLeavesTheStatement() {
        CostLine a = line("706705", "100.00");
        CostLine b = line("706706", "50.00");
        PartnerStatement s = draft();
        repricesTo(a, null, "10", CostLineStatus.UNPRICED);
        repricesTo(b, "50.00", "10", CostLineStatus.PRICED);

        RateRefreshService.Result r = service.refreshStatement(s.getId());

        assertThat(r.unpriced()).isEqualTo(1);
        assertThat(s.getLineCount()).isEqualTo(1);
        assertThat(s.getLinesTaxable()).isEqualByComparingTo("50");
        assertThat(pool.stream().filter(l -> l.getStatus() == CostLineStatus.UNPRICED).findFirst().orElseThrow().getStatementId()).isNull();
    }

    @Test
    void periodRefreshAlsoPricesNewWorkAndRejectsTooFarBack() {
        when(costLines.backfill(any())).thenReturn(new CostLineService.Backfill(3, 1, 4));
        assertThat(service.refresh(LocalDate.now().minusDays(10), null, null).newlyPriced()).isEqualTo(4);
        assertThatThrownBy(() -> service.refresh(LocalDate.now().minusDays(RateRefreshService.MAX_DAYS + 5), null, null))
                .isInstanceOf(BusinessRuleException.class);
    }
}
