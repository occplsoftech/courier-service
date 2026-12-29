package com.courier.modules.oda.application;

import com.courier.modules.oda.domain.OdaRateMode;
import com.courier.modules.oda.domain.OdaRateTable;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The ODA rates as an Excel file, the same layout both ways: a row per customer, service and distance slab, a column per
 * weight slab. Weight slabs are the headings, so tables with other weight slabs go on a sheet of their own.
 *
 * <pre>Customer code | Customer name | Service | Option | Percent | Distance up to km | Up to 20 kg | Up to 50 kg | Above</pre>
 *
 * An empty customer code is the company and an empty service all services. Only "Own table" rows have distances and amounts.
 */
@Component
public class OdaRateWorkbook {

    static final List<String> COLUMNS = List.of("Customer code", "Customer name", "Service", "Option", "Percent", "Distance up to km");
    private static final int FIRST_WEIGHT = COLUMNS.size();
    private static final int MAX_ROWS = 20000;
    private static final String HELP = "How to fill";
    private static final String ABOVE = "Above";
    static final OdaRateTable SAMPLE = new OdaRateTable(open(50, 100, 150, 200, 300), open(20, 50, 100, 250), null);

    /** One customer and service of the file; {@code where} names its first row for messages. */
    record Entry(String where, String customerCode, String service, OdaRateMode mode, BigDecimal percent, OdaRateTable table) {
    }

    record Read(List<Entry> entries, List<String> errors) {
    }

    private static List<Integer> open(Integer... to) {
        List<Integer> l = new ArrayList<>(List.of(to));
        l.add(null);
        return l;
    }

    // ---- write ---------------------------------------------------------------------------------------------------------

