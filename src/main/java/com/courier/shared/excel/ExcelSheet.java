package com.courier.shared.excel;

import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The first sheet of an uploaded Excel file, read once into plain text for preview-then-import uploads. Columns are found
 * by header text, ignoring case, spaces and punctuation, so "GST Rate (%)" and "gstrate" match; a column may have
 * several accepted names. Blank rows are skipped; numbers come back without a trailing ".0".
 */
public final class ExcelSheet {

    private final Map<String, Integer> columns;
    private final List<ExcelRow> rows;

    private ExcelSheet(Map<String, Integer> columns, List<ExcelRow> rows) {
        this.columns = columns;
        this.rows = rows;
    }

    /**
     * Reads the file. {@code what} names the list in messages ("partner list"); {@code required} are the columns that must
     * be present (each may be given as alternatives separated by {@code |}); at most {@code maxRows} data rows.
     */
    public static ExcelSheet read(InputStream in, String what, List<String> required, int maxRows) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) throw new BusinessRuleException("The sheet is empty.");
            Map<String, Integer> col = new HashMap<>();
            for (Cell c : header) {
                String h = text(c, fmt);
                if (h != null) col.putIfAbsent(key(h), c.getColumnIndex());
            }
            List<String> missing = required.stream()
                    .filter(r -> java.util.Arrays.stream(r.split("\\|")).noneMatch(a -> col.containsKey(key(a))))
                    .map(r -> r.split("\\|")[0]).toList();
            if (!missing.isEmpty()) {
                throw new BusinessRuleException("This is not a %s: column(s) %s missing.".formatted(what, String.join(", ", missing)));
            }
            List<ExcelRow> rows = new ArrayList<>();
            for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<Integer, String> cells = new HashMap<>();
                for (Cell c : row) {
                    String v = text(c, fmt);
                    if (v != null) cells.put(c.getColumnIndex(), v);
                }
                if (cells.isEmpty()) continue;
                if (rows.size() >= maxRows) throw new BusinessRuleException("At most %d rows per upload.".formatted(maxRows));
                rows.add(new ExcelRow(r + 1, cells, col));
            }
            if (rows.isEmpty()) throw new BusinessRuleException("The sheet has no rows below its header.");
            return new ExcelSheet(col, rows);
        } catch (org.apache.poi.EmptyFileException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException e) {
            throw new BusinessRuleException("Upload the %s as an Excel (.xlsx) file.".formatted(what));
        }
    }

    public List<ExcelRow> rows() {
        return rows;
    }

    public boolean has(String column) {
        return columns.containsKey(key(column));
    }

    /** Header text reduced to letters and digits, lower case. */
    public static String key(String h) {
        return h.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    static String text(Cell c, DataFormatter fmt) {
        if (c == null) return null;
        String v;
        if (c.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(c)) {
            v = BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString();
        } else if (c.getCellType() == CellType.FORMULA) {
            v = fmt.formatCellValue(c, c.getSheet().getWorkbook().getCreationHelper().createFormulaEvaluator());
        } else {
            v = fmt.formatCellValue(c);
        }
        v = v == null ? null : v.trim();
        return v == null || v.isEmpty() ? null : v;
    }

    /** One data row: typed getters that record a readable problem instead of throwing. */
    public static final class ExcelRow {
        private final int rowNumber;
        private final Map<Integer, String> cells;
        private final Map<String, Integer> columns;
        private final List<String> problems = new ArrayList<>();

        ExcelRow(int rowNumber, Map<Integer, String> cells, Map<String, Integer> columns) {
            this.rowNumber = rowNumber;
            this.cells = cells;
            this.columns = columns;
        }

        /** The Excel row number (1-based, as Excel shows it). */
        public int rowNumber() {
            return rowNumber;
        }

        /** Problems recorded by the typed getters, plus any {@link #problem} added by the caller. */
        public List<String> problems() {
            return problems;
        }

        public void problem(String message) {
            problems.add(message);
        }

        /** Text of the first of these columns that is present, or null. */
        public String text(String... names) {
            for (String n : names) {
                Integer i = columns.get(key(n));
                if (i != null) return cells.get(i);
            }
            return null;
        }

        public BigDecimal decimal(String name) {
            String t = text(name);
            if (t == null) return null;
            try {
                return new BigDecimal(t.replace(",", "").replace("%", "").replace("₹", "").trim());
            } catch (NumberFormatException e) {
                problems.add("%s is not a number: %s".formatted(name, t));
                return null;
            }
        }

        public Integer integer(String name) {
            BigDecimal d = decimal(name);
            if (d == null) return null;
            try {
                return d.intValueExact();
            } catch (ArithmeticException e) {
                problems.add("%s must be a whole number: %s".formatted(name, d.toPlainString()));
                return null;
            }
        }

        /** Yes/No, Y/N, True/False, 1/0; {@code orElse} when blank. */
        public boolean yesNo(String name, boolean orElse) {
            String t = text(name);
            if (t == null) return orElse;
            return switch (t.trim().toLowerCase(Locale.ROOT)) {
                case "yes", "y", "true", "1" -> true;
                case "no", "n", "false", "0" -> false;
                default -> {
                    problems.add("%s must be Yes or No: %s".formatted(name, t));
                    yield orElse;
                }
            };
        }

        /** The enum constant matching the text ignoring case, spaces, hyphens and underscores. */
        public <E extends Enum<E>> Optional<E> choice(String name, Class<E> type) {
            String t = text(name);
            if (t == null) return Optional.empty();
            String k = key(t);
            for (E e : type.getEnumConstants()) if (key(e.name()).equals(k)) return Optional.of(e);
            List<String> allowed = java.util.Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
            problems.add("%s must be one of %s: %s".formatted(name, String.join(", ", allowed), t));
            return Optional.empty();
        }
    }
}
