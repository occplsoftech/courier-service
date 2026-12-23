package com.courier.modules.shipment.application.bulk;

import com.courier.modules.charge.domain.BookingChargeCode;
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
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The OCCPL bulk booking sheet: one row per shipment. Columns are found by their heading (order does not matter, unknown
 * columns are ignored); each row comes back as {heading: text} in template order, which is also what the screen edits.
 */
public final class BulkBookingSheet {

    public static final int MAX_ROWS = 200;

    public static final String CUSTOMER_CODE = "Customer Code";
    public static final String BOOKING_DATE = "Booking Date";
    public static final String AWB = "Shipment No";
    public static final String FORWARDING_NO = "Forwarding Number";
    public static final String BRANCH = "Branch";
    public static final String SERVICE = "Service Type";
    public static final String PAYMENT = "Payment Mode";
    public static final String PACKAGE = "Package Type";
    public static final String SENDER_NAME = "Sender Name";
    public static final String SENDER_MOBILE = "Sender Mobile";
    public static final String SENDER_ADDRESS = "Sender Address";
    public static final String PICKUP_PINCODE = "Pickup Pincode";
    public static final String RECEIVER_NAME = "Receiver Name";
    public static final String RECEIVER_MOBILE = "Receiver Mobile";
    public static final String RECEIVER_ADDRESS = "Receiver Address";
    public static final String DELIVERY_PINCODE = "Delivery Pincode";
    public static final String PIECES = "Pieces";
    public static final String WEIGHT = "Weight (kg)";
    public static final String LENGTH = "Length (cm)";
    public static final String WIDTH = "Width (cm)";
    public static final String HEIGHT = "Height (cm)";
    public static final String DESCRIPTION = "Description";
    public static final String DECLARED = "Declared Value";
    public static final String INVOICE = "Invoice Value";
    public static final String COD_AMOUNT = "COD Amount";
    public static final String FOV = "FOV (Y/N)";
    public static final String REFERENCE = "Reference";
    public static final String REMARKS = "Remarks";

    /** The clerk's Charges Master charges as columns: Y = as calculated, a number = that amount, blank or N = none. COD is automatic on a COD row. */
    public static final List<BookingChargeCode> CHARGE_CODES = BookingChargeCode.clerkCodes().stream()
            .filter(c -> c != BookingChargeCode.COD).toList();

    public static final List<String> HEADINGS;

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-uuuu");
    private static final List<String> TEXT_COLUMNS = List.of(BOOKING_DATE, AWB, FORWARDING_NO);

    static {
        List<String> h = new ArrayList<>(List.of(CUSTOMER_CODE, BOOKING_DATE, AWB, FORWARDING_NO, BRANCH, SERVICE, PAYMENT, PACKAGE,
                SENDER_NAME, SENDER_MOBILE, SENDER_ADDRESS, PICKUP_PINCODE, RECEIVER_NAME, RECEIVER_MOBILE, RECEIVER_ADDRESS, DELIVERY_PINCODE, PIECES,
                WEIGHT, LENGTH, WIDTH, HEIGHT, DESCRIPTION, DECLARED, INVOICE, COD_AMOUNT, FOV, REFERENCE, REMARKS));
        CHARGE_CODES.forEach(c -> h.add(c.label()));
        HEADINGS = List.copyOf(h);
    }

    /** One sheet row: its Excel row number and its values by heading (null when empty). */
    public record SheetRow(int row, Map<String, String> fields) {
    }

    private BulkBookingSheet() {
    }

