package com.courier.modules.shipment.application.report;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Staff MIS reports, laid out as the company's own MIS workbook (owner, 2026-12-08): one row per shipment booked in the
 * date range, columns exactly as the sample sheet. Read-only SQL across the shipment, charge, item, e-way bill, invoice,
 * user, branch and master tables.
 *
 * <p>Who sees what: the company admin and finance, every shipment of the company; a branch user (placed in a branch), the shipments
 * their branch booked, delivers, holds or is next in line for, as on the shipment list. Delivery people and customers
 * have no access.
 */
@Service
@RequiredArgsConstructor
public class StaffMisReportService {

    static final int MAX_PAGE = 200;
    static final int MAX_EXPORT = 50_000;
    static final int MAX_DAYS = 366;
    /** Values listed under a heading, and the most one filter may name. */
    static final int MAX_VALUES = 500;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    /** Signed-in company staff: not a delivery person, driver or customer. */
    public static final String STAFF = "isAuthenticated() and !hasRole('" + Roles.DELIVERY_PERSON + "') and !hasRole('"
            + Roles.DRIVER + "') and !hasRole('" + Roles.CUSTOMER + "')";

    private final NamedParameterJdbcTemplate jdbc;
    /** Blanks credit (To Be Billed) amounts for users below company admin; absent in plain unit tests. */
    private com.courier.modules.shipment.application.CreditAmountPolicy creditAmounts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCreditAmounts(com.courier.modules.shipment.application.CreditAmountPolicy creditAmounts) {
        this.creditAmounts = creditAmounts;
    }

    private boolean hideCredit() {
        return creditAmounts != null && creditAmounts.restrictsCurrentUser();
    }

    /** Money columns a credit row still shows to everyone: what the goods are worth and the COD to collect, not charges. */
    static final java.util.Set<String> NOT_CHARGES = java.util.Set.of("cod", "codAmount", "invoiceValue", "valueCargo");

    /** The reports, one per sheet of the sample workbook. UNBILLED is the Account MIS of only the business customers'
     *  shipments that are on no invoice yet (company admin only), to choose from and bill. NEW_ACCOUNT and NEW_BOOKING are
     *  the owner's own layouts of 2026-12-30 (New Account MIS, New Shipment Booking), beside the first three. */
    public enum Report { MIS, ACCOUNT, SHIPMENT, UNBILLED, NEW_ACCOUNT, NEW_BOOKING }

    /** {@code type}: text, date, number or money, for alignment and Excel formatting. */
    public record Column(String key, String header, String type) {
    }

    /** {@code columns}: column key to the filter set on its heading (any of the three sheets). */
    public record Filter(LocalDate from, LocalDate to, UUID branchId, UUID businessCustomerId, boolean includeCancelled,
                         Map<String, ColumnFilter> columns) {
        public Filter(LocalDate from, LocalDate to, UUID branchId, UUID businessCustomerId, boolean includeCancelled) {
            this(from, to, branchId, businessCustomerId, includeCancelled, Map.of());
        }
    }

    /**
     * A heading's filter, as in Excel: the cell contains {@code contains} (when given), and is one of {@code values} or,
     * with {@code exclude}, none of them. Values are those {@link #values} returns; an empty one stands for blank cells.
     */
    public record ColumnFilter(String contains, boolean exclude, List<String> values) {
    }

    public record ColumnValue(String value, long count) {
    }

    /** {@code more}: there are further values than the {@value #MAX_VALUES} listed. */
    public record ColumnValues(List<ColumnValue> values, boolean more) {
    }

    /** A shipment of the UNBILLED report that can be billed. {@code bookedOn}: the day billing counts it on (IST day it was entered). */
    public record Billable(UUID shipmentId, UUID customerId, String customer, LocalDate bookedOn, BigDecimal amount) {
    }

    /** Totals over the whole filtered range, not just the page: shipments, chargeable weight (kg), grand total and GST. */
    public record Summary(long shipments, BigDecimal weight, BigDecimal amount, BigDecimal gst) {
    }

    public record Table(String report, List<Column> columns, List<Map<String, Object>> rows, Summary summary, int page, int size,
                        long totalElements, int totalPages) {
    }

    // ------------------------------------------------------------------ the three sheets

    private static Column c(String key, String header, String type) {
        return new Column(key, header, type);
    }

    /** Sheet "MIS": one line per shipment for operations. */
    static final List<Column> MIS_COLUMNS = List.of(
            c("bookingDate", "Booking Date", "date"),
            c("awbNo", "Shipment No", "text"), c("customer", "Customer", "text"), c("consigner", "Consigner", "text"),
            c("pincode", "Pincode", "text"), c("consignee", "Consignee", "text"), c("fullAddress", "Full Address", "text"),
            c("receiverCity", "Receiver City", "text"), c("district", "District", "text"),
            c("receiverPincode", "Receiver Pincode", "text"), c("state", "State", "text"), c("mode", "Mode", "text"),
            c("payMode", "Pay Mode", "text"), c("billGenerated", "Bill Generated", "text"), c("amount", "Amount", "money"),
            c("nop", "NOP", "int"), c("actualWeight", "Actual Weight", "number"), c("volumetricWeight", "Volumetric Weight", "number"),
            c("chargeableWeight", "Chargeable Weight", "number"), c("branchName", "Branch Name", "text"),
            c("user", "User", "text"), c("ewayNo", "Eway No", "text"), c("forwardingNo", "Forwarding No", "text"),
            c("forwarderName", "Forwarder Name", "text"));

    /** Sheet "account mis": every charge head, the GST split and the invoice, for accounts. Differs from the sample by request
     *  (2026-12-08): no Network column, and To Be Billed reads Credit in Bill Type. */
    static final List<Column> ACCOUNT_COLUMNS = List.of(
            c("srNo", "SrNo", "int"), c("date", "Booking Date", "date"), c("awb", "Shipment No", "text"), c("invoiceNo", "Invoice No", "text"),
            c("mode", "Mode", "text"), c("type", "Type", "text"), c("fwdNo", "FWD No.", "text"), c("forwarderName", "Forwarder Name", "text"),
            c("origin", "Orgin", "text"), c("destination", "Destination", "text"), c("district", "District", "text"),
            c("customer", "Customer", "text"),
            c("consigner", "Consigner", "text"), c("consignee", "Consignee", "text"), c("senderAddress", "Sender Address", "text"),
            c("receiverAddress", "Receiver Address", "text"), c("fullAddress", "Receiver Full Address", "text"),
            c("senderPincode", "Sender Pincode", "text"),
            c("receiverPincode", "Receiver Pincode", "text"), c("state", "State", "text"),
            c("nop", "NOP", "int"), c("actualWeight", "Actual Weight", "number"), c("volumetricWeight", "Volumetric Weight", "number"),
            c("chargeableWeight", "Chargeable Weight", "number"),
            c("billType", "Bill Type", "text"), c("status", "Status", "text"), c("deliveryDate", "Delivery Date", "date"),
            c("eddDate", "EDD Date", "date"), c("freight", "Freight", "money"), c("handlingCharge", "Handling Charge", "money"),
            c("pickupCharge", "Pickup Charge", "money"), c("odaCharge", "ODA Charge", "money"),
            c("deliveryCharge", "Delivery Charge", "money"), c("insurance", "Insurancee", "money"), c("cod", "COD", "money"),
            c("awbCh", "AWB Ch", "money"), c("otherCh", "Other Ch", "money"), c("greenTax", "Green Tax", "money"),
            c("apptCh", "Appt Ch", "money"), c("reversePickup", "Reverse Pickup", "money"), c("labourCh", "Labour Ch", "money"),
            c("valueCargo", "Value Cargo", "money"), c("specialVehicle", "Special Vehicle", "money"),
            c("fovCharges", "Fov Charges", "money"), c("total", "Total", "money"), c("fuelSurcharge", "Fuel Surcharge", "money"),
            c("subTotal", "Sub Total", "money"), c("cgst", "CGST Tax", "money"), c("sgst", "SGST Tax", "money"),
            c("igst", "IGST Tax", "money"), c("grandTotal", "Grand Total", "money"), c("branch", "Branch", "text"));

