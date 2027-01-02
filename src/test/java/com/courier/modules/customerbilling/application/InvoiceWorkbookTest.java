package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.application.CustomerBillingService.CustomerInfo;
import com.courier.modules.customerbilling.application.CustomerBillingService.InvoiceView;
import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoicePayment;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.customerbilling.domain.PaymentMethod;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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
                .originCity("PUNE CITY").destinationPincode("413512").destinationCity("HATTE GALLI, LATUR").mode("SURFACE").paymentMode("Credit")
                .gstAmount(n("0"));
    }

    private static InvoiceView view(CustomerInvoice i, List<CustomerInvoiceLine> lines, List<CustomerInvoicePayment> payments) {
        return new InvoiceView(i, n("1030.00"), new CustomerInfo(UUID.randomUUID(), "BC1", "Acme", "+919800000000", null,
                "27AAAAA0000A1Z5", "Pune", "Maharashtra"), lines, payments);
    }

    private static List<CustomerInvoiceLine> twoLines() {
        return List.of(
                line("278342").quantity(6).actualWeight(n("42.000")).freightCharge(n("770.00")).docketCharge(n("50.00"))
                        .fuelCharge(n("50.00")).fovCharge(n("30.00")).taxableAmount(n("900.00")).expenseAmount(n("50.00")).expenseNote("Waiting")
                        .amount(n("950.00")).build(),
                line("INT1").quantity(1).actualWeight(n("1.500")).destinationPincode("SG").destinationCity("SINGAPORE, SINGAPORE")
                        .freightCharge(n("100.00")).taxableAmount(n("100.00")).amount(n("100.00")).build());
    }

    private static CustomerBillingService.Issuer issuer(String logo, String stamp) {
        return new CustomerBillingService.Issuer("Sample Logistics Pvt Ltd", "Shop 8, Pune - 411030", "27BBBBB0000B1Z5", "BBBBB0000B",
                "MAHARASHTRA", "27", "9000000000", "a@example.com", "www.example.com", "MSME1", "000111", "SAMP0000001", "Sample Bank",
                "Karve Nagar", "996812", "Courier and Logistics", List.of("Pay within 7 days.", "Interest @ 24% p.a."), stamp, logo);
    }

    private static InvoiceView branded(CustomerInvoice i, List<CustomerInvoiceLine> lines, String logo, String stamp) {
        InvoiceView v = view(i, lines, List.of());
        return new InvoiceView(v.invoice(), v.balance(), v.customer(), v.lines(), v.payments(), issuer(logo, stamp), null);
    }

    private static String png(int width, int height) throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static XSSFWorkbook open(InvoiceView v) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(InvoiceWorkbook.of(v)));
    }

    /** Every text on the sheet. */
    private static List<String> texts(Sheet s) {
        List<String> out = new ArrayList<>();
        for (Row r : s) {
            for (Cell c : r) {
                if (c.getCellType() == CellType.STRING && !c.getStringCellValue().isEmpty()) {
                    out.add(c.getStringCellValue());
                }
            }
        }
        return out;
    }

    /** The row whose cell in the column starts with the text. */
    private static Row row(Sheet s, int column, String starts) {
        for (Row r : s) {
            Cell c = r.getCell(column);
            if (c != null && c.getCellType() == CellType.STRING && c.getStringCellValue().startsWith(starts)) {
                return r;
            }
        }
        throw new AssertionError("no row " + starts);
    }

    private static List<String> cells(Row r) {
        List<String> out = new ArrayList<>();
        r.forEach(c -> out.add(c.getStringCellValue()));
        return out;
    }

    private static double charge(Sheet s, String label) {
        for (Cell c : row(s, 4, label)) {
            if (c.getCellType() == CellType.NUMERIC) {
                return c.getNumericCellValue();
            }
        }
        throw new AssertionError("no amount beside " + label);
    }

    @Test
    @DisplayName("One sheet in the bill format: the boxes, the summary of freight, a row per shipment and the totals")
    void wholeInvoice() throws IOException {
        try (XSSFWorkbook wb = open(branded(invoice().poNumber("PO-1").poDate(DAY).build(), twoLines(), png(254, 130), png(182, 182)))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(1);
            Sheet s = wb.getSheetAt(0);
            assertThat(texts(s)).contains("TAX INVOICE", "Invoice No. : 2026-27/DEC/105", "Invoice Date : 05-12-2026", "Due Date : 04-01-2027",
                    "Service Period : 01-11-2026 to 30-11-2026", "Customer A/C. : BC1", "PO Number : PO-1", "PO date : 05-12-2026",
                    "Place of Supply : Maharashtra", "Maharashtra", "BBBBB0000B",
                    "Customer Name & Address :\nAcme\nAddress : Pune\nGSTIN : 27AAAAA0000A1Z5",
                    "Bank Details :\nA/C No. : 000111\nIFSC : SAMP0000001\nBank : Sample Bank\nBranch : Karve Nagar",
                    "Rupees : One Thousand Two Hundred And Thirty Rupees Only",
                    "TERMS & CONDITIONS :\n1. Pay within 7 days.\n2. Interest @ 24% p.a.");

            assertThat(charge(s, "Total")).isEqualTo(870);
            assertThat(charge(s, "Fuel Surcharge")).isEqualTo(50);
            assertThat(charge(s, "Total AWB Charges")).isEqualTo(50);
            assertThat(charge(s, "FOV")).isEqualTo(30);
            assertThat(texts(s)).doesNotContain("ODA", "Packing", "Balance Due");
            assertThat(charge(s, "Sub Total (Taxable Amount)")).isEqualTo(1000);
            assertThat(charge(s, "CGST TAX - 9%")).isEqualTo(90);
            assertThat(charge(s, "SGST TAX - 9%")).isEqualTo(90);
            assertThat(charge(s, "IGST TAX - 18%")).isZero();
            assertThat(charge(s, "Total GST")).isEqualTo(180);
            assertThat(charge(s, "Additional Charges (No GST)")).isEqualTo(50);
            assertThat(charge(s, "Grand Total")).isEqualTo(1230);

            Row head = row(s, 0, "Sr. No.");
            Row first = s.getRow(head.getRowNum() + 1);
            assertThat(first.getCell(1).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(DAY);
            assertThat(first.getCell(2).getStringCellValue()).isEqualTo("278342");
            assertThat(first.getCell(3).getCellType()).isEqualTo(CellType.STRING);
            assertThat(first.getCell(4).getStringCellValue()).isEqualTo("Pune City");
            assertThat(first.getCell(5).getStringCellValue()).isEqualTo("Latur");
            // The printed bill's columns in its order, and the boxes; a charge that is zero on every row has no column.
            assertThat(cells(head)).containsExactly("Sr. No.", "Date", "Shipment No.", "Consignee", "From City", "Destination", "Weight (kg)", "Mode",
                    "No of Boxes", "Freight", "Docket", "Fuel Surcharge", "FOV", "Total", "Sub Total");
            assertThat(first.getCell(3).getStringCellValue()).isEqualTo("=HYPERLINK(\"x\")\n+ ₹50.00 (Waiting)");
            assertThat(first.getCell(7).getStringCellValue()).isEqualTo("Surface");
            assertThat(List.of(8, 9, 10, 11, 12, 13, 14)).extracting(c -> first.getCell(c).getNumericCellValue())
                    .containsExactly(6.0, 770.0, 50.0, 50.0, 30.0, 900.0, 950.0);
            assertThat(s.getRow(head.getRowNum() + 2).getCell(5).getStringCellValue()).isEqualTo("Singapore, Singapore");

            Row total = row(s, 0, "Total");
            assertThat(total.getRowNum()).isEqualTo(head.getRowNum() + 3);
            assertThat(total.getCell(14).getCellFormula()).isEqualTo("SUM(O" + (head.getRowNum() + 2) + ":O" + total.getRowNum() + ")");
            assertThat(List.of(6, 8, 9, 10, 11, 12, 13, 14)).extracting(c -> total.getCell(c).getNumericCellValue())
                    .containsExactly(43.5, 7.0, 870.0, 50.0, 50.0, 30.0, 1000.0, 1050.0);
        }
    }

    @Test
    @DisplayName("The logo and the stamp keep their proportions inside their boxes; a WebP or damaged logo gives the name instead")
    void pictures() throws IOException {
        for (int[] size : new int[][] {{254, 130}, {100, 900}, {900, 60}}) {
            try (XSSFWorkbook wb = open(branded(invoice().build(), twoLines(), png(size[0], size[1]), png(182, 182)))) {
                XSSFSheet s = wb.getSheetAt(0);
                var shapes = s.getDrawingPatriarch().getShapes();
                assertThat(shapes).hasSize(2);
                var logo = (XSSFClientAnchor) shapes.get(0).getAnchor();
                assertThat((int) logo.getCol2()).isLessThanOrEqualTo(2);
                assertThat(logo.getRow2()).isLessThanOrEqualTo(3);
                var stamp = (XSSFClientAnchor) shapes.get(1).getAnchor();
                int sign = row(s, 4, "RECEIVER'S SEAL").getRowNum();
                assertThat(stamp.getRow1()).isEqualTo(sign);
                assertThat(stamp.getRow2()).isEqualTo(sign);
                assertThat((int) stamp.getCol1()).isGreaterThanOrEqualTo(5);
            }
        }
        for (String bad : new String[] {null, "data:image/webp;base64,UklGRg==", "data:image/png;base64,AAAA", "data:image/png;base64,%%"}) {
            try (XSSFWorkbook wb = open(branded(invoice().build(), twoLines(), bad, null))) {
                assertThat(wb.getAllPictures()).isEmpty();
                assertThat(wb.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()).isEqualTo("Sample Logistics Pvt Ltd");
            }
        }
    }

    @Test
    @DisplayName("Receipts and the balance follow the grand total")
    void payments() throws IOException {
        var payment = CustomerInvoicePayment.builder().amount(n("200.00")).paidOn(DAY).method(PaymentMethod.BANK_TRANSFER).reference("00123").build();
        try (XSSFWorkbook wb = open(view(invoice().build(), twoLines(), List.of(payment)))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(charge(s, "Received 05-12-2026, Bank Transfer 00123")).isEqualTo(200);
            assertThat(charge(s, "Balance Due")).isEqualTo(1030);
            assertThat(row(s, 4, "Balance Due").getRowNum()).isGreaterThan(row(s, 4, "Grand Total").getRowNum());
        }
    }

    @Test
    @DisplayName("An e-invoice has its QR code, readable and with the signed text unchanged")
    void eInvoiceQr() throws Exception {
        String signed = "eyJhbGciOiJSUzI1NiJ9." + "aB3_-".repeat(180) + ".c2ln";
        try (XSSFWorkbook wb = open(view(invoice().signedQr(signed).build(), twoLines(), List.of()))) {
            assertThat(wb.getAllPictures()).hasSize(1);
            var image = javax.imageio.ImageIO.read(new ByteArrayInputStream(wb.getAllPictures().get(0).getData()));
            var bits = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                    new com.google.zxing.client.j2se.BufferedImageLuminanceSource(image)));
            assertThat(new com.google.zxing.qrcode.QRCodeReader().decode(bits).getText()).isEqualTo(signed);
        }
        try (XSSFWorkbook wb = open(view(invoice().signedQr("x".repeat(5000)).build(), twoLines(), List.of()))) {
            assertThat(wb.getAllPictures()).isEmpty();
        }
    }

    @Test
    @DisplayName("A proforma raised before the GST split and the charge breakup still gives its amounts")
    void oldProforma() throws IOException {
        var i = invoice().approvalStatus(ApprovalStatus.PENDING_APPROVAL).status(InvoiceStatus.UNPAID).taxableAmount(null).gstPercent(null)
                .cgstAmount(null).sgstAmount(null).igstAmount(null).roundOff(null).gstAmount(n("18.00")).totalAmount(n("118.00")).build();
        var l = line("1").quantity(1).actualWeight(n("1")).gstAmount(n("18.00")).amount(n("118.00")).build();
        try (XSSFWorkbook wb = open(view(i, List.of(l), List.of()))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(texts(s)).contains("PROFORMA INVOICE", "Proforma No. : 2026-27/DEC/105");
            assertThat(charge(s, "Total")).isEqualTo(100);
            assertThat(charge(s, "Sub Total")).isEqualTo(100);
            assertThat(charge(s, "GST (As Booked)")).isEqualTo(18);
            assertThat(charge(s, "Grand Total")).isEqualTo(118);
            assertThat(s.getRow(row(s, 0, "Sr. No.").getRowNum() + 1).getCell(9).getNumericCellValue()).isEqualTo(100);
            assertThat(cells(row(s, 0, "Sr. No."))).endsWith("No of Boxes", "Freight Charges", "Sub Total");
        }
    }

    @Test
    @DisplayName("A cancelled invoice has no shipments left: it says so and still opens")
    void cancelled() throws IOException {
        try (XSSFWorkbook wb = open(view(invoice().status(InvoiceStatus.CANCELLED).build(), List.of(), List.of()))) {
            assertThat(texts(wb.getSheetAt(0))).contains("TAX INVOICE (CANCELLED)");
            assertThat(row(wb.getSheetAt(0), 0, "Total").getCell(10).getNumericCellValue()).isZero();
        }
    }

    @Test
    @DisplayName("Mode reads as on the printed bill: Laptop + the service type for a laptop booking, short codes kept, blank when unknown")
    void mode() throws IOException {
        String[][] modes = {{"SURFACE", "Surface"}, {"LAPTOP-SURFACE", "Laptop + Surface"}, {"LAPTOP-AIR CARGO", "Laptop + Air Cargo"}, {"LAPTOP", "Laptop"}, {"AIR CARGO", "Air Cargo"}, {"PTP", "PTP"}, {null, ""}};
        List<CustomerInvoiceLine> lines = java.util.Arrays.stream(modes)
                .map(m -> line("1").mode(m[0]).quantity(1).actualWeight(n("1")).taxableAmount(n("10")).amount(n("10")).build()).toList();
        try (XSSFWorkbook wb = open(view(invoice().build(), lines, List.of()))) {
            Sheet s = wb.getSheetAt(0);
            int head = row(s, 0, "Sr. No.").getRowNum();
            for (int k = 0; k < modes.length; k++) {
                assertThat(s.getRow(head + 1 + k).getCell(7).getStringCellValue()).isEqualTo(modes[k][1]);
            }
        }
    }

    @Test
    @DisplayName("Amounts in words are those of the printed bill")
    void words() {
        Map.of("0", "Zero Rupees Only", "32249", "Thirty Two Thousand Two Hundred And Forty Nine Rupees Only",
                "471500", "Four Lakh Seventy One Thousand Five Hundred Rupees Only", "20000005", "Two Crore Five Rupees Only",
                "100.50", "One Hundred Rupees And Fifty Paise Only", "0.05", "Five Paise Only")
                .forEach((amount, words) -> assertThat(InvoiceWorkbook.AmountInWords.of(n(amount))).isEqualTo(words));
    }

    @Test
    void fileNameHasNoSlash() {
        assertThat(InvoiceWorkbook.fileName(invoice().build())).isEqualTo("2026-27-DEC-105.xlsx");
    }
}
