package com.courier.modules.charge.application;

import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChargeSheetServiceTest {

    private final ChargeSheetService service = new ChargeSheetService();

    @Test
    void whatIsWrittenIsReadBack() throws Exception {
        List<List<String>> rows = List.of(List.of("Customer", "Alpha (C1)", ""), List.of("Service type", "Air", "Air"),
                List.of("Package type", "All package types", "Document"), List.of("AWB", "30/kg min 300", "5%"),
                List.of("COD slabs", "1-10000 2%", "=1+1"));
        assertThat(service.read(new ByteArrayInputStream(service.write(rows, List.of("Type 150 or 30/kg"))))).isEqualTo(rows);
    }

    @Test
    void cellsAreText() throws Exception {
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(service.write(List.of(List.of("AWB", "50", "")), null)))) {
            assertThat(wb.getSheetAt(0).getRow(0).getCell(2).getCellStyle().getDataFormatString()).isEqualTo("@");
        }
    }

    @Test
    void numbersTypedInExcelKeepTheirMeaning() throws Exception {
        try (var wb = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            Row r = wb.createSheet().createRow(0);
            r.createCell(0).setCellValue(150);
            r.createCell(1).setCellValue(0.07);
            CellStyle percent = wb.createCellStyle();
            percent.setDataFormat(wb.createDataFormat().getFormat("0%"));
            r.getCell(1).setCellStyle(percent);
            r.createCell(2).setCellValue(0.1 + 0.2);
            r.createCell(4).setCellValue(0);
            wb.write(out);
            assertThat(service.read(new ByteArrayInputStream(out.toByteArray())))
                    .containsExactly(List.of("150", "7%", "0.3", "", "0"));
        }
    }

    @Test
    void refusesOtherFilesAndHugeSheets() {
        assertThatThrownBy(() -> service.read(new ByteArrayInputStream("a,b".getBytes()))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining(".xlsx");
        assertThatThrownBy(() -> service.write(Collections.nCopies(ChargeSheetService.MAX_ROWS + 1, List.of("x")), null))
                .isInstanceOf(BusinessRuleException.class);
    }
}
