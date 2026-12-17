package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CustomerInvoiceGeneratorTest {

    @Test
    @DisplayName("a customer without a mobile matches no counter booking on the mobile")
    void blankMobileMatchesNothing() {
        assertThat(CustomerInvoiceGenerator.matchMobile(null)).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile("   ")).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile("null")).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile(" 9000000001 ")).isEqualTo("9000000001");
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
}
