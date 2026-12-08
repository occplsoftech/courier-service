package com.courier.modules.shipment.application.legacy;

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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the old software's shipment export ("Invoices" sheet: ID, Invoice Date, Order ID, ... Delivery Group) into
 * plain rows. Columns are found by their header text, so their order does not matter; unknown columns are ignored.
 */
public final class LegacySheet {

    public static final int MAX_ROWS = 5000;

    /** Headers a sheet must have. */
    static final List<String> REQUIRED = List.of("Order ID", "Invoice Date", "Customer Name", "From Pincode",
            "To Pincode", "Status", "Branch");

    /** One shipment row of the old export, cells as text (trimmed, null when empty). */
    public record OldRow(int rowNumber, String orderId, String invoiceDate, String referenceId, String forwardingNumber,
                         String customerName, String pickupAddress, String pickupCity, String fromPincode,
                         String pickupContact, String consigneeName, String deliveryAddress, String deliveryCity,
                         String toPincode, String deliveryContact, String paymentMethod, String parcelType,
                         String packageDescription, String modeOfDelivery, String noOfParcels, String weight,
                         String chargeableWeight, String invoiceValue, String rate, String discount, String status,
                         String deliveryPerson, String branch, String outscanDate, String updationDate, String proof) {
    }

    private LegacySheet() {
    }

    public static List<OldRow> read(InputStream in) throws IOException {
        return read(in, REQUIRED);
    }

    /** As {@link #read(InputStream)}, for a use that needs only the {@code required} columns. */
    static List<OldRow> read(InputStream in, List<String> required) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            if (wb.getNumberOfSheets() == 0) {
                throw new BusinessRuleException("The file has no sheet.");
            }
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) {
                throw new BusinessRuleException("The sheet is empty.");
            }
            Map<String, Integer> col = new HashMap<>();
            for (Cell c : header) {
                String h = text(c, fmt);
                if (h != null) col.putIfAbsent(key(h), c.getColumnIndex());
            }
            List<String> missing = required.stream().filter(h -> !col.containsKey(key(h))).toList();
            if (!missing.isEmpty()) {
                throw new BusinessRuleException("This is not the old software's shipment sheet: column(s) "
                        + String.join(", ", missing) + " missing.");
            }
            List<OldRow> rows = new ArrayList<>();
            for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Cells g = new Cells(row, col, fmt);
                if (g.get("Order ID") == null && g.get("Customer Name") == null) continue;
                if (rows.size() >= MAX_ROWS) {
                    throw new BusinessRuleException("At most " + MAX_ROWS + " shipments per upload: split the sheet.");
                }
                rows.add(new OldRow(r + 1, g.get("Order ID"), g.get("Invoice Date"), g.get("Reference ID"),
                        g.get("Forwarding Number"), g.get("Customer Name"), g.get("Pickup Address"), g.get("Pickup City"),
                        g.get("From Pincode"), g.get("Pickup Contact"), g.get("Consignee Name"), g.get("Delivery Address"),
                        g.get("Delivery City"), g.get("To Pincode"), g.get("Delivery Contact"), g.get("Payment Method"),
                        g.get("Parcel Type"), g.get("Package Description"), g.get("Mode of Delivery"),
                        g.get("No of Parcels"), g.get("Weight"), g.get("Chargeable Weight"), g.get("Invoice Value"),
                        g.get("Rate"), g.get("Discount"), g.get("Status"), g.get("Delivery Person"), g.get("Branch"),
                        g.get("Outscan Date"), g.get("Updation Date"), g.get("Proof")));
            }
            return rows;
        } catch (org.apache.poi.EmptyFileException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException e) {
            throw new BusinessRuleException("Upload the old software's Excel (.xlsx) export.");
        }
    }

    private record Cells(Row row, Map<String, Integer> col, DataFormatter fmt) {
        String get(String header) {
            Integer i = col.get(key(header));
            return i == null ? null : text(row.getCell(i), fmt);
        }
    }

    private static String key(String header) {
        return header.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String text(Cell c, DataFormatter fmt) {
        if (c == null) return null;
        String v;
        if (c.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(c)) {
            LocalDateTime t = c.getLocalDateTimeCellValue();
            v = t.toLocalTime().toSecondOfDay() == 0 ? t.toLocalDate().toString()
                    : t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } else if (c.getCellType() == CellType.NUMERIC) {
            v = BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString();
        } else {
            v = fmt.formatCellValue(c);
        }
        v = v == null ? null : v.replace("_x000D_", "").trim();
        return v == null || v.isEmpty() ? null : v;
    }

    /** "2026-11-28", "28-11-2026", "28/11/2026" (a time after it is ignored); null when unreadable. */
    static LocalDate date(String s) {
        if (s == null) return null;
        String d = s.trim().split("[ T]")[0];
        for (String p : List.of("yyyy-MM-dd", "dd-MM-yyyy", "dd/MM/yyyy", "d/M/yyyy", "yyyy/MM/dd")) {
            try {
                return LocalDate.parse(d, DateTimeFormatter.ofPattern(p));
            } catch (RuntimeException ignored) {
                // next pattern
            }
        }
        return null;
    }

    /** "2026-11-28 22:14:49" (or a date alone, at midnight); null when unreadable. */
    static LocalDateTime dateTime(String s) {
        if (s == null) return null;
        try {
            return LocalDateTime.parse(s.trim().replace('T', ' '), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (RuntimeException e) {
            LocalDate d = date(s);
            return d == null ? null : d.atStartOfDay();
        }
    }

    static BigDecimal number(String s) {
        if (s == null) return null;
        try {
            return new BigDecimal(s.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
