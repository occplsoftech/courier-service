package com.courier.modules.vendorbilling.report;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** A small Excel writer for the reports: one sheet per table, a bold header row, money as numbers with 2 decimals. */
final class ReportWorkbook implements AutoCloseable {

    private final SXSSFWorkbook wb = new SXSSFWorkbook(200);
    private final CellStyle bold;
    private final CellStyle money;

    ReportWorkbook() {
        bold = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        bold.setFont(f);
        money = wb.createCellStyle();
        money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
    }

    ReportWorkbook sheet(String name, List<String> headers, List<List<Object>> rows) {
        Sheet s = wb.createSheet(name);
        Row h = s.createRow(0);
        for (int c = 0; c < headers.size(); c++) {
            var cell = h.createCell(c);
            cell.setCellValue(headers.get(c));
            cell.setCellStyle(bold);
            s.setColumnWidth(c, Math.max(12, headers.get(c).length() + 4) * 256);
        }
        int r = 1;
        for (List<Object> row : rows) {
            Row x = s.createRow(r++);
            for (int c = 0; c < row.size(); c++) {
                Object v = row.get(c);
                if (v == null) continue;
                var cell = x.createCell(c);
                if (v instanceof BigDecimal b) {
                    cell.setCellValue(b.doubleValue());
                    cell.setCellStyle(money);
                } else if (v instanceof Number n) {
                    cell.setCellValue(n.doubleValue());
                } else if (v instanceof LocalDate d) {
                    cell.setCellValue(d.toString());
                } else {
                    String t = v.toString();
                    // A cell starting with = + - @ would run as a formula in a spreadsheet.
                    cell.setCellValue(!t.isEmpty() && "=+-@".indexOf(t.charAt(0)) >= 0 ? "'" + t : t);
                }
            }
        }
        s.createFreezePane(0, 1);
        return this;
    }

    byte[] bytes() {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The report could not be written.", e);
        }
    }

    @Override
    public void close() {
        wb.dispose();
        try {
            wb.close();
        } catch (IOException ignored) {
            // nothing to free beyond the temp files dispose() removed
        }
    }
}
