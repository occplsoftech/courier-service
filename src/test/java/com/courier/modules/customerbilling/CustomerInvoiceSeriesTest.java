package com.courier.modules.customerbilling;

import com.courier.modules.customerbilling.application.BillingCycleService;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.modules.customerbilling.application.CustomerBillingServiceImpl;
import com.courier.modules.customerbilling.application.CustomerInvoiceGenerator;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.company.domain.CompanySettingsRepository;
import com.courier.modules.customerbilling.application.InvoiceEmailSender;
import com.courier.modules.customerbilling.application.InvoiceTax;
import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.EmailStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoicePaymentRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettings;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Proforma → final invoice numbering: the FY series, the settings' starting number, and the checks on a chosen number. */
class CustomerInvoiceSeriesTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);

    private final CustomerInvoiceRepository invoices = mock(CustomerInvoiceRepository.class);
    private final CustomerInvoiceSettingsRepository settingsRepo = mock(CustomerInvoiceSettingsRepository.class);
    private final CustomerInvoiceGenerator generator = mock(CustomerInvoiceGenerator.class);
    private final InvoiceEmailSender emailSender = mock(InvoiceEmailSender.class);
    private final CompanySettingsRepository companySettings = mock(CompanySettingsRepository.class);
    private CustomerBillingServiceImpl service;
    private CustomerInvoice proforma;
    private CustomerInvoiceSettings settings;

    @BeforeEach
    void setUp() {
        service = new CustomerBillingServiceImpl(invoices, mock(CustomerInvoiceLineRepository.class),
                mock(CustomerInvoicePaymentRepository.class), generator, mock(BillingCycleService.class),
                emailSender, mock(FileStoragePort.class), mock(AuditService.class), settingsRepo);
        ReflectionTestUtils.setField(service, "companySettings", companySettings);
        proforma = CustomerInvoice.builder().customerId(UUID.randomUUID()).invoiceNumber("PF/2026-27/0003")
                .proformaNumber("PF/2026-27/0003").invoiceDate(DEC_5).totalAmount(new BigDecimal("100.00"))
                .prepaidAmount(BigDecimal.ZERO).build();
        settings = CustomerInvoiceSettings.builder().nextInvoiceNo(105).nextInvoiceFy("2026-27").nextInvoiceMonth("DEC").build();
        EntityManager em = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "em", em);
        when(invoices.findByIdWithinCompany(any(), eq(COMPANY))).thenReturn(Optional.of(proforma));
        when(settingsRepo.findForCompany(COMPANY)).thenReturn(Optional.of(settings));
        when(generator.refresh(any())).thenAnswer(a -> a.getArgument(0));
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void createInvoiceTakesTheNextNumberFromTheSettingsAndMovesTheSeriesOn() {
        when(invoices.seriesNumbers(any(), eq("2026-27"), eq("DEC"))).thenReturn(List.of(102, 103));

        CustomerBillingService.InvoiceView v = service.approve(proforma.getId());

        assertThat(v.invoice().getInvoiceNumber()).isEqualTo("2026-27/DEC/105");
        assertThat(v.invoice().getSeriesNo()).isEqualTo(105);
        assertThat(v.invoice().getProformaNumber()).isEqualTo("PF/2026-27/0003");
        assertThat(v.invoice().getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(v.invoice().getFinalizedAt()).isNotNull();
        assertThat(settings.getNextInvoiceNo()).isEqualTo(106);
        verify(generator).refresh(proforma);
    }

    @Test
    void creatingAnInvoiceEmailsTheCustomerOnlyWhenTheCompanySwitchedItOn() {
        when(companySettings.findByCompanyId(COMPANY)).thenReturn(Optional.of(CompanySettings.builder().build()));
        assertThat(service.approve(proforma.getId()).invoice().getEmailStatus()).isEqualTo(EmailStatus.NOT_SENT);
        verifyNoInteractions(emailSender);

        // Sent by hand: works whatever the switch says (no address on file here).
        assertThat(service.resendEmail(proforma.getId()).invoice().getEmailStatus()).isEqualTo(EmailStatus.NO_EMAIL);
    }

    @Test
    void withTheSwitchOnCreatingAnInvoiceTriesTheEmail() {
        when(companySettings.findByCompanyId(COMPANY))
                .thenReturn(Optional.of(CompanySettings.builder().invoiceEmailEnabled(true).build()));
        assertThat(service.approve(proforma.getId()).invoice().getEmailStatus()).isEqualTo(EmailStatus.NO_EMAIL);
    }

    @Test
    void aHigherUsedNumberWinsOverTheSettings() {
        when(invoices.seriesNumbers(any(), eq("2026-27"), eq("DEC"))).thenReturn(List.of(119, 120));
        assertThat(service.approve(proforma.getId()).invoice().getInvoiceNumber()).isEqualTo("2026-27/DEC/121");
    }

    @Test
    void theNumberChosenOnEditIsUsedWhenTheFinalInvoiceIsCreated() {
        service.updateProforma(proforma.getId(), new CustomerBillingService.ProformaEdit("2026-27/dec/110", DEC_5,
                "PO-9", LocalDate.of(2026, 12, 1), "V-1", 15, "Dec bill"));
        assertThat(proforma.getPlannedInvoiceNumber()).isEqualTo("2026-27/DEC/110");
        assertThat(proforma.dueDate()).isEqualTo(DEC_5.plusDays(15));
        assertThat(proforma.getPoNumber()).isEqualTo("PO-9");

        assertThat(service.approve(proforma.getId()).invoice().getInvoiceNumber()).isEqualTo("2026-27/DEC/110");
        assertThat(proforma.getPlannedInvoiceNumber()).isNull();
        assertThat(settings.getNextInvoiceNo()).isEqualTo(111);
    }

    @Test
    void theIrnAndAckAreTypedOnTheProformaAndStayOnTheFinalInvoice() {
        String irn = "a5c12dca80e743321740b001fd70953e8738d109865d28ba4013750f2046f229";
        service.updateProforma(proforma.getId(), new CustomerBillingService.ProformaEdit(null, DEC_5, null, null, null, null, null,
                " " + irn.substring(0, 32) + "\n" + irn.substring(32) + " ", " 112010036563310 ", LocalDate.of(2026, 12, 5), " aaa.bb-b.c_c\n"));
        assertThat(proforma.getIrn()).isEqualTo(irn);

        CustomerInvoice done = service.approve(proforma.getId()).invoice();
        assertThat(done.getIrn()).isEqualTo(irn);
        assertThat(done.getAckNo()).isEqualTo("112010036563310");
        assertThat(done.getSignedQr()).isEqualTo("aaa.bb-b.c_c");
        assertThat(done.getAckDate()).isEqualTo(LocalDate.of(2026, 12, 5));
    }

    @Test
    void theIrnAndAckCanBeCleared() {
        proforma.setIrn("abc");
        proforma.setAckNo("1");
        proforma.setAckDate(DEC_5);
        proforma.setSignedQr("a.b.c");
        service.updateProforma(proforma.getId(), new CustomerBillingService.ProformaEdit(null, DEC_5, null, null, null, null, null,
                " ", "", null, " "));
        assertThat(proforma.getIrn()).isNull();
        assertThat(proforma.getAckNo()).isNull();
        assertThat(proforma.getAckDate()).isNull();
        assertThat(proforma.getSignedQr()).isNull();
    }

    @Test
    void theSignedQrIsThePortalsThreePartText() {
        var v = jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
        for (String ok : new String[]{null, "", " ", "aaa.bb-b.c_c", " a.b.c\n"}) {
            assertThat(v.validateValue(com.courier.modules.customerbilling.api.CustomerBillingDtos.ProformaRequest.class, "signedQr", ok)).isEmpty();
        }
        for (String bad : new String[]{"https://example.com/pay?x=1", "a.b", "a.b.c.d", "a.b." + "c".repeat(2900)}) {
            assertThat(v.validateValue(com.courier.modules.customerbilling.api.CustomerBillingDtos.ProformaRequest.class, "signedQr", bad)).isNotEmpty();
        }
    }

    @Test
    void anIrnIsAtMost64LettersAndNumbers() {
        var v = jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
        String irn = "a5c12dca80e743321740b001fd70953e8738d109865d28ba4013750f2046f229";
        for (String ok : new String[]{null, "", " ", irn, " " + irn + "\n"}) {
            assertThat(v.validateValue(com.courier.modules.customerbilling.api.CustomerBillingDtos.ProformaRequest.class, "irn", ok)).isEmpty();
        }
        for (String bad : new String[]{irn + "0", "IRN: 123"}) {
            assertThat(v.validateValue(com.courier.modules.customerbilling.api.CustomerBillingDtos.ProformaRequest.class, "irn", bad)).isNotEmpty();
        }
    }

    @Test
    void aChosenNumberMustMatchTheDateAndBeFree() {
        assertThatThrownBy(() -> service.updateProforma(proforma.getId(),
                new CustomerBillingService.ProformaEdit("2026-27/NOV/110", DEC_5, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("2026-27/DEC/110");
        assertThatThrownBy(() -> service.updateProforma(proforma.getId(),
                new CustomerBillingService.ProformaEdit("2025-26/DEC/110", DEC_5, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("2026-27");
        assertThatThrownBy(() -> service.updateProforma(proforma.getId(),
                new CustomerBillingService.ProformaEdit("INV-110", DEC_5, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("series format");
        when(invoices.countSeries(any(), eq("2026-27"), eq("DEC"), eq(104))).thenReturn(1L);
        assertThatThrownBy(() -> service.updateProforma(proforma.getId(),
                new CustomerBillingService.ProformaEdit("2026-27/DEC/104", DEC_5, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already used");
    }

    @Test
    void aCancelledInvoicesNumberIsTakenByTheNextInvoice() {
        settings.setNextInvoiceNo(1);
        assertThat(service.approve(proforma.getId()).invoice().getInvoiceNumber()).isEqualTo("2026-27/DEC/001");
        assertThat(settings.getNextInvoiceNo()).isEqualTo(2);

        CustomerInvoice cancelled = service.cancel(proforma.getId()).invoice();
        assertThat(cancelled.getInvoiceNumber()).isEqualTo("2026-27/DEC/001 (cancelled)");
        assertThat(cancelled.getSeriesNo()).isNull();
        assertThat(cancelled.getSeriesFy()).isNull();

        when(invoices.cancelledNumbers(any(), eq("2026-27/DEC/%"))).thenReturn(List.of("2026-27/DEC/001 (cancelled)"));
        assertThat(service.suggestFinalNumber(DEC_5)).isEqualTo("2026-27/DEC/001");
        CustomerInvoice next = CustomerInvoice.builder().customerId(UUID.randomUUID()).invoiceNumber("PF/2026-27/0004")
                .proformaNumber("PF/2026-27/0004").invoiceDate(DEC_5).totalAmount(new BigDecimal("50.00"))
                .prepaidAmount(BigDecimal.ZERO).build();
        when(invoices.findByIdWithinCompany(next.getId(), COMPANY)).thenReturn(Optional.of(next));
        assertThat(service.approve(next.getId()).invoice().getInvoiceNumber()).isEqualTo("2026-27/DEC/001");

        // The same number cancelled a second time is kept apart from the first.
        when(invoices.countNumber(any(), eq("2026-27/DEC/001 (cancelled)"))).thenReturn(1L);
        assertThat(service.cancel(next.getId()).invoice().getInvoiceNumber()).isEqualTo("2026-27/DEC/001 (cancelled 2)");
    }

    @Test
    void everyMonthStartsAgainAtOne() {
        // December ran up to 158; a January invoice is 2026-27/JAN/001, whatever December used.
        when(invoices.seriesNumbers(any(), eq("2026-27"), eq("DEC"))).thenReturn(List.of(157, 158));
        proforma.setInvoiceDate(LocalDate.of(2027, 1, 1));
        assertThat(service.suggestFinalNumber(LocalDate.of(2027, 1, 1))).isEqualTo("2026-27/JAN/001");
        assertThat(service.approve(proforma.getId()).invoice().getInvoiceNumber()).isEqualTo("2026-27/JAN/001");
        assertThat(proforma.getSeriesMonth()).isEqualTo("JAN");
        // December's settings number (105) does not carry into January.
        assertThat(settings.getNextInvoiceNo()).isEqualTo(105);
    }

    @Test
    void theSettingsNextNumberIsForTheCurrentMonth() {
        // January has used 001; December's 158 does not block setting 2 for January.
        when(invoices.maxSeriesNo(any(), eq(InvoiceTax.financialYear(LocalDate.now(java.time.ZoneOffset.UTC))),
                eq(InvoiceTax.month(LocalDate.now(java.time.ZoneOffset.UTC))))).thenReturn(1);
        var out = service.updateSettings(new CustomerBillingService.InvoiceSettingsView(2, null, 0,
                null, null, null, null, null, null, null, null, null));
        assertThat(settings.getNextInvoiceNo()).isEqualTo(2);
        assertThat(settings.getNextInvoiceMonth()).isEqualTo(InvoiceTax.month(LocalDate.now(java.time.ZoneOffset.UTC)));
        assertThat(out.nextInvoiceNumber()).endsWith("/002");
        assertThatThrownBy(() -> service.updateSettings(new CustomerBillingService.InvoiceSettingsView(1, null, 0,
                null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("2 or more");
    }

    @Test
    void aCancelledProformaKeepsItsNumber() {
        assertThat(service.cancel(proforma.getId()).invoice().getInvoiceNumber()).isEqualTo("PF/2026-27/0003");
    }

    @Test
    void theLowestCancelledNumberComesFirstButNumbersBelowAJumpStayUnused() {
        assertThat(InvoiceTax.nextNo(List.of(), List.of(), 1)).isEqualTo(1);
        assertThat(InvoiceTax.nextNo(List.of(1, 2, 3), List.of(), 4)).isEqualTo(4);
        assertThat(InvoiceTax.nextNo(List.of(1, 3, 5), List.of(2, 4), 6)).isEqualTo(2);
        assertThat(InvoiceTax.nextNo(List.of(1, 2, 3, 5), List.of(2, 4), 6)).isEqualTo(4);   // 2 was taken again
        assertThat(InvoiceTax.nextNo(List.of(), List.of(1), 105)).isEqualTo(105);
        assertThat(InvoiceTax.nextNo(List.of(105), List.of(1), 106)).isEqualTo(106);
        assertThat(InvoiceTax.nextNo(List.of(105), List.of(1, 106), 107)).isEqualTo(106);
        assertThat(InvoiceTax.releasedNo("2026-27/DEC/012 (cancelled 3)")).contains(12);
        assertThat(InvoiceTax.releasedNo("PF/2026-27/0003")).isEmpty();
    }

    @Test
    void aFinalInvoiceCannotBeEdited() {
        proforma.approve(null);
        assertThatThrownBy(() -> service.updateProforma(proforma.getId(),
                new CustomerBillingService.ProformaEdit(null, DEC_5, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("final invoice");
    }

    @Test
    void theSettingsNextNumberCannotGoBackOverUsedNumbers() {
        when(invoices.maxSeriesNo(any(), anyString(), anyString())).thenReturn(104);
        assertThatThrownBy(() -> service.updateSettings(new CustomerBillingService.InvoiceSettingsView(104, null, 0,
                null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("105 or more");
        when(invoices.countSeries(any(), anyString(), anyString(), anyInt())).thenReturn(0L);
    }
}
