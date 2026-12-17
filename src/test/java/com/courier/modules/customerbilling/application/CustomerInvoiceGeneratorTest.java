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

    @Test
    @DisplayName("the placeholder mobile 9999999999 matches no counter booking")
    void placeholderMobileMatchesNothing() {
        assertThat(CustomerInvoiceGenerator.matchMobile(com.courier.modules.customer.domain.Customer.PLACEHOLDER_MOBILE)).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile(" 9999999999 ")).isEmpty();
    }

    /** A booking as the unbilled query's customer filter sees it. */
    private record Booking(UUID businessCustomerId, String senderContact) {
    }

    /**
     * Runs {@code unbilled} against a mocked database and returns the bookings the query's customer filter keeps, applying
     * the bound {@code :cid} / {@code :mobile} exactly as the SQL condition (asserted below) does.
     */
    private static List<Booking> pickedUp(String customerMobile, UUID customerId, List<Booking> bookings) {
        EntityManager em = mock(EntityManager.class);
        java.util.Map<String, Object> bound = new java.util.HashMap<>();
        List<String> unbilledSql = new ArrayList<>();
        when(em.createNativeQuery(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            Query q = mock(Query.class);
            boolean unbilledQuery = sql.contains("FROM shipments s");
            if (unbilledQuery) unbilledSql.add(sql);
            when(q.setParameter(anyString(), any())).thenAnswer(p -> {
                if (unbilledQuery) bound.put(p.getArgument(0), p.getArgument(1));
                return q;
            });
            when(q.getResultList()).thenReturn(sql.startsWith("SELECT mobile, customer_type")
                    ? java.util.Collections.singletonList((Object) new Object[]{customerMobile, "BUSINESS", "ACTIVE", "MONTHLY"}) : List.of());
            return q;
        });
        CustomerInvoiceGenerator generator = new CustomerInvoiceGenerator(null, null, null, null);
        ReflectionTestUtils.setField(generator, "em", em);
        com.courier.shared.company.CompanyContext.setCompanyId(UUID.randomUUID());
        try {
            generator.unbilled(customerId, null, java.time.LocalDate.of(2026, 12, 17));
        } finally {
            com.courier.shared.company.CompanyContext.clear();
        }
        assertThat(unbilledSql.get(0)).contains("(s.business_customer_id = :cid OR (s.business_customer_id IS NULL "
                + "AND :mobile <> '' ").contains("AND s.sender_contact = :mobile))");
        byte[] cid = (byte[]) bound.get("cid");
        String mobile = (String) bound.get("mobile");
        return bookings.stream().filter(b -> b.businessCustomerId() != null
                ? java.util.Arrays.equals(com.courier.shared.domain.TimeOrderedUuid.toBytes(b.businessCustomerId()), cid)
                : !mobile.isEmpty() && mobile.equals(b.senderContact())).toList();
    }

    @Test
    @DisplayName("a customer with the placeholder mobile collects only its own credit bookings, not walk-in counter bookings")
    void placeholderCustomerGetsNoCounterBookings() {
        UUID customer = UUID.randomUUID();
        Booking own = new Booking(customer, "9999999999");
        Booking walkIn = new Booking(null, "9999999999");
        Booking otherClient = new Booking(UUID.randomUUID(), "9999999999");

        assertThat(pickedUp("9999999999", customer, List.of(own, walkIn, otherClient))).containsExactly(own);
    }

    @Test
    @DisplayName("a customer with a real mobile still collects its no-client counter bookings, and always its credit bookings")
    void realMobileCustomerStillGetsItsCounterBookings() {
        UUID customer = UUID.randomUUID();
        Booking own = new Booking(customer, "9123456789");
        Booking counter = new Booking(null, "9000000001");
        Booking stranger = new Booking(null, "9123456789");
        Booking otherClient = new Booking(UUID.randomUUID(), "9000000001");

        assertThat(pickedUp("9000000001", customer, List.of(own, counter, stranger, otherClient)))
                .containsExactly(own, counter);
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