    /** Sheet "shipment report": pickup, delivery, parcels and sizes, as a customer would want them. Differs from the sample
     *  by request (2026-12-08): Order ID is headed Shipment No, and the raw Dimension column is left out. */
    static final List<Column> SHIPMENT_COLUMNS = List.of(
            c("bookingDate", "Booking Date", "date"),
            c("invoiceDate", "Invoice Date", "date"), c("orderId", "Shipment No", "text"), c("referenceId", "Reference ID", "text"),
            c("forwardingNumber", "Forwarding Number", "text"), c("forwarderName", "Forwarder Name", "text"), c("customerName", "Customer Name", "text"),
            c("pickupAddress", "Pickup Address", "text"), c("pickupCity", "Pickup City", "text"), c("fromPincode", "From Pincode", "text"),
            c("pickupContact", "Pickup Contact", "text"), c("consigneeName", "Consignee Name", "text"),
            c("deliveryAddress", "Delivery Address", "text"), c("fullAddress", "Delivery Full Address", "text"),
            c("deliveryCity", "Delivery City", "text"), c("district", "District", "text"),
            c("toPincode", "To Pincode", "text"), c("state", "State", "text"), c("deliveryContact", "Delivery Contact", "text"),
            c("paymentMethod", "Payment Method", "text"), c("parcelType", "Parcel Type", "text"),
            c("packageDescription", "Package Description", "text"), c("modeOfDelivery", "Mode of Delivery", "text"),
            c("noOfParcels", "No of Parcels", "int"), c("actualWeight", "Actual Weight", "number"), c("volumetricWeight", "Volumetric Weight", "number"),
            c("chargeableWeight", "Chargeable Weight", "number"),
            c("lxwxh", "LxWxH", "text"), c("invoiceValue", "Invoice Value", "money"),
            c("rate", "Rate", "money"), c("discount", "Discount", "money"), c("status", "Status", "text"),
            c("timeToDeliver", "Time to Deliver", "text"), c("deliveryPerson", "Delivery Person", "text"), c("branch", "Branch", "text"),
            c("outscanDate", "Outscan Date", "datetime"), c("updationDate", "Updation Date", "datetime"));

    /** What both reports of 2026-12-30 start with, headed as the owner's sample files. */
    private static final List<Column> NEW_COMMON = List.of(
            c("srNo", "Sr.No.", "int"), c("bookingDate", "Booking Date", "date"), c("awb", "Shipment No.", "text"),
            c("sender", "Sender", "text"), c("senderAddress", "Sender Address", "text"), c("senderCity", "Sender City", "text"),
            c("senderPincode", "Sender Pincode", "text"), c("senderMobile", "Sender Mobile", "text"),
            c("receiver", "Receiver", "text"), c("fullAddress", "Full Address", "text"), c("destination", "Destination", "text"),
            c("district", "District", "text"), c("state", "Destination State", "text"), c("receiverPincode", "Dest. Pincode", "text"),
            c("receiverMobile", "Receiver Mobile", "text"), c("bookingBranch", "Booking Branch", "text"),
            c("user", "User Name", "text"), c("deliveryBranch", "Delivery Branch", "text"),
            c("deliveryPerson", "Delivery Person", "text"), c("forwardingNo", "Forwarder No.", "text"),
            c("forwarderName", "Forwarder Name", "text"), c("status", "Status", "text"),
            c("remark", "Remark", "text"), c("deliveredOn", "Delivered On", "datetime"), c("eddDate", "EDD Date", "date"),
            c("payMode", "Pay Mode", "text"), c("toPayAmount", "Topay Amt", "money"), c("codAmount", "Cod Amt", "money"),
            c("mode", "Dispatch Mode", "text"), c("type", "Type", "text"), c("product", "Product Discription", "text"),
            c("refNo", "Ref No", "text"), c("invoiceValue", "Invoice Value", "money"), c("qty", "Qty", "int"));

    /** "New Account MIS": the booking columns, the weights and sizes, then every charge head as in the Account MIS. */
    static final List<Column> NEW_ACCOUNT_COLUMNS = concat(NEW_COMMON, List.of(
            c("actualWeight", "Actual Wt. (kg)", "number"), c("chargeableWeight", "Chargeable Wt. (kg)", "number"),
            c("billingWeight", "Billing Wt. (Kg)", "number"), c("lxwxh", "L x B x H (cm)", "text")),
            ACCOUNT_COLUMNS.subList(keyAt(ACCOUNT_COLUMNS, "freight"), keyAt(ACCOUNT_COLUMNS, "grandTotal") + 1));

    /** "New Shipment Booking": the booking columns and the weight billed. */
    static final List<Column> NEW_BOOKING_COLUMNS = concat(NEW_COMMON, List.of(c("billingWeight", "Billing Wt", "number")));

    @SafeVarargs
    private static List<Column> concat(List<Column>... parts) {
        return Arrays.stream(parts).flatMap(List::stream).toList();
    }

    private static int keyAt(List<Column> cols, String key) {
        return cols.stream().map(Column::key).toList().indexOf(key);
    }

