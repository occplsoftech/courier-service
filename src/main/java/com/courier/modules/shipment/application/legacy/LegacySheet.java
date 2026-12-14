package com.courier.modules.shipment.application.legacy;

import com.courier.shared.exception.BusinessRuleException;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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

    /** Every column read, in the old export's order: the template's header row. */
    static final List<String> COLUMNS = List.of("Order ID", "Invoice Date", "Reference ID", "Forwarding Number",
            "Customer Name", "Pickup Address", "Pickup City", "From Pincode", "Pickup Contact", "Consignee Name",
            "Delivery Address", "Delivery City", "To Pincode", "Delivery Contact", "Payment Method", "Parcel Type",
            "Package Description", "Mode of Delivery", "No of Parcels", "Weight", "Chargeable Weight", "Invoice Value",
            "Rate", "Discount", "Status", "Delivery Person", "Branch", "Outscan Date", "Updation Date", "Proof");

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

    /**
     * A blank sheet to fill: every column read (required ones marked on the "Columns" sheet) with two sample rows, and
     * the words understood for Status, Payment Method, Mode of Delivery and Proof. Only the first sheet is read, so
     * the others can stay in the file.
     */
    static byte[] template() {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            write(wb.createSheet("Shipments"), head, COLUMNS.toArray(String[]::new), new String[][]{
                    {"OCCPL00131", "2026-11-28", "REF-1", "", "CITY EXPRESS", "12 MG Road", "Pune", "411001",
                            "9800000001", "HDFC BANK", "4 FC Road", "Pune", "411004", "9800000002", "Credit",
                            "Document", "Cheque book", "Surface", "1", "250", "250", "0", "60", "0", "Delivered",
                            "Ramesh", "Shaniwar Peth", "2026-11-29 10:00:00", "2026-11-29 16:30:00", "Stamp and sign"},
                    {"OCCPL00132", "2026-11-28", "", "", "CITY EXPRESS", "12 MG Road", "Pune", "411001",
                            "9800000001", "ANITA SHAH", "Flat 7, Kothrud", "Pune", "411038", "9800000003", "Cash",
                            "Parcel", "Clothes", "Air", "2", "1500", "2000", "2500", "180", "20", "Pending for inscan",
                            "", "Shaniwar Peth", "", "", ""}});
            String[][] columns = COLUMNS.stream().map(c -> new String[]{c, REQUIRED.contains(c) ? "Yes" : "",
                    COLUMN_NOTES.getOrDefault(c, "")}).toArray(String[][]::new);
            write(wb.createSheet("Columns"), head, new String[]{"Column", "Required", "Notes"}, columns);
            write(wb.createSheet("Values understood"), head, new String[]{"Column", "In the sheet", "Means here"},
                    new String[][]{
                            {"Status", "Pending for inscan, Pending inscan, Booked", "Booked"},
                            {"Status", "Pending for outscan, Pending outscan, Inscan, In scan", "In-scanned (ready for DRS)"},
                            {"Status", "Delivery, Out for delivery, Outscan, Out scan", "Out for delivery"},
                            {"Status", "Delivered", "Delivered"},
                            {"Status", "Cancel, Cancelled, Canceled", "Cancelled"},
                            {"Payment Method", "Credit, TBB, To be billed", "To Be Billed"},
                            {"Payment Method", "Cash, UPI, Paid, Online, Card, GPay, PhonePe", "Paid"},
                            {"Payment Method", "To pay", "To Pay"},
                            {"Payment Method", "COD, Cash on delivery", "COD"},
                            {"Mode of Delivery", "Surface (or empty), Air, Premium, Air cargo, Cargo", "That service type"},
                            {"Parcel Type", "Starts with Doc", "Document; anything else is Non-document"},
                            {"Proof", "Stamp, Sign, Drop", "Stamp and sign, Signature, Drop"}});
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final Map<String, String> COLUMN_NOTES = Map.of(
            "Order ID", "Becomes the Shipment No. Must not repeat in the sheet.",
            "Invoice Date", "Booking date: 2026-11-28, 28-11-2026 or 28/11/2026.",
            "Customer Name", "Matched to a business customer by name.",
            "Weight", "In grams: 250 means 0.250 kg.",
            "Chargeable Weight", "In grams.",
            "Status", "See the \"Values understood\" sheet.",
            "Branch", "Our branch with the same name; others can be matched on the screen.",
            "Rate", "Kept for reference only; no payment or invoice is made.",
            "Outscan Date", "Date and time: 2026-11-29 10:00:00.",
            "Updation Date", "Date and time of the last status: 2026-11-29 16:30:00.");

    private static void write(Sheet sheet, CellStyle head, String[] header, String[][] rows) {
        Row h = sheet.createRow(0);
        for (int i = 0; i < header.length; i++) {
            Cell c = h.createCell(i);
            c.setCellValue(header[i]);
            c.setCellStyle(head);
            sheet.setColumnWidth(i, Math.max(14, Math.min(48, header[i].length() + 6)) * 256);
        }
        for (int r = 0; r < rows.length; r++) {
            Row row = sheet.createRow(r + 1);
            for (int i = 0; i < rows[r].length; i++) {
                if (!rows[r][i].isEmpty()) row.createCell(i).setCellValue(rows[r][i]);
            }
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
