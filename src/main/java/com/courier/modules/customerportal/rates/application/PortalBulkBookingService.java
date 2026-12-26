package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customer.application.CustomerPortalAddressBook;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.customerportal.application.ActingCustomer;
import com.courier.modules.customerportal.application.CurrentCustomerResolver;
import com.courier.modules.customerportal.rates.application.PortalBookingService.BookingView;
import com.courier.modules.customerportal.rates.application.RateComparisonService.BulkQuote;
import com.courier.modules.customerportal.rates.application.RateComparisonService.CompareCommand;
import com.courier.modules.customerportal.rates.application.RateComparisonService.OptionView;
import com.courier.modules.customerportal.rates.application.RateComparisonService.PackageInput;
import com.courier.modules.customerportal.rates.application.RateComparisonService.PartyInput;
import com.courier.shared.exception.ApiException;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Many shipments from one Excel sheet, for the signed-in business customer. {@link #preview} reads the sheet and prices every row
 * (the customer's own business rate when OCCPL Network has one for it, otherwise the cheapest courier the customer may use) and
 * stores each as an ordinary rate quote; nothing is booked. {@link #book} then books the rows the customer confirmed through the
 * normal single-booking path, so wallet, To Pay and credit rules are exactly the same. Rows succeed or fail independently.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortalBulkBookingService {

    /**
     * How many rows one request may price ({@link #preview}) or book ({@link #book}): each row can wait for outside couriers, and the
     * portal's proxy gives up on a request after two minutes. It is not a limit on the sheet: the portal reads the whole sheet with
     * {@link #readSheet}, then checks and books it a few rows at a time.
     */
    public static final int MAX_ROWS = 100;

    private static final String[] HEADERS = {
            "Delivery Name", "Delivery Phone", "Delivery Address", "Delivery Pincode",
            "Weight (kg)", "Packages", "Package Description",
            "Payment Mode (PREPAID/COD/TOPAY)"};

    /** Optional: the amount to collect from the receiver on a COD row (blank means the declared value). Sheets without it still work. */
    static final String COD_AMOUNT = "COD Amount (if COD)";
    /** Optional: the U Code printed on the Delivery Challan (DLC 2), at most 50 characters. Sheets without it still work. */
    static final String U_CODE = "U Code";
    static final int MAX_UCODE = 50;
    /** Optional: YES when the customer wants installation at delivery (blank or NO = none). Sheets without it still work. */
    static final String INSTALLATION = "Installation Required (YES/NO)";
    /** Optional: the shipment number to use instead of a generated one (OCCPL Network). Sheets without it still work. */
    static final String SHIPMENT_NO = "Shipment No";
    /** The same limit and characters as a typed shipment number on a staff booking. */
    static final int MAX_SHIPMENT_NO = 30;
    private static final java.util.regex.Pattern SHIPMENT_NO_CHARS = java.util.regex.Pattern.compile("[A-Za-z0-9/-]+");
    /** Every column the template has and the reader accepts: the required ones, then the optional ones. */
    private static final String[] COLUMNS = java.util.stream.Stream.concat(java.util.Arrays.stream(HEADERS),
                    java.util.stream.Stream.of(COD_AMOUNT, U_CODE, INSTALLATION, SHIPMENT_NO))
            .toArray(String[]::new);

    /** Parcel size is not asked: every shipment is priced at 10 x 10 x 10 cm, so the weight (not volume) sets the charge. */
    private static final BigDecimal DEFAULT_DIMENSION_CM = BigDecimal.TEN;

    /** The sheet does not ask for a declared value: every shipment is booked at this one. */
    private static final BigDecimal DEFAULT_DECLARED_VALUE = new BigDecimal("2000");

    private final RateComparisonService comparison;
    private final PortalBookingService booking;
    private final CurrentCustomerResolver resolver;
    private final CustomerPortalLookup customers;
    private final CustomerPortalAddressBook addressBook;
    private final PincodeService pincodes;
    /** Checks that a Shipment No from the sheet is not already used; optional so older wiring keeps working. */
    private com.courier.modules.shipment.application.ShipmentService shipments;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setShipments(com.courier.modules.shipment.application.ShipmentService shipments) {
        this.shipments = shipments;
    }

    /** Tells, before booking, whether an OCCPL Network row will get its shipment number at once; optional like the above. */
    private ShipmentNumberCheck numberCheck;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNumberCheck(ShipmentNumberCheck numberCheck) {
        this.numberCheck = numberCheck;
    }

    /** OccplNetworkAdapter.CODE: the only courier whose bookings are numbered by our own branches. */
    static final String OCCPL_NETWORK = "OCCPL_NETWORK";

    /** Where and by whom the parcels are handed over: the customer's own profile, so the sheet does not repeat it on every row. */
    /**
     * The customer's default pickup address: where every row of the sheet is collected. {@code credit}: the customer is on the
     * Credit payment mode (billed on invoice, To Be Billed).
     */
    record Contact(String name, String phone, String address, String pincode, String city, String state, boolean credit) {

        Contact(String name, String phone, String address, String pincode) {
            this(name, phone, address, pincode, null, null, false);
        }
    }

    Contact contact() {
        ActingCustomer acting = resolver.require();
        var c = customers.findActiveBusinessCustomer(acting.companyId(), acting.customerId())
                .orElseThrow(() -> new BusinessRuleException("Your customer profile could not be found."));
        // Only the customer's default pickup address is used, and it must be complete: Address Line 1, City, Pincode and State
        // (city and state come from the pincode master), or the whole sheet is refused before any row is priced.
        var pickup = addressBook.list(acting.companyId(), acting.customerId()).stream().filter(a -> a.defaultPickup()).findFirst()
                .orElseThrow(() -> new BusinessRuleException(
                        "Set a default pickup address in your profile first: bulk booking collects every shipment from it."));
        String pin = pickup.pincode() == null ? "" : pickup.pincode().trim();
        String city = pin.matches("\\d{6}") ? city(pin) : null;
        String state = pin.matches("\\d{6}") ? state(pin) : null;
        java.util.List<String> missing = new java.util.ArrayList<>();
        if (blank(pickup.addressLine1())) missing.add("Address Line 1");
        if (!pin.matches("\\d{6}")) missing.add("Pincode");
        if (blank(city)) missing.add("City");
        if (blank(state)) missing.add("State");
        if (!missing.isEmpty()) {
            throw new BusinessRuleException("Your default pickup address is missing " + String.join(", ", missing)
                    + ". Complete it in your profile (a 6-digit pincode gives the city and state), then upload again.");
        }
        String line = java.util.stream.Stream.of(pickup.addressLine1(), pickup.addressLine2(), pickup.landmark())
                .filter(t -> t != null && !t.isBlank()).map(String::trim).collect(java.util.stream.Collectors.joining(", "));
        return new Contact(blank(c.getContactPerson()) ? c.displayName() : c.getContactPerson().trim(), c.getMobile(), line, pin, city, state,
                c.getDefaultPaymentMode() == com.courier.modules.customer.domain.CustomerPaymentMode.CREDIT);
    }

    public record PreviewRow(int row, String deliveryName, String deliveryPincode, BigDecimal weightKg, String paymentMode,
                             boolean ok, String error, UUID quoteId, UUID optionId, String providerCode, String providerName,
                             String serviceName, String basis, BigDecimal total,
                             Map<String, String> fields,
                             // set on a bookable row that will not get its shipment number at booking (see ShipmentNumberCheck)
                             String warning) {
    }

    public record Preview(List<PreviewRow> rows, int okCount, int errorCount, BigDecimal okTotal) {
    }

    public record BookItem(Integer row, UUID quoteId, UUID optionId) {
    }

    /** {@code bookingId} is the portal booking (null when not booked): the portal opens it to print the label. */
    public record BookResult(Integer row, boolean booked, String status, String awb, String reference, String message, UUID bookingId) {
    }

    /** One line of the results sheet, as the portal shows it. */
    public record ResultLine(Integer row, String deliveryName, boolean booked, String awb, String reference, String message) {
    }

    public byte[] template() {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Shipments");
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            Row h = sheet.createRow(0);
            for (int i = 0; i < COLUMNS.length; i++) {
                Cell c = h.createCell(i);
                c.setCellValue(COLUMNS[i]);
                c.setCellStyle(head);
                sheet.setColumnWidth(i, 20 * 256);
            }
            String[] sample = {
                    "Ravi Kumar", "9800000002", "5 Park Street, Mumbai", "400001",
                    "2.5", "1", "Garments", "PREPAID", "", "", "NO", ""};
            Row r = sheet.createRow(1);
            for (int i = 0; i < sample.length; i++) {
                r.createCell(i).setCellValue(sample[i]);
            }
            Sheet help = wb.createSheet("Instructions");
            String[] lines = {
                    "Pickup name, phone and address are your own contact person, mobile and default pickup address from your profile; you do not enter them. The default pickup address must have Address Line 1 and a 6-digit pincode (which gives the city and state). One row per shipment, starting on row 2 of the Shipments sheet (replace the sample row). There is no limit on the number of rows.",
                    "Pincodes are 6 digits. Phone numbers are 10 digits. Weight is in kg, for the whole shipment.",
                    "Package Description: what is in the parcel (e.g. Ball, Documents). Blank means General goods.",
                    "Payment mode: PREPAID, COD or TOPAY (left blank means PREPAID); a credit account may also write CREDIT or TBB (billed on your invoice). For COD, put the amount to collect from the receiver in COD Amount (blank means the shipment value).",
                    "U Code (optional): your reference printed on the Delivery Challan (DLC 2), up to " + MAX_UCODE + " characters.",
                    "Shipment No (optional): the shipment number to use for this shipment instead of a generated one. Letters, digits, - and /, up to " + MAX_SHIPMENT_NO + " characters, not used before and not repeated in the sheet. Only our own network (OCCPL) can book a row with a Shipment No. Left blank, an OCCPL shipment is numbered from your own series: your customer code followed by a running number (e.g. OCCPL00131, OCCPL00132).",
                    "Installation Required: YES when our delivery person should install the item at delivery (only OCCPL Network does it; the installation charge is added once it is done). Blank means NO.",
                    "Parcel size is not needed: every shipment is priced by its weight.",
                    "Each row is priced at your business rate when you have one for that destination, otherwise at the cheapest courier you are allowed to use.",
                    "After upload you see every row checked, with its price. Nothing is booked until you confirm."};
            for (int i = 0; i < lines.length; i++) {
                help.createRow(i).createCell(0).setCellValue(lines[i]);
            }
            help.setColumnWidth(0, 120 * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessRuleException("Could not build the template.");
        }
    }

    /** The outcome of a bulk booking as an Excel sheet (what the customer saw on screen), for their own records. */
    public byte[] resultsSheet(List<ResultLine> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new BusinessRuleException("There are no results to download.");
        }
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Bulk booking results");
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            String[] cols = {"Row", "Delivery Name", "Result", "Tracking Number", "Reference", "Message"};
            Row h = sheet.createRow(0);
            for (int i = 0; i < cols.length; i++) {
                Cell c = h.createCell(i);
                c.setCellValue(cols[i]);
                c.setCellStyle(head);
                sheet.setColumnWidth(i, (i == 5 ? 50 : 22) * 256);
            }
            int r = 1;
            for (ResultLine l : lines) {
                Row row = sheet.createRow(r++);
                if (l.row() != null) {
                    row.createCell(0).setCellValue(l.row());
                }
                row.createCell(1).setCellValue(safeText(l.deliveryName()));
                row.createCell(2).setCellValue(l.booked() ? "Booked" : "Not booked");
                row.createCell(3).setCellValue(safeText(l.awb()));
                row.createCell(4).setCellValue(safeText(l.reference()));
                row.createCell(5).setCellValue(safeText(l.message()));
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessRuleException("Could not build the results sheet.");
        }
    }

    /** Text that Excel would read as a formula (=, +, -, @) is stored with a leading apostrophe-free guard: a space. */
    private static String safeText(String s) {
        if (s == null) {
            return "";
        }
        String t = s.length() > 500 ? s.substring(0, 500) : s;
        return !t.isEmpty() && "=+-@".indexOf(t.charAt(0)) >= 0 ? " " + t : t;
    }

    /** One row as read from the sheet, not priced yet; {@code error} is set when the sheet itself rules it out. */
    public record SheetRow(int row, Map<String, String> fields, String error) {
    }

    /**
     * Every row of the sheet, however many, without pricing any. The portal then checks each with {@link #checkRow}. A sheet that cannot
     * be booked at all (wrong headings, no rows, no complete default pickup address) is refused here.
     */
    public List<SheetRow> readSheet(InputStream file) {
        List<SheetRow> rows = sheetRows(file, Integer.MAX_VALUE);
        contact();
        return rows;
    }

    private List<SheetRow> sheetRows(InputStream file, int limit) {
        List<Map<String, String>> sheetRows = read(file, limit);
        if (sheetRows.isEmpty()) {
            throw new BusinessRuleException("The sheet has no shipments. Fill one row per shipment under the headings.");
        }
        List<SheetRow> rows = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Map<String, String> raw : sheetRows) {
            Map<String, String> v = new LinkedHashMap<>();
            for (String h : COLUMNS) {
                v.put(h, raw.get(h) == null ? "" : raw.get(h));
            }
            String no = blank(raw.get(SHIPMENT_NO)) ? null : raw.get(SHIPMENT_NO).trim().toUpperCase(Locale.ROOT);
            // the same number on two rows: the second cannot be booked with it
            String error = no != null && !seen.add(no)
                    ? "Shipment No " + raw.get(SHIPMENT_NO).trim() + " is used on an earlier row of this sheet." : null;
            rows.add(new SheetRow(Integer.parseInt(raw.get("#")), v, error));
        }
        return rows;
    }

    /** Reads and prices a small sheet in one request (at most {@link #MAX_ROWS} rows). */
    public Preview preview(InputStream file) {
        List<SheetRow> sheet = sheetRows(file, MAX_ROWS);
        Contact contact = contact();
        List<PreviewRow> rows = new ArrayList<>();
        for (SheetRow s : sheet) {
            Map<String, String> v = s.fields();
            rows.add(s.error() == null ? previewRow(s.row(), v, contact)
                    : failed(s.row(), v.get("Delivery Name"), v.get("Delivery Pincode"), null, v.get("Payment Mode (PREPAID/COD/TOPAY)"),
                            s.error(), v));
        }
        long ok = rows.stream().filter(PreviewRow::ok).count();
        BigDecimal total = rows.stream().filter(PreviewRow::ok).map(PreviewRow::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Preview(rows, (int) ok, rows.size() - (int) ok, total);
    }

    public List<BookResult> book(List<BookItem> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessRuleException("Choose at least one shipment to book.");
        }
        if (items.size() > MAX_ROWS) {
            throw new BusinessRuleException("At most " + MAX_ROWS + " shipments at a time.");
        }
        List<BookResult> results = new ArrayList<>();
        for (BookItem item : items) {
            try {
                // The key is derived from the quote, so confirming the same sheet twice cannot book a row twice.
                BookingView v = booking.book(item.quoteId(), item.optionId(), "bulk-" + item.quoteId());
                boolean booked = "BOOKED".equals(v.status());
                // Booked without a shipment number (a pickup request the branch numbers later): keep the reason the booking gave.
                String note = !booked ? message(v)
                        : (v.trackingNumber() == null || v.trackingNumber().isBlank()) && v.message() != null ? v.message() : "Booked";
                results.add(new BookResult(item.row(), booked, v.status(), v.trackingNumber(), v.bookingReference(), note, v.bookingId()));
            } catch (ApiException e) {
                results.add(new BookResult(item.row(), false, "FAILED", null, null, e.getMessage(), null));
            } catch (RuntimeException e) {
                log.error("Bulk booking row {} failed", item.row(), e);
                results.add(new BookResult(item.row(), false, "FAILED", null, null, "Could not book this shipment.", null));
            }
        }
        return results;
    }

    private static String message(BookingView v) {
        return v.message() != null ? v.message() : "Not booked (" + v.status() + ").";
    }

    // ------------------------------------------------------------------ rows

    /** Re-checks one row after the customer edited it on screen: the same checks and pricing as the upload. */
    public PreviewRow checkRow(int rowNo, Map<String, String> edited) {
        Map<String, String> v = new LinkedHashMap<>();
        for (String h : COLUMNS) {
            v.put(h, edited == null || edited.get(h) == null ? "" : edited.get(h).trim());
        }
        return previewRow(rowNo, v, contact());
    }

    private PreviewRow previewRow(int rowNo, Map<String, String> raw, Contact contact) {
        Map<String, String> v = new LinkedHashMap<>();
        for (String h : COLUMNS) {
            v.put(h, raw.get(h) == null ? "" : raw.get(h));
        }
        String dName = v.get("Delivery Name");
        String dPin = v.get("Delivery Pincode");
        String mode = blank(v.get("Payment Mode (PREPAID/COD/TOPAY)")) ? "PREPAID" : v.get("Payment Mode (PREPAID/COD/TOPAY)").toUpperCase(Locale.ROOT);
        BigDecimal weight = null;
        try {
            weight = decimal(v.get("Weight (kg)"), "Weight");
                        require(v, "Delivery Name", "Delivery name");
            phone(v.get("Delivery Phone"), "Delivery phone");
            require(v, "Delivery Address", "Delivery address");
            String ucode = blank(v.get(U_CODE)) ? null : v.get(U_CODE).trim();
            if (ucode != null && ucode.length() > MAX_UCODE) {
                throw new BusinessRuleException("U Code must be at most " + MAX_UCODE + " characters.");
            }
            String shipmentNo = shipmentNo(v.get(SHIPMENT_NO));
            // CREDIT / TBB (To Be Billed): a Credit customer's own billing. It is booked like PREPAID, which for a Credit customer is
            // never taken from the wallet but billed on the invoice; the row keeps showing CREDIT.
            boolean onCredit = "CREDIT".equals(mode) || "TBB".equals(mode);
            if (onCredit && !contact.credit()) {
                throw new BusinessRuleException("CREDIT / TBB is only for credit accounts. Use PREPAID, COD or TOPAY.");
            }
            String pricedMode = onCredit ? "PREPAID" : mode;
            PackageInput pkg = new PackageInput(weight, DEFAULT_DIMENSION_CM, DEFAULT_DIMENSION_CM, DEFAULT_DIMENSION_CM, "CM",
                    blank(v.get("Packages")) ? 1 : integer(v.get("Packages"), "Packages"),
                    blank(v.get("Package Description")) ? "General goods" : v.get("Package Description"),
                    DEFAULT_DECLARED_VALUE, pricedMode,
                    "COD".equals(mode) && !blank(v.get(COD_AMOUNT)) ? decimal(v.get(COD_AMOUNT), "COD amount") : null, ucode,
                    shipmentNo);
            CompareCommand cmd = new CompareCommand(
                    new PartyInput(contact.name(), contact.phone(), contact.address(), contact.pincode(), contact.city(), contact.state()),
                    new PartyInput(dName, v.get("Delivery Phone"), v.get("Delivery Address"), dPin, city(dPin), state(dPin)),
                    pkg, null, null, yesNo(v.get(INSTALLATION), "Installation Required"));
            BulkQuote q = comparison.compareForBulk(cmd);
            if (q.optionId() == null) {
                String why = q.view().unavailable().stream().map(u -> u.providerName() + ": " + u.reason()).findFirst()
                        .orElse("No courier is available for this shipment.");
                return failed(rowNo, dName, dPin, weight, mode, why, v);
            }
            OptionView o = q.view().options().stream().filter(x -> x.optionId().equals(q.optionId())).findFirst().orElseThrow();
            return new PreviewRow(rowNo, dName, dPin, weight, mode, true, null, q.view().quoteId(), o.optionId(), o.providerCode(),
                    o.providerName(), o.serviceName(), q.basis(), o.totalAmount(), v, numberWarning(o.providerCode(), mode, contact));
        } catch (ApiException e) {
            return failed(rowNo, dName, dPin, weight, mode, e.getMessage(), v);
        } catch (RuntimeException e) {
            log.warn("Bulk preview row {} failed", rowNo, e);
            return failed(rowNo, dName, dPin, weight, mode, "This row could not be priced.", v);
        }
    }

    /**
     * Why this OCCPL Network row would be booked without a shipment number (no branch takes bookings at the pickup pincode or the
     * customer's home branch, or the company's set-up refuses it); null when it gets one, or for any other courier. The row stays
     * bookable — it becomes a pickup request the branch numbers on collection — but the customer sees why before confirming.
     */
    String numberWarning(String providerCode, String mode, Contact contact) {
        if (numberCheck == null || !OCCPL_NETWORK.equals(providerCode)) {
            return null;
        }
        try {
            com.courier.modules.customerportal.application.ActingCustomer acting = resolver.require();
            return numberCheck.whyNoShipmentNumber(acting.companyId(), acting.customerId(), contact.pincode(), mode, null)
                    .map(why -> "No shipment number at booking: " + why + ". It will be a pickup request; the branch issues the "
                            + "number when it collects the parcel.")
                    .orElse(null);
        } catch (RuntimeException e) {
            log.warn("Could not check whether bulk row would get a shipment number", e);
            return null;
        }
    }

    /** City and state of the delivery pincode from the pincode master (couriers such as Delhivery need them; the sheet does not ask). */
    String city(String pincode) {
        return geography(pincode).map(g -> !blank(g.cityName()) ? g.cityName() : g.districtName()).orElse(null);
    }

    String state(String pincode) {
        return geography(pincode).map(com.courier.modules.master.application.PincodeGeography::stateName).orElse(null);
    }

    private java.util.Optional<com.courier.modules.master.application.PincodeGeography> geography(String pincode) {
        try {
            return pincode == null ? java.util.Optional.empty() : pincodes.geography(pincode.trim());
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    private static PreviewRow failed(int row, String name, String pin, BigDecimal weight, String mode, String error,
                                     Map<String, String> fields) {
        return new PreviewRow(row, name, pin, weight, mode, false, error, null, null, null, null, null, null, null, fields, null);
    }

    private static void require(Map<String, String> v, String key, String label) {
        if (blank(v.get(key))) {
            throw new BusinessRuleException(label + " is required.");
        }
    }

    private static void phone(String raw, String label) {
        if (raw == null || !raw.replaceAll("[\\s+-]", "").matches("(91)?[6-9]\\d{9}")) {
            throw new BusinessRuleException(label + " must be a 10-digit mobile number.");
        }
    }

    private static BigDecimal decimal(String raw, String label) {
        if (blank(raw)) {
            throw new BusinessRuleException(label + " is required.");
        }
        try {
            return new BigDecimal(raw.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            throw new BusinessRuleException(label + " must be a number.");
        }
    }

    private static int integer(String raw, String label) {
        BigDecimal d = decimal(raw, label);
        if (d.stripTrailingZeros().scale() > 0) {
            throw new BusinessRuleException(label + " must be a whole number.");
        }
        return d.intValue();
    }

    /** The sheet's Shipment No: blank = generated; otherwise checked like a typed one on a staff booking. */
    private String shipmentNo(String raw) {
        if (blank(raw)) {
            return null;
        }
        String no = raw.trim();
        if (no.length() > MAX_SHIPMENT_NO) {
            throw new BusinessRuleException("Shipment No must be at most " + MAX_SHIPMENT_NO + " characters.");
        }
        if (!SHIPMENT_NO_CHARS.matcher(no).matches()) {
            throw new BusinessRuleException("Shipment No may use only letters, digits, - and /.");
        }
        if (shipments != null && shipments.isShipmentNumberInUse(resolver.require().companyId(), no)) {
            throw new BusinessRuleException("Shipment No " + no + " is already in use.");
        }
        return no;
    }

    private static boolean yesNo(String raw, String label) {
        if (blank(raw)) {
            return false;
        }
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if (t.equals("YES") || t.equals("Y")) {
            return true;
        }
        if (t.equals("NO") || t.equals("N")) {
            return false;
        }
        throw new BusinessRuleException(label + " must be YES or NO.");
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    // ------------------------------------------------------------------ sheet

    /** The data rows keyed by heading (plus "#" = the row number in the sheet); fully blank rows are skipped. */
    private List<Map<String, String>> read(InputStream file, int limit) {
        DataFormatter fmt = new DataFormatter();
        try (Workbook wb = new XSSFWorkbook(file)) {
            Sheet sheet = wb.getSheetAt(0);
            Row head = sheet.getRow(0);
            if (head == null) {
                throw new BusinessRuleException("The first row must hold the column headings. Download the template.");
            }
            Map<Integer, String> cols = new HashMap<>();
            for (Cell c : head) {
                String t = fmt.formatCellValue(c).trim();
                if ("Contents".equalsIgnoreCase(t) || "Description".equalsIgnoreCase(t)) {
                    t = "Package Description"; // the column's earlier names: sheets made from an older template still work
                }
                for (String known : COLUMNS) {
                    if (known.equalsIgnoreCase(t)) {
                        cols.put(c.getColumnIndex(), known);
                    }
                }
            }
            if (!cols.values().containsAll(java.util.Arrays.asList(HEADERS))) {
                throw new BusinessRuleException("The column headings do not match the template. Download the template again and use it as is.");
            }
            List<Map<String, String>> rows = new ArrayList<>();
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row r = sheet.getRow(i);
                if (r == null) continue;
                Map<String, String> m = new HashMap<>();
                boolean any = false;
                for (Map.Entry<Integer, String> e : cols.entrySet()) {
                    Cell c = r.getCell(e.getKey());
                    String val = c == null ? "" : fmt.formatCellValue(c).trim();
                    any |= !val.isEmpty();
                    m.put(e.getValue(), val);
                }
                if (!any) continue;
                for (String h : COLUMNS) {
                    m.putIfAbsent(h, "");
                }
                if (rows.size() >= limit) {
                    throw new BusinessRuleException("The sheet has more than " + limit + " shipments. Split it into smaller files.");
                }
                m.put("#", String.valueOf(i + 1));
                rows.add(m);
            }
            return rows;
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException) throw (ApiException) e;
            throw new BusinessRuleException("This file could not be read. Upload an Excel (.xlsx) file made from the template.");
        }
    }
}