    private static final String CUSTOMER = "COALESCE(NULLIF(TRIM(cu.company_name), ''), NULLIF(TRIM(CONCAT_WS(' ', cu.first_name, cu.last_name)), ''))";
    private static final String NOP = "(SELECT COALESCE(SUM(i.quantity), 0) FROM shipment_items i WHERE i.shipment_id = s.id AND i.deleted = FALSE)";
    private static final String FORWARDING_NO = "COALESCE(NULLIF(s.forwarder_number, ''), NULLIF(s.forward_awb, ''), NULLIF(m.forwarding_number, ''))";
    private static final String DRS_CO_LOADER = """
            (SELECT dc.name FROM delivery_assignment da JOIN co_loaders dc ON dc.id = da.co_loader_id
              WHERE da.shipment_id = s.id AND da.deleted = FALSE ORDER BY da.assigned_at DESC LIMIT 1)""";
    /**
     * The outside courier the shipment was forwarded to, for the number above. A number of our own (typed on the DRS or the
     * tracking page): the courier Shipway tracks it with, else the DRS's co-loader, else the courier its delivery user stands
     * for ("Dns Bluedart"), as the tracking page names it. Otherwise the courier partner booked at the hub, an international
     * booking's courier, then the manifest's or the DRS's co-loader. An ordinary delivery person is never a forwarder.
     */
    private static final String FORWARDER_NAME = "COALESCE(CASE WHEN COALESCE(s.forwarder_number, '') <> '' THEN COALESCE("
            + """
            (SELECT NULLIF(TRIM(t.courier), '') FROM shipway_tracking t
              WHERE t.company_id = s.company_id AND t.shipment_id = s.id AND t.deleted = FALSE LIMIT 1), """
            + DRS_CO_LOADER + ", "
            + """
            (SELECT NULLIF(TRIM(uc.carrier_name), '') FROM delivery_assignment da
               JOIN shipway_user_couriers uc ON uc.company_id = da.company_id AND uc.user_id = da.delivery_user_id AND uc.deleted = FALSE
              WHERE da.shipment_id = s.id AND da.deleted = FALSE ORDER BY da.assigned_at DESC LIMIT 1)) END,"""
            + " NULLIF(s.forward_provider, ''), NULLIF(s.intl_courier_name, ''), cl.name, " + DRS_CO_LOADER + ")";
    private static final String INVOICE = """
            (SELECT v.%s FROM customer_invoice_lines l JOIN customer_invoices v ON v.id = l.invoice_id AND v.deleted = FALSE
              WHERE l.shipment_id = s.id AND l.deleted = FALSE ORDER BY v.invoice_date DESC LIMIT 1)""";
    private static final String DELIVERED_AT = "(SELECT MAX(da.delivered_at) FROM delivery_assignment da WHERE da.shipment_id = s.id AND da.deleted = FALSE)";
    /** CGST + SGST when the company and the customer are in one state, IGST otherwise, by the invoice's own rule: the GSTIN's
     *  state code, else the state's name (the company's GSTIN is the one the invoice prints). An unknown state, or a walk-in
     *  booking (no business customer), is taxed within the state. */
    private static final String SAME_STATE = "COALESCE("
            + com.courier.modules.customerbilling.application.InvoiceTax.stateCodeSql("cu.gst_number", "cu.billing_state") + " = "
            + com.courier.modules.customerbilling.application.InvoiceTax.stateCodeSql(
                    "COALESCE(NULLIF(TRIM(cis.gst_number), ''), co.gst_number)", "co.state") + ", TRUE)";

    /** The delivery pincode's state, from the pincode master sheet. */
    private static final String STATE = "(SELECT ps.state FROM pincode_master_sheet ps WHERE ps.pincode = s.delivery_pincode ORDER BY ps.row_no LIMIT 1)";
    /** The delivery district: from the shipment's delivery area, else from its delivery pincode's area (location masters). */
    private static final String DISTRICT = """
            COALESCE(
              (SELECT d.name FROM master_areas a JOIN master_cities ci ON ci.id = a.city_id JOIN master_districts d ON d.id = ci.district_id
                WHERE a.id = s.destination_area_id),
              (SELECT d.name FROM master_pincodes p JOIN master_areas a ON a.id = p.area_id JOIN master_cities ci ON ci.id = a.city_id
                 JOIN master_districts d ON d.id = ci.district_id
                WHERE p.code = s.delivery_pincode AND p.deleted = FALSE ORDER BY p.created_at LIMIT 1))""";
    /** Columns holding a city as the booking saved it, shown in one spelling. */
    static final java.util.Set<String> CITIES = java.util.Set.of("receiverCity", "origin", "destination", "pickupCity", "deliveryCity", "senderCity");
    private static final String TO_CITY = com.courier.modules.shipment.domain.DestinationCity.SQL;
    /** The receiver's whole address in one cell: street, city (unless the street is only its name), district (unless it is
     *  the city), state and pincode (once). */
    private static final String FULL_ADDRESS = "CONCAT_WS(', ', NULLIF(TRIM(s.receiver_address), ''), NULLIF(NULLIF(TRIM(s.to_city), ''), TRIM(s.receiver_address)), "
            + "NULLIF(" + DISTRICT + ", s.to_city), " + STATE + ", CASE WHEN COALESCE(s.receiver_address, '') LIKE CONCAT('%', s.delivery_pincode, '%') "
            + "THEN NULL ELSE s.delivery_pincode END)";
    private static final String USER = "COALESCE(NULLIF(TRIM(u.display_name), ''), NULLIF(TRIM(CONCAT_WS(' ', u.first_name, u.last_name)), ''), u.username)";
    /**
     * The GST of a shipment: what the booking was charged. A business customer's booking without any (made before bookings
     * carried the customer's GST) shows what its invoice adds: the invoice's own GST %, else the customer's, else the
     * company's Credit customer GST %.
     */
    private static final String GST = "(CASE WHEN COALESCE(c.gst_amount, 0) <> 0 OR s.business_customer_id IS NULL"
            + " THEN COALESCE(c.gst_amount, 0) ELSE ROUND(GREATEST(COALESCE(c.net_amount, 0), 0)"
            + " * COALESCE(" + INVOICE.formatted("gst_percent") + ", cu.gst_percentage, csc.customer_gst_percentage, 18) / 100, 2) END)";
    /** The booking's net amount, with the GST above when the booking did not have it yet. */
    private static final String GRAND_TOTAL = "(c.net_amount + " + GST + " - COALESCE(c.gst_amount, 0))";

    /**
     * The clerk's Charges Master lines of a shipment ({@code shipment_booking_charges}), one sum per code, joined as {@code bl}.
     * Booking stores those lines inside {@code shipment_charges.other_charges} (COD apart — that is {@code cod_charge}), together
     * with the customer's own fuel surcharge (line FUEL); the Account MIS takes each back out of Other Ch into its own column.
     * LATERAL, so each shipment sums only its own lines through the (company_id, shipment_id) index.
     */
    static final String BOOKING_LINES = """
            LEFT JOIN LATERAL (SELECT
                COALESCE(SUM(CASE WHEN x.charge_code = 'HANDLING' THEN x.amount END), 0) AS handling,
                COALESCE(SUM(CASE WHEN x.charge_code = 'PICKUP' THEN x.amount END), 0) AS pickup,
                COALESCE(SUM(CASE WHEN x.charge_code = 'DELIVERY' THEN x.amount END), 0) AS delivery,
                COALESCE(SUM(CASE WHEN x.charge_code = 'AWB' THEN x.amount END), 0) AS awb,
                COALESCE(SUM(CASE WHEN x.charge_code = 'GREEN_TAX' THEN x.amount END), 0) AS green_tax,
                COALESCE(SUM(CASE WHEN x.charge_code IN ('REVERSE_PICKUP', 'REVERSE_PACKING') THEN x.amount END), 0) AS reverse_pickup,
                COALESCE(SUM(CASE WHEN x.charge_code = 'INSURANCE' THEN x.amount END), 0) AS insurance,
                COALESCE(SUM(CASE WHEN x.charge_code = 'APPOINTMENT' THEN x.amount END), 0) AS appointment,
                COALESCE(SUM(CASE WHEN x.charge_code = 'FUEL' THEN x.amount END), 0) AS fuel
              FROM shipment_booking_charges x
              WHERE x.company_id = s.company_id AND x.shipment_id = s.id AND x.deleted = FALSE) bl ON TRUE
            """;
    /** The lines that have a column of their own, taken out of Other Ch (Other, To-Pay and Installation lines stay there). */
    private static final String LINES_MOVED = "(bl.handling + bl.pickup + bl.delivery + bl.awb + bl.green_tax + bl.reverse_pickup"
            + " + bl.insurance + bl.appointment + bl.fuel)";
    /** FOV: with Insurance Applicable ticked the shipment's insurance charge is the FOV amount, not the tariff insurance. */
    private static final String FOV = "IF(s.insurance_applicable, COALESCE(c.insurance_charge, 0), 0)";
    private static final String CHARGES_TOTAL = "c.freight + c.handling_charge + c.oda_charge + c.door_delivery_charge + c.insurance_charge"
            + " + c.cod_charge + c.other_charges + c.applicable_charges + c.to_pay_charge + c.appointment_delivery_charge";

