package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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

    // ------------------------------------------------ Credit customer GST % (V274)

    /** A generator whose native queries answer {@code settingsRow} for the company settings and nothing else. */
    private static CustomerInvoiceGenerator generatorAnswering(List<Object> settingsRow, List<String> sqlSeen) {
        EntityManager em = mock(EntityManager.class);
        when(em.createNativeQuery(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            sqlSeen.add(sql);
            Query q = mock(Query.class);
            when(q.setParameter(anyString(), any())).thenReturn(q);
            when(q.getResultList()).thenReturn(sql.contains("company_settings_config") ? settingsRow : List.of());
            return q;
        });
        CustomerInvoiceGenerator generator = new CustomerInvoiceGenerator(null, null, null, null);
        ReflectionTestUtils.setField(generator, "em", em);
        return generator;
    }

    @Test
    @DisplayName("an invoice is taxed at the company's Credit customer GST %, not the booking (cash) GST %")
    void taxContextReadsCustomerGstPercentage() {
        List<String> sql = new ArrayList<>();
        CustomerInvoiceGenerator generator = generatorAnswering(List.of(new BigDecimal("12.00")), sql);

        var tax = generator.taxContext(UUID.randomUUID(), UUID.randomUUID());

        assertThat(tax.gstPercent()).isEqualByComparingTo("12.00");
        String settingsQuery = sql.stream().filter(s -> s.contains("company_settings_config")).findFirst().orElseThrow();
        assertThat(settingsQuery).contains("SELECT customer_gst_percentage ").doesNotContain(" gst_percentage");
    }

    @Test
    @DisplayName("no settings row: the invoice GST % defaults to 18")
    void taxContextDefaultsTo18() {
        CustomerInvoiceGenerator generator = generatorAnswering(List.of(), new ArrayList<>());

        assertThat(generator.taxContext(UUID.randomUUID(), UUID.randomUUID()).gstPercent()).isEqualByComparingTo("18.00");
    }

    @Test
    @DisplayName("bookings priced with no GST (cash GST % 0) get 18% on the invoice: CGST 9% + SGST 9% within the state")
    void cashGstZeroBookingsAreTaxedAt18OnTheInvoice() {
        CustomerInvoice invoice = CustomerInvoice.builder().invoiceNumber("PF/2026-27/0001").build();
        CustomerInvoiceLine line = CustomerInvoiceLine.builder().shipmentNumber("S").quantity(1)
                .actualWeight(new BigDecimal("1.000")).amount(new BigDecimal("1000.00"))
                .gstAmount(BigDecimal.ZERO).expenseAmount(BigDecimal.ZERO).prepaid(false).build();

        CustomerInvoiceGenerator.applyTotals(invoice, List.of(line),
                new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18.00"), "27", "27", "MAHARASHTRA"));

        assertThat(invoice.getTaxableAmount()).isEqualByComparingTo("1000.00");
        assertThat(invoice.getCgstAmount()).isEqualByComparingTo("90.00");
        assertThat(invoice.getSgstAmount()).isEqualByComparingTo("90.00");
        assertThat(invoice.getIgstAmount()).isEqualByComparingTo("0");
        assertThat(invoice.getGstAmount()).isEqualByComparingTo("180.00");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("1180.00");
    }

    @Test
    @DisplayName("a customer's own GST % replaces the company's, 0 included; without one the company's applies")
    void taxContextPrefersTheCustomersOwnRate() {
        for (String[] c : new String[][]{{"5.00", "5"}, {"0.00", "0"}, {null, "12"}}) {
            EntityManager em = mock(EntityManager.class);
            when(em.createNativeQuery(anyString())).thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                Query q = mock(Query.class);
                when(q.setParameter(anyString(), any())).thenReturn(q);
                List<?> rows = sql.contains("company_settings_config") ? List.of(new BigDecimal("12.00"))
                        : sql.contains("gst_percentage FROM customers")
                        ? List.<Object[]>of(new Object[]{"24AAAAA0000A1Z5", "Gujarat", c[0] == null ? null : new BigDecimal(c[0])})
                        : List.of();
                when(q.getResultList()).thenAnswer(x -> rows);
                return q;
            });
            CustomerInvoiceGenerator generator = new CustomerInvoiceGenerator(null, null, null, null);
            ReflectionTestUtils.setField(generator, "em", em);

            var tax = generator.taxContext(UUID.randomUUID(), UUID.randomUUID());

            assertThat(tax.gstPercent()).isEqualByComparingTo(c[1]);
            assertThat(tax.supplyStateCode()).isEqualTo("24");
        }
    }
}
