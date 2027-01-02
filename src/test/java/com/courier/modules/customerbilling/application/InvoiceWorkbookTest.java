package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.application.CustomerBillingService.CustomerInfo;
import com.courier.modules.customerbilling.application.CustomerBillingService.InvoiceView;
import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoicePayment;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.customerbilling.domain.PaymentMethod;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class InvoiceWorkbookTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 5);

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    private static CustomerInvoice.CustomerInvoiceBuilder invoice() {
        return CustomerInvoice.builder().invoiceNumber("2026-27/DEC/105").proformaNumber("PF/2026-27/0181").invoiceDate(DAY)
                .periodFrom(LocalDate.of(2026, 11, 1)).periodTo(LocalDate.of(2026, 11, 30)).creditDays(30)
                .approvalStatus(ApprovalStatus.APPROVED).status(InvoiceStatus.PARTLY_PAID).shipmentsCount(2).totalQuantity(7)
                .totalWeight(n("43.500")).taxableAmount(n("1000.00")).gstPercent(n("18.00")).cgstAmount(n("90.00"))
                .sgstAmount(n("90.00")).igstAmount(n("0.00")).gstAmount(n("180.00")).expenseAmount(n("50.00")).roundOff(n("0.00"))
                .totalAmount(n("1230.00")).amountPaid(n("200.00")).supplyState("Maharashtra").supplyStateCode("27");
    }

    private static CustomerInvoiceLine.CustomerInvoiceLineBuilder line(String number) {
        return CustomerInvoiceLine.builder().shipmentNumber(number).bookingDate(DAY).consignee("=HYPERLINK(\"x\")")
                .destinationPincode("413512").destinationCity("HATTE GALLI, LATUR").mode("SURFACE").paymentMode("Credit")
                .gstAmount(n("0"));
    }

    private static InvoiceView view(CustomerInvoice i, List<CustomerInvoiceLine> lines, List<CustomerInvoicePayment> payments) {
        return new InvoiceView(i, n("1030.00"), new CustomerInfo(UUID.randomUUID(), "BC1", "Acme", "+919800000000", null,
                "27AAAAA0000A1Z5", "Pune", "Maharashtra"), lines, payments);
    }

    private static List<CustomerInvoiceLine> twoLines() {
        return List.of(
                line("278342").quantity(6).actualWeight(n("42.000")).freightCharge(n("800.00")).docketCharge(n("50.00"))
                        .fuelCharge(n("50.00")).taxableAmount(n("900.00")).expenseAmount(n("50.00")).expenseNote("Waiting")
                        .amount(n("950.00")).build(),
                line("INT1").quantity(1).actualWeight(n("1.500")).destinationPincode("SG").destinationCity("SINGAPORE, SINGAPORE")
                        .freightCharge(n("100.00")).taxableAmount(n("100.00")).amount(n("100.00")).build());
    }

    private static Map<String, Object> pairs(Sheet s) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Row r : s) {
            var v = r.getCell(1);
            out.putIfAbsent(r.getCell(0).getStringCellValue(),
                    v == null ? null : v.getCellType() == CellType.NUMERIC ? (Object) v.getNumericCellValue() : v.getStringCellValue());
        }
        return out;
    }

    private static int column(Sheet s, String header) {
        for (var c : s.getRow(0)) {
            if (c.getStringCellValue().equals(header)) {
                return c.getColumnIndex();
            }
        }
        throw new AssertionError("no column " + header);
    }

    @Test
    @DisplayName("An invoice's details, every shipment with its charges, and its payments are in one file")
    void wholeInvoice() throws IOException {
        var payment = CustomerInvoicePayment.builder().amount(n("200.00")).paidOn(DAY).method(PaymentMethod.BANK_TRANSFER).reference("00123").build();
        byte[] file = InvoiceWorkbook.of(view(invoice().build(), twoLines(), List.of(payment)));
        String keep = System.getProperty("invoice.sample");
        if (keep != null) {
            Files.write(Path.of(keep), file);
        }
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(3);
            Map<String, Object> head = pairs(wb.getSheet("Invoice"));
            assertThat(head).containsKey("TAX INVOICE").containsEntry("Invoice No.", "2026-27/DEC/105")
                    .containsEntry("Proforma No.", "PF/2026-27/0181").containsEntry("Payment Status", "Partly Paid")
                    .containsEntry("GSTIN", "27AAAAA0000A1Z5").containsEntry("Mobile", "+919800000000")
                    .containsEntry("Taxable Amount", 1000.0).containsEntry("CGST @ 9%", 90.0).containsEntry("SGST @ 9%", 90.0)
                    .containsEntry("IGST @ 18%", 0.0).containsEntry("Additional Charges (No GST)", 50.0)
                    .containsEntry("Grand Total", 1230.0).containsEntry("Received Since", 200.0).containsEntry("Balance Due", 1030.0);

            Sheet s = wb.getSheet("Shipments");
            assertThat(s.getLastRowNum()).isEqualTo(3);
            Row first = s.getRow(1);
            assertThat(first.getCell(1).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(DAY);
            assertThat(first.getCell(2).getStringCellValue()).isEqualTo("278342");
            assertThat(first.getCell(3).getCellType()).isEqualTo(CellType.STRING);
            assertThat(first.getCell(4).getStringCellValue()).isEqualTo("Latur");
            assertThat(first.getCell(column(s, "Docket")).getNumericCellValue()).isEqualTo(50);
            assertThat(first.getCell(column(s, "Additional Charges Note")).getStringCellValue()).isEqualTo("Waiting");
            assertThat(s.getRow(2).getCell(4).getStringCellValue()).isEqualTo("Singapore, Singapore");
            Row total = s.getRow(3);
            assertThat(total.getCell(column(s, "Packages")).getNumericCellValue()).isEqualTo(7);
            assertThat(total.getCell(column(s, "Weight (kg)")).getNumericCellValue()).isEqualTo(43.5);
            assertThat(total.getCell(column(s, "Taxable Amount")).getNumericCellValue()).isEqualTo(1000);
            assertThat(total.getCell(column(s, "Sub Total (Before GST)")).getNumericCellValue()).isEqualTo(1050);

            Sheet p = wb.getSheet("Payments");
            assertThat(p.getRow(1).getCell(1).getStringCellValue()).isEqualTo("Bank Transfer");
            assertThat(p.getRow(1).getCell(2).getStringCellValue()).isEqualTo("00123");
            assertThat(p.getRow(2).getCell(4).getNumericCellValue()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("A proforma raised before the GST split and the charge breakup still gives its amounts")
    void oldProforma() throws IOException {
        var i = invoice().approvalStatus(ApprovalStatus.PENDING_APPROVAL).status(InvoiceStatus.UNPAID).taxableAmount(null).gstPercent(null)
                .cgstAmount(null).sgstAmount(null).igstAmount(null).roundOff(null).gstAmount(n("18.00")).totalAmount(n("118.00")).build();
        var l = line("1").quantity(1).actualWeight(n("1")).gstAmount(n("18.00")).amount(n("118.00")).build();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(InvoiceWorkbook.of(view(i, List.of(l), List.of()))))) {
            assertThat(pairs(wb.getSheet("Invoice"))).containsKey("PROFORMA INVOICE").containsEntry("Taxable Amount", 100.0)
                    .containsEntry("GST (As Booked)", 18.0).containsEntry("Grand Total", 118.0);
            Sheet s = wb.getSheet("Shipments");
            assertThat(s.getRow(1).getCell(column(s, "Freight"))).isNull();
            assertThat(s.getRow(1).getCell(column(s, "Taxable Amount")).getNumericCellValue()).isEqualTo(100);
            assertThat(wb.getSheet("Payments").getRow(1).getCell(0).getStringCellValue()).isEqualTo("No payment recorded yet");
        }
    }

    @Test
    void fileNameHasNoSlash() {
        assertThat(InvoiceWorkbook.fileName(invoice().build())).isEqualTo("2026-27-DEC-105.xlsx");
    }
}