    /** What each MIS column shows; its heading's filter works on the same expression. */
    private static final Map<String, String> MIS_CELLS = Map.ofEntries(
            Map.entry("bookingDate", "s.booking_date"),
            Map.entry("awbNo", "s.shipment_number"),
            Map.entry("customer", CUSTOMER),
            Map.entry("consigner", "s.sender_name"),
            Map.entry("pincode", "s.pickup_pincode"),
            Map.entry("consignee", "s.receiver_name"),
            Map.entry("fullAddress", FULL_ADDRESS),
            Map.entry("receiverCity", TO_CITY),
            Map.entry("district", DISTRICT),
            Map.entry("receiverPincode", "s.delivery_pincode"),
            Map.entry("state", STATE),
            Map.entry("mode", "st.name"),
            Map.entry("payMode", "pm.name"),
            Map.entry("billGenerated", "CASE WHEN " + INVOICE.formatted("id") + " IS NULL THEN 'No' ELSE 'Yes' END"),
            Map.entry("amount", "c.net_amount"),
            Map.entry("actualWeight", "s.actual_weight"),
            Map.entry("volumetricWeight", "s.volumetric_weight"),
            Map.entry("chargeableWeight", "COALESCE(s.chargeable_weight, s.actual_weight)"),
            Map.entry("nop", NOP),
            Map.entry("branchName", "b.branch_name"),
            Map.entry("user", USER),
            Map.entry("ewayNo", """
                    (SELECT GROUP_CONCAT(e.eway_bill_number ORDER BY e.created_at SEPARATOR ', ') FROM eway_bill e
                      WHERE e.shipment_id = s.id AND e.deleted = FALSE AND e.eway_bill_number IS NOT NULL)"""),
            Map.entry("forwardingNo", FORWARDING_NO),
            Map.entry("forwarderName", FORWARDER_NAME));

    /** What each Account MIS column shows (SrNo is the row's place, not a cell); its heading's filter works on the same
     *  expression. CGST + SGST when in one state, IGST otherwise. */
    private static final Map<String, String> ACCOUNT_CELLS = Map.ofEntries(
            Map.entry("date", "s.booking_date"),
            Map.entry("awb", "s.shipment_number"),
            Map.entry("invoiceNo", INVOICE.formatted("invoice_number")),
            Map.entry("mode", "st.name"),
            Map.entry("type", "pt.name"),
            Map.entry("fwdNo", FORWARDING_NO),
            Map.entry("forwarderName", FORWARDER_NAME),
            Map.entry("origin", "s.from_city"),
            Map.entry("destination", TO_CITY),
            Map.entry("district", DISTRICT),
            Map.entry("customer", CUSTOMER),
            Map.entry("consigner", "s.sender_name"),
            Map.entry("consignee", "s.receiver_name"),
            Map.entry("senderAddress", "s.sender_address"),
            Map.entry("receiverAddress", "s.receiver_address"),
            Map.entry("fullAddress", FULL_ADDRESS),
            Map.entry("senderPincode", "s.pickup_pincode"),
            Map.entry("receiverPincode", "s.delivery_pincode"),
            Map.entry("state", STATE),
            Map.entry("actualWeight", "s.actual_weight"),
            Map.entry("volumetricWeight", "s.volumetric_weight"),
            Map.entry("chargeableWeight", "COALESCE(s.chargeable_weight, s.actual_weight)"),
            Map.entry("billType", "CASE WHEN pm.code = 'TBB' OR pm.name = 'To Be Billed' THEN 'Credit' ELSE pm.name END"),
            Map.entry("nop", NOP),
            Map.entry("status", "s.status"),
            Map.entry("deliveryDate", DELIVERED_AT),
            Map.entry("eddDate", "s.expected_delivery_date"),
            Map.entry("freight", "c.freight"),
            // Each charge in its own column (owner, 2026-12-15): the clerk's Charges Master lines come out of Other Ch.
            Map.entry("handlingCharge", "c.handling_charge + bl.handling"),
            Map.entry("pickupCharge", "bl.pickup"),
            Map.entry("odaCharge", "c.oda_charge"),
            Map.entry("deliveryCharge", "c.door_delivery_charge + bl.delivery"),
            Map.entry("insurance", "IF(s.insurance_applicable, 0, COALESCE(c.insurance_charge, 0)) + bl.insurance"),
            Map.entry("cod", "c.cod_charge"),
            Map.entry("awbCh", "bl.awb"),
            Map.entry("otherCh", "COALESCE(c.other_charges, 0) - " + LINES_MOVED
                    + " + COALESCE(c.applicable_charges, 0) + COALESCE(c.to_pay_charge, 0)"),
            Map.entry("greenTax", "bl.green_tax"),
            Map.entry("apptCh", "c.appointment_delivery_charge + bl.appointment"),
            Map.entry("reversePickup", "bl.reverse_pickup"),
            Map.entry("labourCh", "0"),
            Map.entry("valueCargo", "0"),
            Map.entry("specialVehicle", "0"),
            Map.entry("fovCharges", FOV),
            // Total leaves out the customer's own fuel line, now shown under Fuel Surcharge: Sub Total is unchanged.
            Map.entry("total", CHARGES_TOTAL + " - bl.fuel"),
            Map.entry("fuelSurcharge", "c.fuel_charge + bl.fuel"),
            Map.entry("subTotal", CHARGES_TOTAL + " + c.fuel_charge - c.discount_amount"),
            Map.entry("cgst", "ROUND(" + GST + " * IF(" + SAME_STATE + ", 1, 0) / 2, 2)"),
            Map.entry("sgst", "ROUND(" + GST + " * IF(" + SAME_STATE + ", 1, 0) / 2, 2)"),
            Map.entry("igst", "ROUND(" + GST + " * IF(" + SAME_STATE + ", 0, 1), 2)"),
            Map.entry("grandTotal", GRAND_TOTAL),
            Map.entry("branch", "b.branch_name"));

