package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerInvoiceGeneratorTest {

    private final EntityManager em = mock(EntityManager.class);
    private final Query query = mock(Query.class);
    private CustomerInvoiceGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new CustomerInvoiceGenerator(mock(CustomerInvoiceRepository.class),
                mock(CustomerInvoiceLineRepository.class), mock(AuditService.class),
                mock(CustomerInvoiceSettingsRepository.class));
        ReflectionTestUtils.setField(generator, "em", em);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        // First the customer (mobile = the shared placeholder, as Polytechnic's), then no unbilled rows.
        List<Object[]> customer = new java.util.ArrayList<>();
        customer.add(new Object[]{"9999999999", "BUSINESS", "ACTIVE", "WEEKLY"});
        when(query.getResultList()).thenReturn(customer, List.of());
        CompanyContext.setCompanyId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("bookings are billed only to the business customer chosen on them, never matched on the sender's mobile")
    void matchesOnlyTheCreditClient() {
        generator.unbilled(UUID.randomUUID(), LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 17));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(em, atLeastOnce()).createNativeQuery(sql.capture());
        String unbilled = sql.getAllValues().get(sql.getAllValues().size() - 1);
        assertThat(unbilled).contains("s.business_customer_id = :cid")
                .doesNotContain("sender_contact").doesNotContain("business_customer_id IS NULL");
        verify(query).setParameter(eq("cid"), any());
        verify(query, never()).setParameter(eq("mobile"), any());
    }
}
