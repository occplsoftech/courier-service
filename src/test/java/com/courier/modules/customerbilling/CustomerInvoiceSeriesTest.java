package com.courier.modules.customerbilling;

import com.courier.modules.customerbilling.application.BillingCycleService;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.modules.customerbilling.application.CustomerBillingServiceImpl;
import com.courier.modules.customerbilling.application.CustomerInvoiceGenerator;
import com.courier.modules.customerbilling.application.InvoiceEmailSender;
import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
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
import static org.mockito.Mockito.when;

/** Proforma → final invoice numbering: the FY series, the settings' starting number, and the checks on a chosen number. */
class CustomerInvoiceSeriesTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate DEC_5 = LocalDate.of(2026, 12, 5);

    private final CustomerInvoiceRepository invoices = mock(CustomerInvoiceRepository.class);
    private final CustomerInvoiceSettingsRepository settingsRepo = mock(CustomerInvoiceSettingsRepository.class);
    private final CustomerInvoiceGenerator generator = mock(CustomerInvoiceGenerator.class);
    private CustomerBillingServiceImpl service;
    private CustomerInvoice proforma;
    private CustomerInvoiceSettings settings;

    @BeforeEach
    void setUp() {
        service = new CustomerBillingServiceImpl(invoices, mock(CustomerInvoiceLineRepository.class),
                mock(CustomerInvoicePaymentRepository.class), generator, mock(BillingCycleService.class),
                mock(InvoiceEmailSender.class), mock(FileStoragePort.class), mock(AuditService.class), settingsRepo);
        proforma = CustomerInvoice.builder().customerId(UUID.randomUUID()).invoiceNumber("PF/2026-27/0003")
                .proformaNumber("PF/2026-27/0003").invoiceDate(DEC_5).totalAmount(new BigDecimal("100.00"))
                .prepaidAmount(BigDecimal.ZERO).build();
        settings = CustomerInvoiceSettings.builder().nextInvoiceNo(105).nextInvoiceFy("2026-27").build();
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
        when(invoices.maxSeriesNo(any(), eq("2026-27"))).thenReturn(103);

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
    void aHigherUsedNumberWinsOverTheSettings() {
        when(invoices.maxSeriesNo(any(), eq("2026-27"))).thenReturn(120);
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
        when(invoices.countSeries(any(), eq("2026-27"), eq(104))).thenReturn(1L);
        assertThatThrownBy(() -> service.updateProforma(proforma.getId(),
                new CustomerBillingService.ProformaEdit("2026-27/DEC/104", DEC_5, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already used");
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
        when(invoices.maxSeriesNo(any(), anyString())).thenReturn(104);
        assertThatThrownBy(() -> service.updateSettings(new CustomerBillingService.InvoiceSettingsView(104, null, 0,
                null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("105 or more");
        when(invoices.countSeries(any(), anyString(), anyInt())).thenReturn(0L);
    }
}