    /** What each Shipment report column shows; its heading's filter works on the same expression. */
    private static final Map<String, String> SHIPMENT_CELLS = Map.ofEntries(
            Map.entry("bookingDate", "s.booking_date"),
            Map.entry("state", STATE),
            Map.entry("invoiceDate", INVOICE.formatted("invoice_date")),
            Map.entry("orderId", "s.shipment_number"),
            Map.entry("referenceId", "COALESCE(NULLIF(s.u_code, ''), NULLIF(s.legacy_order_id, ''), NULLIF(s.forward_order_ref, ''))"),
            Map.entry("forwardingNumber", FORWARDING_NO),
            Map.entry("forwarderName", FORWARDER_NAME),
            Map.entry("customerName", CUSTOMER),
            Map.entry("pickupAddress", "s.sender_address"),
            Map.entry("pickupCity", "s.from_city"),
            Map.entry("fromPincode", "s.pickup_pincode"),
            Map.entry("pickupContact", "s.sender_contact"),
            Map.entry("consigneeName", "s.receiver_name"),
            Map.entry("deliveryAddress", "s.receiver_address"),
            Map.entry("fullAddress", FULL_ADDRESS),
            Map.entry("district", DISTRICT),
            Map.entry("deliveryCity", TO_CITY),
            Map.entry("toPincode", "s.delivery_pincode"),
            Map.entry("deliveryContact", "s.receiver_contact"),
            Map.entry("paymentMethod", "pm.name"),
            Map.entry("parcelType", "pt.name"),
            Map.entry("packageDescription", """
                    (SELECT GROUP_CONCAT(DISTINCT i.item_name ORDER BY i.item_name SEPARATOR ', ') FROM shipment_items i
                      WHERE i.shipment_id = s.id AND i.deleted = FALSE AND COALESCE(i.item_name, '') <> '')"""),
            Map.entry("modeOfDelivery", "st.name"),
            Map.entry("noOfParcels", NOP),
            Map.entry("actualWeight", "s.actual_weight"),
            Map.entry("volumetricWeight", "s.volumetric_weight"),
            Map.entry("chargeableWeight", "s.chargeable_weight"),
            Map.entry("lxwxh", """
                    (SELECT GROUP_CONCAT(CONCAT(TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM i.length_cm)), 'x',
                                                TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM i.width_cm)), 'x',
                                                TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM i.height_cm)))
                                         ORDER BY i.created_at, i.id SEPARATOR ', ')
                       FROM shipment_items i WHERE i.shipment_id = s.id AND i.deleted = FALSE
                        AND (i.length_cm > 0 OR i.width_cm > 0 OR i.height_cm > 0))"""),
            Map.entry("invoiceValue", "s.invoice_value"),
            Map.entry("rate", "c.freight"),
            Map.entry("discount", "c.discount_amount"),
            Map.entry("status", "s.status"),
            Map.entry("timeToDeliver", "CASE WHEN st.delivery_days IS NULL THEN NULL ELSE CONCAT(st.delivery_days, ' Days') END"),
            Map.entry("deliveryPerson", """
                    (SELECT COALESCE(NULLIF(TRIM(du.display_name), ''), NULLIF(TRIM(CONCAT_WS(' ', du.first_name, du.last_name)), ''), du.username)
                       FROM delivery_assignment da JOIN users du ON du.id = da.delivery_user_id
                      WHERE da.shipment_id = s.id AND da.deleted = FALSE ORDER BY da.assigned_at DESC LIMIT 1)"""),
            Map.entry("branch", "b.branch_name"),
            Map.entry("outscanDate", """
                    COALESCE((SELECT MAX(hc.changed_at) FROM shipment_status_history hc WHERE hc.shipment_id = s.id
                       AND hc.status = 'DISPATCHED' AND hc.date_correction = TRUE AND hc.superseded = FALSE AND hc.deleted = FALSE),
                      m.dispatched_at)"""),
            Map.entry("updationDate", "s.updated_at"));

    /**
     * What each column of New Account MIS and New Shipment Booking shows: the same figures as the Account MIS and the Shipment
     * Report wherever they have the column, so the reports agree. Billing Wt is the weight charged; Chargeable Wt is the same
     * but for a customer's minimum weight, which only raises the billing weight. Remark is what was noted at the delivery, or
     * why the shipment is undelivered.
     */
    private static final Map<String, String> NEW_CELLS = newCells();

    private static Map<String, String> newCells() {
        Map<String, String> m = new java.util.HashMap<>(ACCOUNT_CELLS);
        m.putAll(Map.ofEntries(
                Map.entry("bookingDate", "s.booking_date"),
                Map.entry("sender", "s.sender_name"),
                Map.entry("senderCity", "s.from_city"),
                Map.entry("senderMobile", "s.sender_contact"),
                Map.entry("receiver", "s.receiver_name"),
                Map.entry("receiverMobile", "s.receiver_contact"),
                Map.entry("bookingBranch", "CONCAT(b.branch_name, ' (', b.branch_code, ')')"),
                Map.entry("user", USER),
                Map.entry("deliveryBranch", "(SELECT CONCAT(x.branch_name, ' (', x.branch_code, ')') FROM branches x WHERE x.id = s.delivery_branch_id)"),
                Map.entry("deliveryPerson", """
                        (SELECT COALESCE(NULLIF(TRIM(du.display_name), ''), NULLIF(TRIM(CONCAT_WS(' ', du.first_name, du.last_name)), ''), du.username,
                                         dc.name, dv.branch_name)
                           FROM delivery_assignment da LEFT JOIN users du ON du.id = da.delivery_user_id
                           LEFT JOIN co_loaders dc ON dc.id = da.co_loader_id LEFT JOIN branches dv ON dv.id = da.vendor_branch_id
                          WHERE da.shipment_id = s.id AND da.deleted = FALSE ORDER BY da.assigned_at DESC LIMIT 1)"""),
                Map.entry("forwardingNo", FORWARDING_NO),
                Map.entry("remark", """
                        CASE WHEN s.status = 'DELIVERED' THEN (SELECT NULLIF(TRIM(da.delivery_remarks), '') FROM delivery_assignment da
                               WHERE da.shipment_id = s.id AND da.deleted = FALSE ORDER BY da.assigned_at DESC LIMIT 1)
                             ELSE NULLIF(CONCAT_WS(': ', CONCAT(LEFT(s.undelivered_reason, 1), LOWER(REPLACE(SUBSTRING(s.undelivered_reason, 2), '_', ' '))),
                               NULLIF(TRIM(s.undelivered_note), '')), '') END"""),
                Map.entry("deliveredOn", DELIVERED_AT),
                Map.entry("payMode", ACCOUNT_CELLS.get("billType")),
                // What the receiver pays, as DeliveryCollectionService: To Pay the freight, COD its amount (else the freight),
                // and a credit booking only its collection amount.
                Map.entry("toPayAmount", "CASE WHEN pm.collect_at_delivery AND NOT pm.is_cash_on_delivery THEN c.net_amount END"),
                Map.entry("codAmount", "CASE WHEN (pm.is_cash_on_delivery OR pm.requires_credit_account) AND s.cod_amount > 0 THEN s.cod_amount"
                        + " WHEN pm.is_cash_on_delivery THEN c.net_amount END"),
                Map.entry("product", SHIPMENT_CELLS.get("packageDescription")),
                Map.entry("refNo", SHIPMENT_CELLS.get("referenceId")),
                Map.entry("invoiceValue", "s.invoice_value"),
                Map.entry("qty", NOP),
                Map.entry("chargeableWeight", "CASE WHEN s.min_weight_applied IS NULL THEN COALESCE(s.chargeable_weight, s.actual_weight)"
                        + " ELSE CEILING(GREATEST(s.actual_weight, COALESCE(s.volumetric_weight, 0))) END"),
                // A zone tariff FIXED slab bills its upper weight (V309): 10 kg in a 0.001–20 kg slab shows 20.
                Map.entry("billingWeight", "COALESCE(c.billing_weight, s.chargeable_weight, s.actual_weight)"),
                Map.entry("lxwxh", SHIPMENT_CELLS.get("lxwxh"))));
        return Map.copyOf(m);
    }

