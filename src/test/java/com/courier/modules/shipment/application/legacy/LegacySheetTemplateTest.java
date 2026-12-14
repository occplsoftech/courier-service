package com.courier.modules.shipment.application.legacy;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LegacySheetTemplateTest {

    @Test
    void templateIsASheetTheImportReads_withEveryColumnAndUnderstoodValues() throws Exception {
        byte[] file = LegacySheet.template();

        List<LegacySheet.OldRow> rows = LegacySheet.read(new ByteArrayInputStream(file));

        assertThat(rows).hasSize(2);
        for (LegacySheet.OldRow r : rows) {
            assertThat(LegacyShipmentImportService.status(r.status())).as(r.status()).isNotNull();
            assertThat(LegacyShipmentImportService.paymentCode(r.paymentMethod())).as(r.paymentMethod()).isNotNull();
            assertThat(LegacySheet.date(r.invoiceDate())).isNotNull();
            assertThat(r.customerName()).isNotNull();
            assertThat(r.consigneeName()).isNotNull();
            assertThat(r.branch()).isNotNull();
        }
        assertThat(LegacyShipmentImportService.proof(rows.get(0).proof())).isNotNull();
        assertThat(LegacySheet.dateTime(rows.get(0).updationDate())).isNotNull();

        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file))) {
            List<String> header = new ArrayList<>();
            for (var c : wb.getSheetAt(0).getRow(0)) header.add(c.getStringCellValue());
            assertThat(header).containsExactlyElementsOf(LegacySheet.COLUMNS);
            assertThat(LegacySheet.COLUMNS).containsAll(LegacySheet.REQUIRED);
            assertThat(wb.getSheet("Columns")).isNotNull();
            List<String> understood = new ArrayList<>();
            for (Row r : wb.getSheet("Values understood")) understood.add(r.getCell(1).getStringCellValue());
            assertThat(understood).anyMatch(v -> v.contains("Pending for outscan"));
        }
    }
}
