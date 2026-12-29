package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoicePaymentRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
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
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Billing only the shipments ticked on the Unbilled Shipments report. */
class BillChosenShipmentsTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DEC_29 = LocalDate.of(2026, 12, 29);

    private final EntityManager em = mock(EntityManager.class);
    private final Query query = mock(Query.class);

    @BeforeEach
    void setUp() {
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void billsExactlyTheChosenShipmentsOrNothing() {
        CustomerInvoiceGenerator g = mock(CustomerInvoiceGenerator.class);
        CustomerBillingServiceImpl service = new CustomerBillingServiceImpl(mock(CustomerInvoiceRepository.class),
                mock(CustomerInvoiceLineRepository.class), mock(CustomerInvoicePaymentRepository.class), g,
                mock(BillingCycleService.class), mock(InvoiceEmailSender.class), mock(FileStoragePort.class),
                mock(AuditService.class), mock(CustomerInvoiceSettingsRepository.class));
        ReflectionTestUtils.setField(service, "em", em);
        Set<UUID> chosen = Set.of(UUID.randomUUID(), UUID.randomUUID());
        CustomerInvoice invoice = CustomerInvoice.builder().customerId(CUSTOMER).invoiceNumber("PF/2026-27/0009").invoiceDate(DEC_29)
                .totalAmount(BigDecimal.TEN).prepaidAmount(BigDecimal.ZERO).shipmentsCount(2).build();
        when(g.generate(CUSTOMER, DEC_1, DEC_29, InvoiceSource.MANUAL, chosen, null)).thenReturn(Optional.of(invoice));

        assertThat(service.generate(CUSTOMER, DEC_1, DEC_29, chosen).invoice()).isSameAs(invoice);
        verify(g).generate(CUSTOMER, DEC_1, DEC_29, InvoiceSource.MANUAL, chosen, null);

        invoice.setShipmentsCount(1); // someone billed the other one meanwhile
        assertThatThrownBy(() -> service.generate(CUSTOMER, DEC_1, DEC_29, chosen))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("1 of the 2");
        assertThatThrownBy(() -> service.generate(CUSTOMER, DEC_1, DEC_29, Set.of()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at least one");
    }
}
