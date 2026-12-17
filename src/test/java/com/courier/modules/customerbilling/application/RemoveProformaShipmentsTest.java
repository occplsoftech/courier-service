package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Taking shipments off a proforma: they leave the invoice (and become unbilled), the rest is re-totalled. */
class RemoveProformaShipmentsTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final CustomerInvoiceLineRepository lines = mock(CustomerInvoiceLineRepository.class);
    private CustomerInvoiceGenerator generator;
    private CustomerInvoice proforma;
    private CustomerInvoiceLine a, b, c;

    @BeforeEach
    void setUp() {
        generator = spy(new CustomerInvoiceGenerator(mock(CustomerInvoiceRepository.class), lines, mock(AuditService.class),
                mock(CustomerInvoiceSettingsRepository.class)));
        proforma = CustomerInvoice.builder().customerId(UUID.randomUUID()).invoiceNumber("PF/2026-27/0001")
                .invoiceDate(LocalDate.of(2026, 12, 15)).totalAmount(new BigDecimal("100")).prepaidAmount(BigDecimal.ZERO).build();
        a = line("4002025900101");
        b = line("4002025900102");
        c = line("4002025900103");
        when(lines.findByInvoice(COMPANY, proforma.getId())).thenReturn(List.of(a, b, c));
        doReturn(proforma).when(generator).refresh(any());
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void removesTheChosenShipmentsAndReTotalsTheRest() {
        List<String> removed = generator.removeLines(proforma, List.of(a.getId(), c.getId()));

        assertThat(removed).containsExactly("4002025900101", "4002025900103");
        assertThat(a.isDeleted()).isTrue();
        assertThat(c.isDeleted()).isTrue();
        assertThat(b.isDeleted()).isFalse();
        verify(generator).refresh(proforma);
    }

    @Test
    void keepsAtLeastOneShipment() {
        assertThatThrownBy(() -> generator.removeLines(proforma, List.of(a.getId(), b.getId(), c.getId())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("cancel the proforma");
        assertThat(a.isDeleted()).isFalse();
    }

    @Test
    void refusesALineFromAnotherInvoice() {
        assertThatThrownBy(() -> generator.removeLines(proforma, List.of(a.getId(), UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not on this proforma");
        assertThat(a.isDeleted()).isFalse();
    }

    @Test
    void aFinalInvoiceCannotBeChanged() {
        proforma.setApprovalStatus(ApprovalStatus.APPROVED);
        assertThatThrownBy(() -> generator.removeLines(proforma, List.of(a.getId())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("final invoice");
        verify(generator, never()).refresh(any());
    }

    private CustomerInvoiceLine line(String shipmentNumber) {
        return CustomerInvoiceLine.builder().shipmentId(UUID.randomUUID()).shipmentNumber(shipmentNumber).quantity(1)
                .actualWeight(BigDecimal.ONE).gstAmount(BigDecimal.ZERO).amount(new BigDecimal("100")).build();
    }
}