    public static byte[] template() {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("Shipments");
            CellStyle bold = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);
            // Typed dates and long numbers stay exactly as typed: Excel would swap day and month, or round after 15 digits.
            CellStyle asText = wb.createCellStyle();
            asText.setDataFormat(wb.createDataFormat().getFormat("@"));
            for (String h : TEXT_COLUMNS) s.setDefaultColumnStyle(HEADINGS.indexOf(h), asText);
            Row head = s.createRow(0);
            for (int i = 0; i < HEADINGS.size(); i++) {
                Cell c = head.createCell(i);
                c.setCellValue(HEADINGS.get(i));
                c.setCellStyle(bold);
                s.setColumnWidth(i, Math.max(12, HEADINGS.get(i).length() + 4) * 256);
            }
            List<String> credit = example("C0001", "", "", "", "", "SURFACE", "TBB", "Non Document", "", "", "", "",
                    "Ramesh Patil", "9876543210", "12 MG Road, Pune", "411001", "2", "5", "30", "20", "15", "Garments",
                    "2500", "", "", "N", "PO-1001", "");
            List<String> cash = example("", "", "", "", "", "AIR", "PAID", "Document", "Sita Traders", "9822000000", "Shop 4, Market Yard",
                    "413102", "Anil Kumar", "9890000000", "Flat 7, Kothrud, Pune", "411038", "1", "0.5", "", "", "", "Papers",
                    "", "", "", "N", "", "");
            write(s.createRow(1), credit, asText);
            write(s.createRow(2), cash, asText);
            Sheet help = wb.createSheet("How to fill");
            String[] lines = {
                    "One row per shipment. Do not rename or remove the headings; the two example rows can be deleted.",
                    "Business customer: pick the customer on the Bulk Shipment Booking screen before uploading, and every row is"
                            + " billed to them (Credit / TBB, at their rates); the Customer Code column can then stay empty.",
                    "Customer Code: only when no customer is picked on screen: a business customer's code books that row as"
                            + " Credit (TBB) for them; empty = a cash shipment.",
                    "Shipment No: optional. Filled = that number is used (it must not be in use); empty = the next number is given.",
                    "Booking Date: optional, as DD-MM-YYYY (e.g. 01-12-2026), not in the future; empty = today. Rates are taken as on"
                            + " that date.",
                    "Forwarding Number: optional. The other courier's number for this shipment; it is saved on the booking and can be"
                            + " tracked. It does not send the shipment to that courier.",
                    "Branch: optional. The booking branch's name or code; empty = the branch picked on screen. A branch user can"
                            + " only book from their own branch.",
                    "Service Type, Payment Mode, Package Type: the code or name as in Masters (e.g. SURFACE, AIR; PAID, TO PAY,"
                            + " TBB, COD). Payment Mode empty = TBB for a customer row, Paid for a cash row.",
                    "Sender columns: may be left empty on a customer row (the customer's name, mobile, billing address and pincode"
                            + " are used). Pickup Pincode empty = the booking branch's pincode.",
                    "Weight (kg): the total weight of the row's pieces. Length/Width/Height (cm): one piece, optional.",
                    "COD Amount: required for a COD row, optional for a credit (To Be Billed) row (what the rider collects); the COD charge is added automatically.",
                    "FOV (Y/N): Y adds risk cover (FOV) on the declared/invoice value.",
                    "Charge columns (Handling, Pick up, ...): Y = as set in the Charges Master, a number = that amount,"
                            + " empty or N = not added. Freight, ODA, FOV and fuel are worked out automatically.",
                    "Up to " + MAX_ROWS + " shipments per upload."};
            for (int i = 0; i < lines.length; i++) help.createRow(i).createCell(0).setCellValue(lines[i]);
            help.setColumnWidth(0, 140 * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the bulk booking template", e);
        }
    }

    private static List<String> example(String... v) {
        List<String> out = new ArrayList<>(List.of(v));
        while (out.size() < HEADINGS.size()) out.add("");
        return out;
    }

    private static void write(Row r, List<String> values, CellStyle asText) {
        for (int i = 0; i < values.size(); i++) {
            boolean textColumn = TEXT_COLUMNS.contains(HEADINGS.get(i));
            if (values.get(i).isEmpty() && !textColumn) continue;
            Cell c = r.createCell(i);
            if (textColumn) c.setCellStyle(asText);
            if (!values.get(i).isEmpty()) c.setCellValue(values.get(i));
        }
    }

    public static List<SheetRow> read(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            if (wb.getNumberOfSheets() == 0) throw new BusinessRuleException("The file has no sheet.");
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) throw new BusinessRuleException("The sheet is empty.");
            Map<String, Integer> col = new HashMap<>();
            for (Cell c : header) {
                String h = text(c, fmt);
                if (h != null) col.putIfAbsent(key(h), c.getColumnIndex());
            }
            List<String> missing = List.of(SERVICE, RECEIVER_NAME, DELIVERY_PINCODE, WEIGHT).stream()
                    .filter(h -> !col.containsKey(key(h))).toList();
            if (!missing.isEmpty()) {
                throw new BusinessRuleException("This is not the bulk booking template: column(s) " + String.join(", ", missing)
                        + " missing. Download the template and fill that.");
            }
            List<SheetRow> rows = new ArrayList<>();
            for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<String, String> fields = new LinkedHashMap<>();
                boolean any = false;
                for (String h : HEADINGS) {
                    Integer i = col.get(key(h));
                    Cell c = i == null ? null : row.getCell(i);
                    String v = h.equals(BOOKING_DATE) && isDate(c) ? c.getLocalDateTimeCellValue().format(DATE) : text(c, fmt);
                    fields.put(h, v);
                    any |= v != null;
                }
                if (!any) continue;
                if (rows.size() >= MAX_ROWS) {
                    throw new BusinessRuleException("At most " + MAX_ROWS + " shipments per upload: split the sheet.");
                }
                rows.add(new SheetRow(r + 1, fields));
            }
            if (rows.isEmpty()) throw new BusinessRuleException("The sheet has no shipment rows.");
            return rows;
        } catch (org.apache.poi.EmptyFileException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException e) {
            throw new BusinessRuleException("Upload the filled bulk booking template (.xlsx).");
        }
    }

    /** Edited values from the screen, put back in template order (unknown keys dropped, blanks as null). */
    public static Map<String, String> normalise(Map<String, String> in) {
        Map<String, String> byKey = new HashMap<>();
        if (in != null) in.forEach((k, v) -> { if (k != null) byKey.put(key(k), v); });
        Map<String, String> out = new LinkedHashMap<>();
        for (String h : HEADINGS) {
            String v = byKey.get(key(h));
            v = v == null ? null : v.trim();
            out.put(h, v == null || v.isEmpty() ? null : v);
        }
        return out;
    }

    static String key(String header) {
        String k = header.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return switch (k) {
            // Sheets made from the older template call the column "AWB No".
            case "awbno", "awbnumber" -> "shipmentno";
            // Our own reports and screens name these columns in several ways.
            case "forwardingno", "forwarderno", "forwardernumber" -> "forwardingnumber";
            case "bookingbranch" -> "branch";
            default -> k;
        };
    }

    private static boolean isDate(Cell c) {
        return c != null && c.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(c);
    }

    private static String text(Cell c, DataFormatter fmt) {
        if (c == null) return null;
        String v;
        if (c.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(c)) {
            v = BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString();
        } else {
            v = fmt.formatCellValue(c);
        }
        v = v == null ? null : v.replace("_x000D_", "").trim();
        return v == null || v.isEmpty() ? null : v;
    }
}