    /** SELECT of every column but SrNo (numbered as the rows are read). */
    private static String selectOf(List<Column> cols, Map<String, String> cells) {
        return cols.stream().filter(col -> cells.containsKey(col.key()))
                .map(col -> cells.get(col.key()) + " AS `" + col.key() + "`")
                .collect(Collectors.joining(",\n", "SELECT ", ",\nCOALESCE(pm.requires_credit_account, FALSE) AS `__credit`\n"));
    }

    private static final String MIS_SELECT = selectOf(MIS_COLUMNS, MIS_CELLS);
    private static final String ACCOUNT_SELECT = selectOf(ACCOUNT_COLUMNS, ACCOUNT_CELLS);
    /** No price yet, as the billing counts it: "rate pending", or brought from the old software without an amount. */
    private static final String WAITS_FOR_RATE =
            "(s.rate_pending OR (s.legacy_order_id IS NOT NULL AND COALESCE(c.net_amount, 0) = 0))";
    /** The Account MIS columns, plus what ticking a row needs: which shipment it is and whether it still waits for a rate. */
    private static final String UNBILLED_SELECT = ACCOUNT_SELECT + ", s.id AS `__id`, " + WAITS_FOR_RATE + " AS `__pending`\n";
    /** What the billing itself would take ({@code CustomerInvoiceGenerator}), and those still waiting for a rate. */
    private static final String UNBILLED_ONLY = " AND s.business_customer_id IS NOT NULL"
            + " AND NOT EXISTS (SELECT 1 FROM customer_invoice_lines l WHERE l.shipment_id = s.id AND l.deleted = FALSE)";
    private static final String SHIPMENT_SELECT = selectOf(SHIPMENT_COLUMNS, SHIPMENT_CELLS);

    private static final String NEW_ACCOUNT_SELECT = selectOf(NEW_ACCOUNT_COLUMNS, NEW_CELLS);
    private static final String NEW_BOOKING_SELECT = selectOf(NEW_BOOKING_COLUMNS, NEW_CELLS);

    static Map<String, String> cells(Report report) {
        return switch (report) {
            case NEW_ACCOUNT, NEW_BOOKING -> NEW_CELLS;
            case MIS -> MIS_CELLS;
            case ACCOUNT, UNBILLED -> ACCOUNT_CELLS;
            case SHIPMENT -> SHIPMENT_CELLS;
        };
    }

    private static final String FROM = """
            FROM shipments s
            LEFT JOIN shipment_charges c ON c.shipment_id = s.id AND c.deleted = FALSE
            LEFT JOIN customers cu ON cu.id = s.business_customer_id
            LEFT JOIN companies co ON co.id = s.company_id
            LEFT JOIN customer_invoice_settings cis ON cis.company_id = s.company_id AND cis.deleted = FALSE
            LEFT JOIN company_settings_config csc ON csc.company_id = s.company_id
            LEFT JOIN master_service_types st ON st.id = s.service_type_id
            LEFT JOIN master_payment_modes pm ON pm.id = s.payment_mode_id
            LEFT JOIN master_package_types pt ON pt.id = s.package_type_id
            LEFT JOIN branches b ON b.id = s.booking_branch_id
            LEFT JOIN users u ON u.id = s.created_by
            LEFT JOIN manifests m ON m.id = s.manifest_id
            LEFT JOIN co_loaders cl ON cl.id = m.co_loader_id
            """ + BOOKING_LINES;

    static List<Column> columns(Report report) {
        return switch (report) {
            case MIS -> MIS_COLUMNS;
            case ACCOUNT, UNBILLED -> ACCOUNT_COLUMNS;
            case SHIPMENT -> SHIPMENT_COLUMNS;
            case NEW_ACCOUNT -> NEW_ACCOUNT_COLUMNS;
            case NEW_BOOKING -> NEW_BOOKING_COLUMNS;
        };
    }

    private static String select(Report report) {
        return switch (report) {
            case MIS -> MIS_SELECT;
            case ACCOUNT -> ACCOUNT_SELECT;
            case UNBILLED -> UNBILLED_SELECT;
            case SHIPMENT -> SHIPMENT_SELECT;
            case NEW_ACCOUNT -> NEW_ACCOUNT_SELECT;
            case NEW_BOOKING -> NEW_BOOKING_SELECT;
        };
    }

    private static String sql(Report report, String where, String tail) {
        return select(report) + FROM + where + ORDER + tail;
    }

    static String sheetName(Report report) {
        return switch (report) {
            case MIS -> "MIS";
            case ACCOUNT -> "account mis";
            case UNBILLED -> "unbilled shipments";
            case SHIPMENT -> "shipment report";
            case NEW_ACCOUNT -> "new account mis";
            case NEW_BOOKING -> "new shipment booking";
        };
    }

    @Transactional(readOnly = true)
    @PreAuthorize(STAFF)
    public Table page(Report report, Filter filter, int page, int size) {
        int s = Math.min(MAX_PAGE, Math.max(1, size));
        int p = Math.max(0, page);
        Query q = query(report, filter);
        boolean hide = hideCredit();
        Summary summary = summary(report, q, hide);
        long total = summary.shipments();
        q.params.addValue("limit", s).addValue("offset", (long) p * s);
        List<Column> cols = columns(report);
        long first = (long) p * s;
        List<Map<String, Object>> rows = jdbc.query(sql(report, q.where, " LIMIT :limit OFFSET :offset"), q.params,
                (rs, i) -> {
                    Map<String, Object> r = row(rs, cols, first + i + 1, hide);
                    if (report == Report.UNBILLED) {
                        r.put("shipmentId", uuid(rs, "__id"));
                        r.put("ratePending", rs.getBoolean("__pending"));
                    }
                    return r;
                });
        return new Table(report.name(), cols, rows, summary, p, s, total, (int) Math.ceil(total / (double) s));
    }

    /** Every shipment of the UNBILLED report, on all its pages, that can be billed: those without a rate are left out. */
    @Transactional(readOnly = true)
    @PreAuthorize(STAFF)
    public List<Billable> billable(Filter filter) {
        Query q = query(Report.UNBILLED, filter);
        return jdbc.query("SELECT s.id AS id, s.business_customer_id AS customer_id, " + CUSTOMER + " AS customer,"
                        + " IF(s.legacy_order_id IS NULL, DATE(s.created_at + INTERVAL 330 MINUTE), s.booking_date) AS booked_on, c.net_amount AS amount " + FROM + q.where
                        + " AND NOT " + WAITS_FOR_RATE + ORDER, q.params,
                (rs, i) -> new Billable(uuid(rs, "id"), uuid(rs, "customer_id"), rs.getString("customer"),
                        rs.getDate("booked_on").toLocalDate(), money(zero(rs.getBigDecimal("amount")))));
    }

