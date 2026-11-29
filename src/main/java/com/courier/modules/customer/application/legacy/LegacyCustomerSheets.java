package com.courier.modules.customer.application.legacy;

import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the old software's two business customer exports into plain rows (cells as trimmed text, null when empty),
 * columns found by their header text:
 * <ul>
 *   <li><b>Customer master</b> (first sheet): SrNo, C.Code, Parent Name, Customer, Company, Email, Phone, City, State,
 *       Address, Pincode, Gstno, Password, Customer Type. The Password column is never read.</li>
 *   <li><b>Fuel Master Charges</b>: sheet "All Charges", whose headers end in the old field name in brackets
 *       ("Mode* [mode_id]" → mode_id), and sheet "COD Slabs" (Record ID, Customer, Slab No, From, To, Rate %), whose
 *       Record ID is the row's position on "All Charges".</li>
 * </ul>
 */
public final class LegacyCustomerSheets {

    public static final int MAX_ROWS = 5000;

    /** One customer master row. */
    public record CustomerRow(int row, String code, String parent, String name, String oldCompany, String email,
                              String phone, String city, String state, String address, String pincode, String gst,
                              String type) {
    }

    /** One "All Charges" row: the old field names to their text. {@code record} is its position (1 = first row). */
    public record ChargeRow(int row, int record, Map<String, String> fields) {
        public String get(String key) {
            return fields.get(key);
        }
    }

    /** One COD slab of a charges row. */
    public record CodSlabRow(int record, String customer, String from, String to, String percent) {
    }

    public record Charges(List<ChargeRow> rows, List<CodSlabRow> codSlabs) {
        public static final Charges NONE = new Charges(List.of(), List.of());
    }

    private LegacyCustomerSheets() {
    }

    public static List<CustomerRow> customers(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            List<Map<String, String>> rows = rows(firstSheet(wb), false);
            if (rows.isEmpty()) {
                throw new BusinessRuleException("The customer sheet has no rows.");
            }
            require(rows.get(0).keySet(), List.of("C.Code", "Customer"), "customer master");
            List<CustomerRow> out = new ArrayList<>();
            for (Map<String, String> r : rows) {
                if (r.get("C.Code") == null && r.get("Customer") == null) {
                    continue;
                }
                out.add(new CustomerRow(Integer.parseInt(r.get("#row")), r.get("C.Code"), r.get("Parent Name"),
                        r.get("Customer"), r.get("Company"), r.get("Email"), r.get("Phone"), r.get("City"), r.get("State"),
                        r.get("Address"), r.get("Pincode"), r.get("Gstno"), r.get("Customer Type")));
            }
            return out;
        }
    }

    public static Charges charges(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet all = wb.getSheet("All Charges");
            if (all == null) {
                all = firstSheet(wb);
            }
            List<Map<String, String>> rows = rows(all, true);
            if (!rows.isEmpty()) {
                require(rows.get(0).keySet(), List.of("mode_id", "customer_id", "fuel_price"), "Fuel Master \"All Charges\"");
            }
            List<ChargeRow> charges = new ArrayList<>();
            int record = 0;
            for (Map<String, String> r : rows) {
                record++;
                if (r.get("customer_id") == null) {
                    continue;
                }
                charges.add(new ChargeRow(Integer.parseInt(r.get("#row")), record, r));
            }
            List<CodSlabRow> slabs = new ArrayList<>();
            Sheet cod = wb.getSheet("COD Slabs");
            if (cod != null) {
                for (Map<String, String> r : rows(cod, false)) {
                    if (r.get("From") == null || r.get("To") == null || r.get("Rate %") == null) {
                        continue;
                    }
                    slabs.add(new CodSlabRow(intOr(r.get("Record ID")), r.get("Customer"), r.get("From"), r.get("To"),
                            r.get("Rate %")));
                }
            }
            return new Charges(charges, slabs);
        }
    }

    private static Sheet firstSheet(Workbook wb) {
        if (wb.getNumberOfSheets() == 0) {
            throw new BusinessRuleException("The file has no sheet.");
        }
        return wb.getSheetAt(0);
    }

    /** Each data row as header → text (every header present, null when empty), plus "#row" (the sheet row number, 1-based). {@code bracketKeys}: "X [k]" → k. */
    private static List<Map<String, String>> rows(Sheet sheet, boolean bracketKeys) {
        DataFormatter fmt = new DataFormatter(Locale.ROOT);
        Row header = sheet.getRow(sheet.getFirstRowNum());
        if (header == null) {
            return List.of();
        }
        Map<Integer, String> names = new LinkedHashMap<>();
        for (Cell c : header) {
            String h = fmt.formatCellValue(c).trim();
            if (h.isEmpty()) {
                continue;
            }
            if (bracketKeys) {
                int open = h.lastIndexOf('[');
                int close = h.lastIndexOf(']');
                if (open >= 0 && close > open) {
                    h = h.substring(open + 1, close).trim();
                }
            }
            names.putIfAbsent(c.getColumnIndex(), h);
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (int i = sheet.getFirstRowNum() + 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            Map<String, String> m = new LinkedHashMap<>();
            boolean any = false;
            for (Map.Entry<Integer, String> e : names.entrySet()) {
                Cell c = row.getCell(e.getKey());
                String v = c == null ? null : fmt.formatCellValue(c).trim();
                boolean has = v != null && !v.isEmpty();
                if (has || !m.containsKey(e.getValue())) {
                    m.put(e.getValue(), has ? v : m.get(e.getValue()));
                }
                any |= has;
            }
            if (!any) {
                continue;
            }
            if (out.size() >= MAX_ROWS) {
                throw new BusinessRuleException("A sheet can have at most %d rows.".formatted(MAX_ROWS));
            }
            m.put("#row", String.valueOf(i + 1));
            out.add(m);
        }
        return out;
    }

    private static void require(java.util.Set<String> have, List<String> need, String what) {
        for (String n : need) {
            if (!have.contains(n)) {
                throw new BusinessRuleException("This does not look like the %s export: no \"%s\" column.".formatted(what, n));
            }
        }
    }

    private static int intOr(String s) {
        try {
            return s == null ? 0 : (int) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