    byte[] write(List<OdaRateService.Card> cards) {
        Map<List<Integer>, List<OdaRateService.Card>> sheets = new LinkedHashMap<>();
        cards.stream().filter(c -> c.table() != null).forEach(c -> sheets.computeIfAbsent(c.table().weights(), k -> new ArrayList<>()).add(c));
        if (sheets.isEmpty()) {
            sheets.put(SAMPLE.weights(), new ArrayList<>());
        }
        sheets.values().iterator().next().addAll(cards.stream().filter(c -> c.table() == null).toList());
        boolean sample = cards.stream().noneMatch(c -> c.table() != null);

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            int n = 1;
            for (Map.Entry<List<Integer>, List<OdaRateService.Card>> e : sheets.entrySet()) {
                Sheet sheet = wb.createSheet(n == 1 ? "ODA rates" : "ODA rates " + n);
                n++;
                Row h = sheet.createRow(0);
                List<String> titles = new ArrayList<>(COLUMNS);
                e.getKey().forEach(w -> titles.add(w == null ? ABOVE : "Up to " + w + " kg"));
                for (int i = 0; i < titles.size(); i++) {
                    Cell c = h.createCell(i);
                    c.setCellValue(titles.get(i));
                    c.setCellStyle(head);
                    sheet.setColumnWidth(i, (i == 1 ? 32 : i == 3 ? 24 : 18) * 256);
                }
                sheet.createFreezePane(0, 1);
                int r = 1;
                if (sample && n == 2) {
                    r = distances(sheet, r, new String[] {"", "Company", "", OdaRateMode.TABLE.label(), ""}, SAMPLE);
                }
                for (OdaRateService.Card c : e.getValue()) {
                    String[] start = {c.customerCode() == null ? "" : c.customerCode(),
                            c.customerId() == null ? "Company" : c.customerName(), c.serviceTypeCode() == null ? "" : c.serviceTypeCode(),
                            c.mode().label(), c.percent() == null ? "" : c.percent().stripTrailingZeros().toPlainString()};
                    if (c.table() == null) {
                        row(sheet, r++, start);
                    } else {
                        r = distances(sheet, r, start, c.table());
                    }
                }
            }
            help(wb.createSheet(HELP));
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int distances(Sheet sheet, int r, String[] start, OdaRateTable t) {
        for (int d = 0; d < t.distances().size(); d++) {
            Row row = row(sheet, r++, start);
            Integer to = t.distances().get(d);
            if (to == null) {
                row.createCell(FIRST_WEIGHT - 1).setCellValue(ABOVE);
            } else {
                row.createCell(FIRST_WEIGHT - 1).setCellValue(to);
            }
            for (int w = 0; t.rates() != null && w < t.weights().size(); w++) {
                String rate = t.rates().get(d).get(w);
                Cell c = row.createCell(FIRST_WEIGHT + w);
                if (rate.matches("[\\d.]+")) {
                    c.setCellValue(Double.parseDouble(rate));
                } else {
                    c.setCellValue(rate);
                }
            }
        }
        return r;
    }

    private static Row row(Sheet sheet, int r, String[] start) {
        Row row = sheet.createRow(r);
        for (int i = 0; i < start.length; i++) {
            if (start[i] != null && !start[i].isEmpty()) {
                row.createCell(i).setCellValue(start[i]);
            }
        }
        return row;
    }

    private static void help(Sheet s) {
        String[] lines = {
                "One row for each customer, service and distance slab. The weight slabs are the headings; change their numbers if you need to.",
                "Customer code: empty for the company's own rates. Customer name is only for reading.",
                "Service: the service code or name, such as SRF or Surface. Empty = all services.",
                "Option: Own table, Company rate + or - %, Same as company, or No ODA. The company itself always has Own table.",
                "All your active business customers are listed as Same as company. Change the Option only for those with other ODA rates.",
                "Own table for a customer: copy the company's distance rows, put the customer code and name on each, and change the amounts.",
                "Percent: only with Company rate + or - %. -20 is 20% less, 10 is 10% more.",
                "Distance up to km: 50, 100 and so on, rising; the last row must say Above.",
                "Amounts: 300 = ₹300 per shipment. 7/kg = ₹7 for each kg. 7/kg min 500 = ₹7 for each kg, at least ₹500. 0 = no charge.",
                "Rows left without any amount are skipped, so in the template fill only the customers you need. A table needs all its amounts.",
                "A customer and service in this file get exactly what the file says. Those not in the file stay as they are."};
        for (int i = 0; i < lines.length; i++) {
            s.createRow(i).createCell(0).setCellValue(lines[i]);
        }
        s.setColumnWidth(0, 120 * 256);
    }

    // ---- read ----------------------------------------------------------------------------------------------------------

    private static final class Group {
        String where;
        String customer;
        String service;
        /** Null while every row so far is an own table without amounts: a template left empty, which is skipped. */
        OdaRateMode mode;
        BigDecimal percent;
        final List<Integer> distances = new ArrayList<>();
        final List<List<String>> rates = new ArrayList<>();
        List<Integer> weights;
        boolean bad;
    }

    Read read(byte[] file) {
        List<String> errors = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file))) {
            DataFormatter text = new DataFormatter(Locale.ENGLISH);
            text.setUseCachedValuesForFormulaCells(true);
            for (Sheet sheet : wb) {
                if (!HELP.equalsIgnoreCase(sheet.getSheetName().trim()) && sheet.getPhysicalNumberOfRows() > 0) {
                    readSheet(sheet, text, entries, errors);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessRuleException b) {
                throw b;
            }
            throw new BusinessRuleException("This is not an Excel file that can be read. Download the ODA sheet and fill that one.");
        }
        return new Read(entries, errors);
    }

    private static void readSheet(Sheet sheet, DataFormatter text, List<Entry> entries, List<String> errors) {
        String name = sheet.getSheetName();
        if (sheet.getLastRowNum() > MAX_ROWS) {
            throw new BusinessRuleException("Sheet %s has more than %d rows.".formatted(name, MAX_ROWS));
        }
        Row head = sheet.getRow(sheet.getFirstRowNum());
        for (int i = 0; i < COLUMNS.size(); i++) {
            if (!COLUMNS.get(i).equalsIgnoreCase(at(head, i, text))) {
                errors.add("Sheet %s: column %d must be \"%s\".".formatted(name, i + 1, COLUMNS.get(i)));
                return;
            }
        }
        List<Integer> weights = new ArrayList<>();
        for (int i = FIRST_WEIGHT; i < Math.max(FIRST_WEIGHT, head.getLastCellNum()); i++) {
            String t = at(head, i, text);
            if (t.isEmpty()) {
                break;
            }
            try {
                weights.add(limit(t));
            } catch (BusinessRuleException e) {
                errors.add("Sheet %s, heading \"%s\": %s".formatted(name, t, e.getMessage()));
                return;
            }
        }
        Map<String, Group> groups = new LinkedHashMap<>();
        for (int r = head.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null || blank(row, FIRST_WEIGHT + weights.size(), text)) {
                continue;
            }
            readRow(row, "Sheet %s, row %d".formatted(name, r + 1), weights, groups, text, errors);
        }
        for (Group g : groups.values()) {
            if (!g.bad && g.mode != null) {
                entries.add(new Entry(g.where, g.customer, g.service, g.mode, g.percent, g.mode == OdaRateMode.TABLE
                        ? new OdaRateTable(g.distances, g.weights, g.rates) : null));
            }
        }
    }

    private static void readRow(Row row, String where, List<Integer> weights, Map<String, Group> groups, DataFormatter text,
                                List<String> errors) {
        String customer = at(row, 0, text);
        String service = at(row, 2, text);
        Group g = groups.computeIfAbsent(customer.toUpperCase(Locale.ROOT) + "|" + service.toUpperCase(Locale.ROOT), k -> new Group());
        if (g.where == null) {
            g.where = where;
            g.customer = customer.isEmpty() ? null : customer;
            g.service = service.isEmpty() || service.equalsIgnoreCase("All services") || service.equalsIgnoreCase("All") ? null : service;
            g.weights = weights;
        }
        try {
            // A name with no code would otherwise overwrite the company's own rates.
            String shown = at(row, 1, text);
            if (customer.isEmpty() && !shown.isEmpty() && !shown.equalsIgnoreCase("Company")) {
                throw new BusinessRuleException("give the customer code of %s (empty means the company).".formatted(shown));
            }
            OdaRateMode mode = mode(at(row, 3, text));
            BigDecimal percent = percent(at(row, 4, text));
            List<String> rates = new ArrayList<>();
            for (int w = 0; mode == OdaRateMode.TABLE && w < weights.size(); w++) {
                rates.add(at(row, FIRST_WEIGHT + w, text));
            }
            if (mode == OdaRateMode.TABLE && rates.stream().allMatch(String::isEmpty)) {
                g.distances.add(limit(at(row, 5, text)));
                g.rates.add(Collections.unmodifiableList(rates));
                return;
            }
            if (g.mode != null && (g.mode != mode || mode != OdaRateMode.TABLE)) {
                throw new BusinessRuleException("this customer and service already have the option \"%s\" on another row.".formatted(g.mode.label()));
            }
            g.mode = mode;
            g.percent = percent;
            if (mode == OdaRateMode.TABLE) {
                g.distances.add(limit(at(row, 5, text)));
                g.rates.add(Collections.unmodifiableList(rates));
            }
        } catch (BusinessRuleException e) {
            g.bad = true;
            errors.add(where + ": " + e.getMessage());
        }
    }

    private static final Pattern NUMBER = Pattern.compile("(?:up\\s*to\\s*)?(\\d{1,6})(?:\\.0+)?\\s*(?:kgs?|kms?)?", Pattern.CASE_INSENSITIVE);

    /** "Up to 20 kg" or 20 is 20; "Above" (with or without a number) is null. */
    static Integer limit(String t) {
        String s = t.replace(",", "").trim();
        if (s.toLowerCase(Locale.ROOT).startsWith("above")) {
            return null;
        }
        Matcher m = NUMBER.matcher(s);
        if (!m.matches()) {
            throw new BusinessRuleException(s.isEmpty() ? "the distance is empty: type a number, or Above on the last row."
                    : "\"%s\" must be a number such as 50, or Above.".formatted(s));
        }
        return Integer.valueOf(m.group(1));
    }

    private static OdaRateMode mode(String t) {
        String s = t.toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.contains("table")) {
            return OdaRateMode.TABLE;
        }
        if (s.contains("%") || s.contains("percent")) {
            return OdaRateMode.PERCENT;
        }
        if (s.startsWith("same")) {
            return OdaRateMode.COMPANY;
        }
        if (s.startsWith("no")) {
            return OdaRateMode.NONE;
        }
        throw new BusinessRuleException("\"%s\" is not an option: Own table, Company rate + or - %%, Same as company or No ODA.".formatted(t));
    }

    private static BigDecimal percent(String t) {
        String s = t.replace("%", "").replace("+", "").trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new BusinessRuleException("\"%s\" is not a percentage.".formatted(t));
        }
    }

    private static boolean blank(Row row, int columns, DataFormatter text) {
        for (int i = 0; i < columns; i++) {
            if (!at(row, i, text).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static String at(Row row, int i, DataFormatter text) {
        Cell c = row == null ? null : row.getCell(i);
        return c == null ? "" : text.formatCellValue(c).trim();
    }
}