    /** The whole range as an .xlsx with the sample sheet's headers, at most {@value #MAX_EXPORT} rows. */
    @Transactional(readOnly = true)
    @PreAuthorize(STAFF)
    public byte[] export(Report report, Filter filter) {
        Query q = query(report, filter);
        boolean hide = hideCredit();
        long total = count(q);
        if (total > MAX_EXPORT) {
            throw new BusinessRuleException("%,d shipments match. Export at most %,d at a time: choose a shorter date range or a branch."
                    .formatted(total, MAX_EXPORT));
        }
        List<Column> cols = columns(report);
        List<Map<String, Object>> rows = jdbc.query(sql(report, q.where, ""), q.params, (rs, i) -> row(rs, cols, i + 1, hide));
        return workbook(sheetName(report), cols, rows);
    }

    /** {@code hideCredit}: the amount and GST totals leave out credit shipments, whose amounts this user does not see. */
    private Summary summary(Report report, Query q, boolean hideCredit) {
        boolean account = report == Report.ACCOUNT || report == Report.NEW_ACCOUNT;
        String charge = hideCredit ? "CASE WHEN COALESCE(pm.requires_credit_account, FALSE) THEN NULL ELSE %s END" : "%s";
        Summary sum = jdbc.queryForObject("SELECT COUNT(*) AS n, SUM(COALESCE(s.chargeable_weight, s.actual_weight)) AS w, SUM("
                + charge.formatted(account ? GRAND_TOTAL : "c.net_amount") + ") AS a, SUM(" + charge.formatted(account ? GST : "c.gst_amount") + ") AS g "
                + (account ? FROM : q.from("FROM shipments s LEFT JOIN shipment_charges c ON c.shipment_id = s.id AND c.deleted = FALSE"
                + " LEFT JOIN master_payment_modes pm ON pm.id = s.payment_mode_id")) + q.where, q.params,
                (rs, i) -> new Summary(rs.getLong("n"), zero(rs.getBigDecimal("w")).stripTrailingZeros(),
                        money(zero(rs.getBigDecimal("a"))), money(zero(rs.getBigDecimal("g")))));
        return sum == null ? new Summary(0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO) : sum;
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private long count(Query q) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) " + q.from("FROM shipments s") + q.where, q.params, Long.class);
        return n == null ? 0 : n;
    }

    private static final String ORDER = " ORDER BY s.booking_date, s.shipment_number";

    /** {@code allTables}: the condition reads report columns, so a count or sum needs every table the report does. */
    private record Query(String where, MapSqlParameterSource params, boolean allTables) {
        String from(String enough) {
            return allTables ? FROM : enough;
        }
    }

    private Query query(Report report, Filter f) {
        UUID companyId = CompanyContext.getCompanyId()
                .orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
        if (report == Report.UNBILLED && !SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)) {
            throw new AccessDeniedException("Only the company admin bills customers.");
        }
        if (f == null || f.from() == null || f.to() == null) {
            throw new BusinessRuleException("Choose a From and To date.");
        }
        if (f.to().isBefore(f.from())) {
            throw new BusinessRuleException("The To date is before the From date.");
        }
        if (ChronoUnit.DAYS.between(f.from(), f.to()) >= MAX_DAYS) {
            throw new BusinessRuleException("Choose at most %d days at a time.".formatted(MAX_DAYS));
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("companyId", bytes(companyId)).addValue("from", f.from()).addValue("to", f.to());
        StringBuilder where = new StringBuilder(
                " WHERE s.company_id = :companyId AND s.deleted = FALSE AND s.booking_date BETWEEN :from AND :to");
        if (report == Report.UNBILLED) {
            where.append(UNBILLED_ONLY);
        }
        if (!f.includeCancelled() || report == Report.UNBILLED) {
            where.append(" AND s.status <> 'CANCELLED'");
        }
        if (f.branchId() != null) {
            where.append(" AND s.booking_branch_id = :branchId");
            params.addValue("branchId", bytes(f.branchId()));
        }
        if (f.businessCustomerId() != null) {
            where.append(" AND s.business_customer_id = :customerId");
            params.addValue("customerId", bytes(f.businessCustomerId()));
        }
        UUID ownBranch = ownBranch(companyId);
        if (ownBranch != null) {
            where.append(" AND (s.booking_branch_id = :own OR s.delivery_branch_id = :own OR s.current_location_id = :own"
                    + " OR s.next_location_id = :own)");
            params.addValue("own", bytes(ownBranch));
        }
        Map<String, ColumnFilter> byColumn = f.columns() == null ? Map.of() : f.columns();
        int n = 0;
        for (Map.Entry<String, ColumnFilter> e : byColumn.entrySet()) {
            if (e.getValue() != null) {
                where.append(condition(report, column(report, e.getKey()), e.getValue(), "col" + n++, params));
            }
        }
        return new Query(where.toString(), params, !byColumn.isEmpty());
    }

    /** The different values of one column, for its heading's filter: those of the rows every other filter leaves, with how
     *  many rows have each; {@code contains} narrows the list. The column's own filter is not applied, as in Excel. */
    @Transactional(readOnly = true)
    @PreAuthorize(STAFF)
    public ColumnValues values(Report report, Filter filter, String key, String contains) {
        Column col = column(report, key);
        Map<String, ColumnFilter> others = new LinkedHashMap<>(filter.columns() == null ? Map.of() : filter.columns());
        others.put(key, new ColumnFilter(contains, true, List.of()));
        Query q = query(report, new Filter(filter.from(), filter.to(), filter.branchId(), filter.businessCustomerId(),
                filter.includeCancelled(), others));
        q.params.addValue("limit", MAX_VALUES + 1);
        String order = switch (col.type()) {
            case "money", "number", "int" -> "cell + 0";
            default -> "cell";
        };
        List<ColumnValue> found = jdbc.query("SELECT cell, COUNT(*) AS n FROM (SELECT " + text(report, col) + " AS cell " + FROM + q.where
                        + ") x GROUP BY cell ORDER BY cell = '', " + order + " LIMIT :limit", q.params,
                (rs, i) -> new ColumnValue(cell(col, rs.getString("cell")), rs.getLong("n")));
        boolean more = found.size() > MAX_VALUES;
        return new ColumnValues(more ? found.subList(0, MAX_VALUES) : found, more);
    }

    private static Column column(Report report, String key) {
        return columns(report).stream().filter(col -> col.key().equals(key) && cells(report).containsKey(key)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("The %s has no column '%s' to filter.".formatted(sheetName(report), key)));
    }

    /** A cell as the text filters compare: '' when blank, a date (and the day, in IST, of a date and time) as yyyy-MM-dd. */
    private static String text(Report report, Column col) {
        return text(report, col, "%Y-%m-%d");
    }

    private static String text(Report report, Column col, String day) {
        String cell = cells(report).get(col.key());
        return "COALESCE(" + switch (col.type()) {
            case "date" -> "DATE_FORMAT(" + cell + ", '" + day + "')";
            case "datetime" -> "DATE_FORMAT(" + cell + " + INTERVAL 330 MINUTE, '" + day + "')";
            case "money" -> "CAST(ROUND(" + cell + ", 2) AS CHAR)";
            case "number", "int" -> "CAST(" + cell + " AS CHAR)";
            default -> cell;
        } + ", '')";
    }

    private static String condition(Report report, Column col, ColumnFilter f, String param, MapSqlParameterSource params) {
        StringBuilder sql = new StringBuilder();
        String typed = f.contains() == null ? "" : f.contains().trim();
        if (!typed.isEmpty() && "status".equals(col.key())) {
            // Typed as the screen words it ("DRS"), not as it is stored.
            List<String> codes = Arrays.stream(ShipmentStatus.values()).map(Enum::name)
                    .filter(code -> label(code).toLowerCase(Locale.ROOT).contains(typed.toLowerCase(Locale.ROOT))).toList();
            sql.append(codes.isEmpty() ? " AND FALSE" : " AND s.status IN (:" + param + "Like)");
            params.addValue(param + "Like", codes);
        } else if (!typed.isEmpty()) {
            // A date is typed as it is shown, dd-MM-yyyy.
            sql.append(" AND ").append(text(report, col, "%d-%m-%Y")).append(" LIKE :").append(param).append("Like ESCAPE '!'");
            params.addValue(param + "Like", "%" + typed.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        List<String> values = f.values() == null ? List.of() : f.values();
        if (values.size() > MAX_VALUES) {
            throw new BusinessRuleException("Choose at most %d values in '%s'.".formatted(MAX_VALUES, col.header()));
        }
        if (values.isEmpty()) {
            return f.exclude() ? sql.toString() : sql + " AND FALSE";
        }
        params.addValue(param, values);
        return sql + " AND " + text(report, col) + (f.exclude() ? " NOT IN (:" : " IN (:") + param + ")";
    }

    /** The branch a branch-bound caller is limited to, as on the shipment list; null for the company admin, a finance user
     *  (company-wide, as on User Performance) or a user with no branch. */
    private UUID ownBranch(UUID companyId) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN) || caller.hasRole(DefaultRoleCatalog.FINANCE_USER)) {
            return null;
        }
        List<UUID> ids = jdbc.query("SELECT branch_id FROM users WHERE id = :id AND company_id = :companyId AND branch_id IS NOT NULL",
                new MapSqlParameterSource().addValue("id", bytes(caller.userId())).addValue("companyId", bytes(companyId)),
                (rs, i) -> uuid(rs, "branch_id"));
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** One result row as the report's columns, in order; {@code srNo} is the row's place in the whole result. */
    static Map<String, Object> row(ResultSet rs, List<Column> cols, long srNo) throws SQLException {
        return row(rs, cols, srNo, false);
    }

    /** {@code hideCredit}: a credit (To Be Billed) row's charge amounts are left blank for this user. */
    static Map<String, Object> row(ResultSet rs, List<Column> cols, long srNo, boolean hideCredit) throws SQLException {
        Map<String, Object> r = new LinkedHashMap<>();
        boolean blank = hideCredit && rs.getBoolean("__credit");
        for (Column col : cols) {
            if ("srNo".equals(col.key())) {
                r.put("srNo", srNo);
                continue;
            }
            if (blank && "money".equals(col.type()) && !NOT_CHARGES.contains(col.key())) {
                r.put(col.key(), null);
                continue;
            }
            r.put(col.key(), switch (col.type()) {
                case "date" -> {
                    java.sql.Date d = rs.getDate(col.key());
                    yield d == null ? null : d.toLocalDate().toString();
                }
                case "datetime" -> istDateTime(rs.getTimestamp(col.key()));
                case "money" -> money(rs.getBigDecimal(col.key()));
                case "number" -> {
                    BigDecimal v = rs.getBigDecimal(col.key());
                    yield v == null ? null : v.stripTrailingZeros().toPlainString();
                }
                case "int" -> {
                    long v = rs.getLong(col.key());
                    yield rs.wasNull() ? null : v;
                }
                default -> cell(col, rs.getString(col.key()));
            });
        }
        return r;
    }

    private static String cell(Column col, String text) {
        return CITIES.contains(col.key()) ? com.courier.modules.shipment.domain.DestinationCity.spelled(text) : text;
    }

    /** OUT_FOR_DELIVERY → Out For Delivery. */
    static String label(String code) {
        if (code == null || code.isBlank()) return code;
        switch (code) {
            case "MANIFEST_CREATED": return "Loading Sheet Created";
            case "OUT_FOR_DELIVERY": return "DRS";
            case "FORWARDED": return "Forwarded to courier";
            default: break;
        }
        StringBuilder b = new StringBuilder();
        for (String w : code.toLowerCase(java.util.Locale.ROOT).split("_")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ Excel

    static byte[] workbook(String sheetName, List<Column> columns, List<Map<String, Object>> rows) {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(sheetName);
            CellStyle bold = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);
            CellStyle num = wb.createCellStyle();
            num.setDataFormat(wb.createDataFormat().getFormat("0.00"));
            Row head = sheet.createRow(0);
            for (int c = 0; c < columns.size(); c++) {
                var cell = head.createCell(c);
                cell.setCellValue(columns.get(c).header());
                cell.setCellStyle(bold);
                sheet.setColumnWidth(c, Math.max(12, columns.get(c).header().length() + 4) * 256);
            }
            int r = 1;
            for (Map<String, Object> row : rows) {
                Row x = sheet.createRow(r++);
                for (int c = 0; c < columns.size(); c++) {
                    Column col = columns.get(c);
                    Object v = row.get(col.key());
                    if (v == null) continue;
                    var cell = x.createCell(c);
                    switch (col.type()) {
                        case "money", "number", "int" -> {
                            try {
                                cell.setCellValue(new BigDecimal(v.toString()).doubleValue());
                                if ("money".equals(col.type())) cell.setCellStyle(num);
                            } catch (NumberFormatException e) {
                                cell.setCellValue(v.toString());
                            }
                        }
                        case "date" -> cell.setCellValue(formatDay(v.toString()));
                        case "datetime" -> cell.setCellValue(v.toString());
                        default -> cell.setCellValue("status".equals(col.key()) ? label(v.toString()) : v.toString());
                    }
                }
            }
            sheet.createFreezePane(0, 1);
            wb.write(out);
            wb.dispose();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The report could not be written.", e);
        }
    }

    private static String formatDay(String iso) {
        try {
            return LocalDate.parse(iso.length() > 10 ? iso.substring(0, 10) : iso).format(DAY);
        } catch (RuntimeException e) {
            return iso;
        }
    }

    static String istDateTime(Timestamp t) {
        return t == null ? null : t.toInstant().atZone(IST).toLocalDateTime().withNano(0).toString().replace('T', ' ');
    }

    static UUID uuid(ResultSet rs, String col) throws SQLException {
        byte[] b = rs.getBytes(col);
        if (b == null || b.length != 16) return null;
        ByteBuffer buf = ByteBuffer.wrap(b);
        return new UUID(buf.getLong(), buf.getLong());
    }

    static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
