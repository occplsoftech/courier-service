package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InvoiceTaxTest {

    @Test
    void sameStateCustomerPaysCgstAndSgstAtHalfTheRateEach_sampleInvoice() {
        // The owner's sample 2026-27/DEC/104: taxable 27,330.00 at 18% in Maharashtra.
        InvoiceTax.Totals t = InvoiceTax.compute(new BigDecimal("27330.00"), BigDecimal.ZERO, new BigDecimal("18.00"), true);
        assertThat(t.cgst()).isEqualByComparingTo("2459.70");
        assertThat(t.sgst()).isEqualByComparingTo("2459.70");
        assertThat(t.igst()).isEqualByComparingTo("0.00");
        assertThat(t.gst()).isEqualByComparingTo("4919.40");
        assertThat(t.roundOff()).isEqualByComparingTo("-0.40");
        assertThat(t.grandTotal()).isEqualByComparingTo("32249.00");
    }

    @Test
    void otherStateCustomerPaysIgstAtTheFullRate() {
        InvoiceTax.Totals t = InvoiceTax.compute(new BigDecimal("27330.00"), BigDecimal.ZERO, new BigDecimal("18.00"), false);
        assertThat(t.igst()).isEqualByComparingTo("4919.40");
        assertThat(t.cgst()).isEqualByComparingTo("0");
        assertThat(t.sgst()).isEqualByComparingTo("0");
        assertThat(t.grandTotal()).isEqualByComparingTo("32249.00");
    }

    @Test
    void additionalChargesCarryNoGstAndHalfPaiseRoundUp() {
        InvoiceTax.Totals t = InvoiceTax.compute(new BigDecimal("1000.50"), new BigDecimal("200.00"), new BigDecimal("18"), true);
        // 9% of 1000.50 = 90.045 → 90.05 each; 1000.50 + 180.10 + 200 = 1380.60 → 1381
        assertThat(t.cgst()).isEqualByComparingTo("90.05");
        assertThat(t.gst()).isEqualByComparingTo("180.10");
        assertThat(t.grandTotal()).isEqualByComparingTo("1381.00");
        assertThat(t.roundOff()).isEqualByComparingTo("0.40");
    }

    @Test
    void numbersFollowTheFinancialYearAndTheInvoiceMonth() {
        assertThat(InvoiceTax.financialYear(LocalDate.of(2026, 12, 5))).isEqualTo("2026-27");
        assertThat(InvoiceTax.financialYear(LocalDate.of(2027, 3, 31))).isEqualTo("2026-27");
        assertThat(InvoiceTax.financialYear(LocalDate.of(2027, 4, 1))).isEqualTo("2027-28");
        assertThat(InvoiceTax.finalNumber("2026-27", LocalDate.of(2026, 12, 5), 104)).isEqualTo("2026-27/DEC/104");
        assertThat(InvoiceTax.finalNumber("2026-27", LocalDate.of(2026, 12, 5), 4)).isEqualTo("2026-27/DEC/004");
        assertThat(InvoiceTax.finalNumber("2026-27", LocalDate.of(2026, 12, 5), 1000)).isEqualTo("2026-27/DEC/1000");
        assertThat(InvoiceTax.parse("2026-27/DEC/004")).isEqualTo(InvoiceTax.parse("2026-27/DEC/4"));
        assertThat(InvoiceTax.proformaNumber("2026-27", 7)).isEqualTo("PF/2026-27/0007");
        assertThat(InvoiceTax.parse(" 2026-27/dec/105 ")).contains(new InvoiceTax.Series("2026-27", "DEC", 105));
        assertThat(InvoiceTax.parse("2026-28/DEC/105")).isEmpty();
        assertThat(InvoiceTax.parse("INV-105")).isEmpty();
        assertThat(InvoiceTax.parse("2026-27/DEC/0")).isEmpty();
    }

    @Test
    void stateCodeComesFromTheGstinElseTheStateName() {
        assertThat(InvoiceTax.stateCode("27AAGCH2403R1ZB", "Karnataka")).isEqualTo("27");
        assertThat(InvoiceTax.stateCode(null, "Karnataka")).isEqualTo("29");
        assertThat(InvoiceTax.stateCode("bad", "maharashtra ")).isEqualTo("27");
        assertThat(InvoiceTax.stateCode("", "Jammu & Kashmir")).isEqualTo("01");
        assertThat(InvoiceTax.stateCode(null, null)).isNull();
        assertThat(InvoiceTax.stateName("30")).isEqualTo("GOA");
    }

    @Test
    void invoiceTotalsTaxTheFreightOnceAndLeavePrepaidAndExpensesApart() {
        CustomerInvoice invoice = CustomerInvoice.builder().invoiceNumber("PF/2026-27/0001").build();
        // Booking 1: freight 1000 + booking GST 180 = 1180 net, plus an expense of 50 (amount 1230).
        CustomerInvoiceLine a = line("1230.00", "180.00", "50.00", false);
        // Booking 2: paid at the counter, 590 net (500 + 90 GST).
        CustomerInvoiceLine b = line("590.00", "90.00", "0.00", true);
        CustomerInvoiceGenerator.applyTotals(invoice, List.of(a, b),
                new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18.00"), "27", "29", "KARNATAKA"));
        assertThat(invoice.getTaxableAmount()).isEqualByComparingTo("1500.00");
        assertThat(invoice.getIgstAmount()).isEqualByComparingTo("270.00");
        assertThat(invoice.getCgstAmount()).isEqualByComparingTo("0");
        assertThat(invoice.getExpenseAmount()).isEqualByComparingTo("50.00");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("1820.00");
        assertThat(invoice.getPrepaidAmount()).isEqualByComparingTo("590.00");
        assertThat(invoice.getSupplyStateCode()).isEqualTo("29");
        assertThat(invoice.getShipmentsCount()).isEqualTo(2);
    }

    @Test
    void theGstOfTheBookingsIsTakenAsItIsAndOnlyBookingsWithoutGstAreTaxed() {
        CustomerInvoice invoice = CustomerInvoice.builder().invoiceNumber("PF/2026-27/0002").build();
        // 152 + 27.36 GST, rounded at booking to 180: the invoice asks for exactly 180, not 18% of 152.64 again.
        CustomerInvoiceGenerator.applyTotals(invoice, List.of(line("180.00", "27.36", "0.00", false)),
                new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18.00"), "27", "07", "DELHI"));
        assertThat(invoice.getIgstAmount()).isEqualByComparingTo("27.36");
        assertThat(invoice.getTaxableAmount()).isEqualByComparingTo("152.64");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("180.00");

        // With an older booking of 100 without GST: 18.00 is added for that one only.
        CustomerInvoiceGenerator.applyTotals(invoice, List.of(line("180.00", "27.36", "0.00", false), line("100.00", "0.00", "0.00", false)),
                new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18.00"), "27", "27", "MAHARASHTRA"));
        assertThat(invoice.getCgstAmount()).isEqualByComparingTo("22.68");
        assertThat(invoice.getSgstAmount()).isEqualByComparingTo("22.68");
        assertThat(invoice.getIgstAmount()).isEqualByComparingTo("0");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("298.00");
    }

    @Test
    void unknownCustomerStateIsTakenAsTheCompanysState() {
        assertThat(new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18"), "27", null, null).intraState()).isTrue();
        assertThat(new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18"), "27", "27", "MAHARASHTRA").intraState()).isTrue();
        assertThat(new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18"), "27", "30", "GOA").intraState()).isFalse();
    }

    private static CustomerInvoiceLine line(String amount, String gst, String expense, boolean prepaid) {
        return CustomerInvoiceLine.builder().shipmentNumber("S").quantity(1).actualWeight(new BigDecimal("1.000"))
                .amount(new BigDecimal(amount)).gstAmount(new BigDecimal(gst)).expenseAmount(new BigDecimal(expense))
                .prepaid(prepaid).build();
    }
}
