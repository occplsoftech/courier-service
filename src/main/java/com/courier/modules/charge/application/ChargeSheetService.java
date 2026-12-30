package com.courier.modules.charge.application;

import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import org.apache.poi.EmptyFileException;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The customer charge sheet (service types across the top, V306) as an Excel file and back, as plain cell text. The screen
 * owns the layout and what "30/kg min 300" means, so both ways only move text.
 */
@Service
public class ChargeSheetService {

    static final int MAX_ROWS = 200;
    static final int MAX_COLUMNS = 1000;
    private static final int MAX_TEXT = 500;
    /** The customer, the service types and the package types. */
    private static final int HEADINGS = 3;
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    /** Every cell is formatted as text, so Excel does not turn a typed "5%" into 0.05 or "1-10" into a date. */
    @PreAuthorize(ADMIN)
    public byte[] write(List<List<String>> rows, List<String> notes) {
        if (rows == null || rows.isEmpty() || rows.size() > MAX_ROWS
                || rows.stream().anyMatch(r -> r == null || r.size() > MAX_COLUMNS)) {
            throw new BusinessRuleException("There is no sheet to download, or it is too big.");
        }
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            short text = wb.createDataFormat().getFormat("@");
            CellStyle plain = wb.createCellStyle();
            plain.setDataFormat(text);
            CellStyle head = wb.createCellStyle();
            head.setDataFormat(text);
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            Sheet sheet = wb.createSheet("Charges");
            int width = rows.stream().mapToInt(List::size).max().orElse(0);
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r);
                for (int c = 0; c < width; c++) {
                    String v = c < rows.get(r).size() ? rows.get(r).get(c) : null;
                    Cell cell = row.createCell(c);
                    cell.setCellStyle(r < HEADINGS || c == 0 ? head : plain);
                    if (v != null && !v.isBlank()) {
                        cell.setCellValue(v.length() > MAX_TEXT ? v.substring(0, MAX_TEXT) : v);
                    }
                }
            }
            for (int c = 0; c < width; c++) {
                sheet.setColumnWidth(c, (c == 0 ? 24 : 18) * 256);
                sheet.setDefaultColumnStyle(c, plain);
            }
            sheet.createFreezePane(1, HEADINGS);
            if (notes != null && !notes.isEmpty()) {
                Sheet help = wb.createSheet("How to fill");
                help.setColumnWidth(0, 110 * 256);
                for (int i = 0; i < Math.min(notes.size(), MAX_ROWS); i++) {
                    help.createRow(i).createCell(0).setCellValue(notes.get(i));
                }
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The first sheet's cell text, row by row; an empty cell is "". */
    @PreAuthorize(ADMIN)
    public List<List<String>> read(InputStream in) {
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            if (sheet.getLastRowNum() >= MAX_ROWS) {
                throw new BusinessRuleException("At most %d rows in a charge sheet.".formatted(MAX_ROWS));
            }
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            List<List<String>> out = new ArrayList<>();
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                List<String> cells = new ArrayList<>();
                int width = row == null ? 0 : row.getLastCellNum();
                if (width > MAX_COLUMNS) {
                    throw new BusinessRuleException("At most %d columns in a charge sheet.".formatted(MAX_COLUMNS));
                }
                for (int c = 0; c < width; c++) {
                    cells.add(text(row.getCell(c), fmt));
                }
                out.add(cells);
            }
            return out;
        } catch (IOException | EmptyFileException | NotOfficeXmlFileException | EncryptedDocumentException e) {
            // POI answers a plain IOException for any other kind of file.
            throw new BusinessRuleException("Upload the charge sheet as an Excel (.xlsx) file.");
        }
    }

    private static String text(Cell c, DataFormatter fmt) {
        if (c == null) {
            return "";
        }
        CellType type = c.getCellType() == CellType.FORMULA ? c.getCachedFormulaResultType() : c.getCellType();
        if (type == CellType.NUMERIC && !DateUtil.isCellDateFormatted(c)) {
            // 12 significant digits: a formula's 0.1 + 0.2 is 0.3 on the screen too.
            BigDecimal n = new BigDecimal(c.getNumericCellValue()).round(new java.math.MathContext(12));
            boolean percent = c.getCellStyle().getDataFormatString() != null && c.getCellStyle().getDataFormatString().contains("%");
            return plain(percent ? n.movePointRight(2) : n) + (percent ? "%" : "");
        }
        if (type == CellType.STRING) {
            return c.getStringCellValue().trim();
        }
        return type == CellType.BLANK ? "" : fmt.formatCellValue(c).trim();
    }

    private static String plain(BigDecimal n) {
        return n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString();
    }
}
