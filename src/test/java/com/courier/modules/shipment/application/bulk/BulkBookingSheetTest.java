package com.courier.modules.shipment.application.bulk;

import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BulkBookingSheetTest {

    @Test
    void templateReadsBackItsTwoExampleRows() throws Exception {
        List<BulkBookingSheet.SheetRow> rows = BulkBookingSheet.read(new ByteArrayInputStream(BulkBookingSheet.template()));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).row()).isEqualTo(2);
        assertThat(rows.get(0).fields()).containsEntry("Customer Code", "C0001").containsEntry("Weight (kg)", "5");
        assertThat(rows.get(1).fields()).containsEntry("Customer Code", null).containsEntry("Payment Mode", "PAID");
        assertThat(rows.get(0).fields().keySet()).containsExactlyElementsOf(BulkBookingSheet.HEADINGS);
    }

    @Test
    void columnsAreFoundByHeadingInAnyOrderAndBlankRowsSkipped() throws Exception {
        byte[] file = sheet(List.of("delivery pincode", "WEIGHT (KG)", "Receiver Name", "Service Type"),
                List.of("411001", "2.5", "Anil", "SURFACE"), List.of("", "", "", ""));
        List<BulkBookingSheet.SheetRow> rows = BulkBookingSheet.read(new ByteArrayInputStream(file));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).fields()).containsEntry("Delivery Pincode", "411001").containsEntry("Weight (kg)", "2.5")
                .containsEntry("Sender Name", null);
    }

    @Test
    void aSheetWithoutTheTemplateColumnsIsRefused() throws Exception {
        byte[] file = sheet(List.of("Name", "City"), List.of("A", "B"));
        assertThatThrownBy(() -> BulkBookingSheet.read(new ByteArrayInputStream(file)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not the bulk booking template");
    }

    @Test
    void editedFieldsAreNormalisedToTemplateOrder() {
        Map<String, String> f = BulkBookingSheet.normalise(Map.of("receiver name", " Anil ", "Unknown", "x", "AWB No", " "));
        assertThat(f.keySet()).containsExactlyElementsOf(BulkBookingSheet.HEADINGS);
        assertThat(f).containsEntry("Receiver Name", "Anil").containsEntry("Shipment No", null).doesNotContainKey("Unknown");
    }

    @Test
    void olderTemplatesAwbNoColumnFillsShipmentNo() {
        assertThat(BulkBookingSheet.normalise(Map.of("AWB No", "115451"))).containsEntry("Shipment No", "115451");
    }

    @Test
    void theReportsColumnNamesFillTheNewColumns() {
        assertThat(BulkBookingSheet.normalise(Map.of("Forwarding No", "100474274579", "Booking Branch", "HO PUNE",
                "booking date", "01-12-2026", "Delivery Person", "Bluedart", "3PL STATUS", "Delivered")))
                .containsEntry("Forwarding Number", "100474274579").containsEntry("Branch", "HO PUNE")
                .containsEntry("Booking Date", "01-12-2026").doesNotContainKeys("Delivery Person", "3PL STATUS");
    }

    @Test
    void anExcelDateIsReadDayFirstWhateverItsFormat() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("x");
            Row head = s.createRow(0);
            List<String> h = List.of("Booking Date", "Service Type", "Receiver Name", "Delivery Pincode", "Weight (kg)", "Forwarding Number");
            for (int i = 0; i < h.size(); i++) head.createCell(i).setCellValue(h.get(i));
            Row r = s.createRow(1);
            var us = wb.createCellStyle();
            us.setDataFormat(wb.createDataFormat().getFormat("m/d/yy"));
            r.createCell(0).setCellValue(java.time.LocalDate.of(2026, 12, 1));
            r.getCell(0).setCellStyle(us);
            r.createCell(5).setCellValue(100474274579d);
            wb.write(out);
            var f = BulkBookingSheet.read(new ByteArrayInputStream(out.toByteArray())).get(0).fields();
            assertThat(f).containsEntry("Booking Date", "01-12-2026").containsEntry("Forwarding Number", "100474274579");
        }
    }

    @Test
    void yesNoAndNumbers() {
        assertThat(BulkBookingService.yesNo("Y")).isTrue();
        assertThat(BulkBookingService.yesNo("no")).isFalse();
        assertThat(BulkBookingService.yesNo("50")).isNull();
        assertThat(BulkBookingService.decimalOrNull("₹1,250.50")).isEqualByComparingTo("1250.50");
        assertThat(BulkBookingService.decimalOrNull("abc")).isNull();
        assertThat(BulkBookingService.norm("To Pay")).isEqualTo(BulkBookingService.norm("TOPAY"));
    }

    @SafeVarargs
    private static byte[] sheet(List<String>... rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("x");
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r);
                for (int c = 0; c < rows[r].size(); c++) {
                    if (!rows[r].get(c).isEmpty()) row.createCell(c).setCellValue(rows[r].get(c));
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
