package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import com.courier.shared.exception.BusinessRuleException;
import java.util.UUID;

/**
 * Paid bookings taken through Razorpay (QR or Checkout), paid or still pending, with where the Razorpay payment stands:
 * so the counter and finance can follow up what is due and see what landed. A branch user sees their own branch only.
 */
@Service
@RequiredArgsConstructor
public class RazorpayBookingPayments {

    private final NamedParameterJdbcTemplate jdbc;
    private final WalletService walletService;

    /** Where the Razorpay payment stands, for a person: the row's status plus what was opened at Razorpay. */
    public enum GatewayStatus { PAID, QR_OPEN, QR_EXPIRED, CHECKOUT_OPENED, NOT_STARTED }

    public record Row(UUID paymentId, UUID shipmentId, String shipmentNumber, LocalDate bookingDate, Instant bookedAt,
                      String shipmentStatus, String branchName, String bookedBy, String senderName, String senderContact,
                      String receiverName, String toCity, BigDecimal amount, String status, GatewayStatus gatewayStatus,
                      String gatewayOrderId, String gatewayQrId, String gatewayPaymentId, BigDecimal paidAmount,
                      Instant paidAt) {}

    public record Totals(long pendingCount, BigDecimal pendingAmount, long paidCount, BigDecimal paidAmount) {}

    public record Result(List<Row> content, long totalElements, int page, int size, Totals totals) {}

    public record Filter(String status, LocalDate from, LocalDate to, UUID branchId, String q, Map<String, ColumnFilter> columns) {
        public Filter(String status, LocalDate from, LocalDate to, UUID branchId, String q) {
            this(status, from, to, branchId, q, Map.of());
        }
    }

    /** A heading's filter, as Excel's: the values ticked ({@code exclude}: all but these), narrowed by typed text. */
    public record ColumnFilter(String contains, boolean exclude, List<String> values) {}

    public record ColumnValue(String value, long count) {}

    public record ColumnValues(List<ColumnValue> values, boolean more) {}

    private record Col(String sql, String type) {}

    static final int MAX_VALUES = 500;

    static final String GATEWAY_STATUS_SQL = """
            (CASE WHEN p.status = 'PAID' THEN 'PAID'
                  WHEN p.gateway_qr_id IS NOT NULL AND p.qr_close_by IS NOT NULL
                       THEN IF(p.qr_close_by > UTC_TIMESTAMP(6), 'QR_OPEN', 'QR_EXPIRED')
                  WHEN p.gateway_order_id IS NOT NULL THEN 'CHECKOUT_OPENED'
                  ELSE 'NOT_STARTED' END)""";

    /** The list's columns that filter from their heading, by key, as the screen names them. */
    static final Map<String, Col> COLUMNS = Map.ofEntries(
            Map.entry("bookingDate", new Col("s.booking_date", "date")),
            Map.entry("shipmentNumber", new Col("p.shipment_number", "text")),
            Map.entry("branchName", new Col("b.branch_name", "text")),
            Map.entry("bookedBy", new Col("TRIM(CONCAT(COALESCE(u.first_name, ''), ' ', COALESCE(u.last_name, '')))", "text")),
            Map.entry("senderName", new Col("s.sender_name", "text")),
            Map.entry("receiverName", new Col("s.receiver_name", "text")),
            Map.entry("toCity", new Col(com.courier.modules.shipment.domain.DestinationCity.SQL, "text")),
            Map.entry("amount", new Col("p.amount", "money")),
            Map.entry("paymentStatus", new Col("p.status", "code")),
            Map.entry("gatewayStatus", new Col(GATEWAY_STATUS_SQL, "code")),
            Map.entry("gatewayPaymentId", new Col("p.gateway_payment_id", "text")),
            Map.entry("paidAmount", new Col("p.paid_amount", "money")),
            Map.entry("paidAt", new Col("p.paid_at", "datetime")),
            Map.entry("status", new Col("s.status", "code")));

    private record Query(StringBuilder where, MapSqlParameterSource params) {}

    private static final String FROM = """
            FROM shipment_payments p
            JOIN shipments s ON s.id = p.shipment_id AND s.company_id = p.company_id
            LEFT JOIN branches b ON b.id = p.booking_branch_id
            LEFT JOIN users u ON u.id = s.created_by
            """;

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Result search(Filter f, int page, int size) {
        Query q = query(f);
        StringBuilder where = q.where();
        MapSqlParameterSource params = q.params();
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNo = Math.max(page, 0);
        params.addValue("limit", pageSize).addValue("offset", (long) pageNo * pageSize);
        return page(where, params, pageNo, pageSize);
    }

    /** The different values of one column for its heading's filter, over the rows every other filter leaves (Excel's way). */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public ColumnValues values(Filter f, String key, String contains) {
        Col col = column(key);
        Map<String, ColumnFilter> others = new LinkedHashMap<>(f.columns() == null ? Map.of() : f.columns());
        others.put(key, new ColumnFilter(contains, true, List.of()));
        Query q = query(new Filter(f.status(), f.from(), f.to(), f.branchId(), f.q(), others));
        q.params().addValue("limit", MAX_VALUES + 1);
        String order = "money".equals(col.type()) ? "cell + 0" : "cell";
        List<ColumnValue> found = jdbc.query("SELECT cell, COUNT(*) AS n FROM (SELECT " + text(col, "%Y-%m-%d") + " AS cell " + FROM
                        + q.where() + ") x GROUP BY cell ORDER BY cell = '', " + order + " LIMIT :limit", q.params(),
                (rs, i) -> new ColumnValue("toCity".equals(key) ? com.courier.modules.shipment.domain.DestinationCity.spelled(rs.getString("cell"))
                        : rs.getString("cell"), rs.getLong("n")));
        boolean more = found.size() > MAX_VALUES;
        return new ColumnValues(more ? found.subList(0, MAX_VALUES) : found, more);
    }

    private Query query(Filter f) {
        UUID companyId = CompanyContext.requireCompanyId();
        UUID branch = isAdmin() && f.branchId() == null ? null : walletService.getForBranch(f.branchId()).getBranchId();
        var params = new MapSqlParameterSource().addValue("companyId", bytes(companyId));
        StringBuilder where = new StringBuilder(
                " WHERE p.company_id = :companyId AND p.deleted = FALSE AND p.method = 'RAZORPAY' AND s.deleted = FALSE");
        if (f.status() != null && !f.status().isBlank()) {
            where.append(" AND p.status = :status");
            params.addValue("status", f.status().trim().toUpperCase(Locale.ROOT));
        }
        if (f.from() != null) { where.append(" AND s.booking_date >= :from"); params.addValue("from", f.from()); }
        if (f.to() != null) { where.append(" AND s.booking_date <= :to"); params.addValue("to", f.to()); }
        if (branch != null) { where.append(" AND p.booking_branch_id = :branchId"); params.addValue("branchId", bytes(branch)); }
        if (f.q() != null && !f.q().isBlank()) {
            where.append(" AND (p.shipment_number LIKE :q OR s.sender_name LIKE :q OR s.sender_contact LIKE :q"
                    + " OR s.receiver_name LIKE :q OR p.gateway_payment_id LIKE :q OR p.gateway_order_id LIKE :q)");
            params.addValue("q", "%" + f.q().trim().replace("%", "\\%").replace("_", "\\_") + "%");
        }
        int n = 0;
        if (f.columns() != null) {
            for (var e : new java.util.TreeMap<>(f.columns()).entrySet()) {
                if (e.getValue() != null) where.append(condition(column(e.getKey()), e.getValue(), "col" + n++, params));
            }
        }
        return new Query(where, params);
    }

    private Result page(StringBuilder where, MapSqlParameterSource params, int pageNo, int pageSize) {

        List<Row> rows = jdbc.query("""
                SELECT p.id, p.shipment_id, p.shipment_number, s.booking_date, s.created_at AS booked_at, s.status AS shipment_status,
                       b.branch_name, TRIM(CONCAT(COALESCE(u.first_name, ''), ' ', COALESCE(u.last_name, ''))) AS booked_by,
                       s.sender_name, s.sender_contact, s.receiver_name, """ + com.courier.modules.shipment.domain.DestinationCity.SQL + """
                        AS to_city, p.amount, p.status, p.gateway_order_id,
                       p.gateway_qr_id, p.qr_close_by, p.gateway_payment_id, p.paid_amount, p.paid_at
                """ + FROM + where + " ORDER BY s.created_at DESC, p.id LIMIT :limit OFFSET :offset", params, RazorpayBookingPayments::row);

        Totals totals = jdbc.queryForObject("""
                SELECT COALESCE(SUM(p.status = 'PENDING'), 0) AS pending_count,
                       COALESCE(SUM(CASE WHEN p.status = 'PENDING' THEN p.amount END), 0) AS pending_amount,
                       COALESCE(SUM(p.status = 'PAID'), 0) AS paid_count,
                       COALESCE(SUM(CASE WHEN p.status = 'PAID' THEN COALESCE(p.paid_amount, p.amount) END), 0) AS paid_amount
                """ + FROM + where, params, (rs, i) -> new Totals(rs.getLong("pending_count"), rs.getBigDecimal("pending_amount"),
                rs.getLong("paid_count"), rs.getBigDecimal("paid_amount")));
        long total = totals.pendingCount() + totals.paidCount();
        return new Result(rows, total, pageNo, pageSize, totals);
    }

    private static Col column(String key) {
        Col col = key == null ? null : COLUMNS.get(key);
        if (col == null) throw new BusinessRuleException("The Razorpay list has no column '%s' to filter.".formatted(key));
        return col;
    }

    /** A cell as the filters compare it: '' when blank; a date (the IST day of a date and time) in {@code day}'s pattern. */
    private static String text(Col col, String day) {
        return "COALESCE(" + switch (col.type()) {
            case "date" -> "DATE_FORMAT(" + col.sql() + ", '" + day + "')";
            case "datetime" -> "DATE_FORMAT(" + col.sql() + " + INTERVAL 330 MINUTE, '" + day + "')";
            case "money" -> "CAST(ROUND(" + col.sql() + ", 2) AS CHAR)";
            default -> col.sql();
        } + ", '')";
    }

    private static String condition(Col col, ColumnFilter f, String param, MapSqlParameterSource params) {
        StringBuilder sql = new StringBuilder();
        String typed = f.contains() == null ? "" : f.contains().trim();
        if (!typed.isEmpty()) {
            // A date is typed as shown (dd-MM-yyyy); a code as worded ("QR open" finds QR_OPEN).
            String cell = "code".equals(col.type()) ? "REPLACE(" + text(col, "") + ", '_', ' ')" : text(col, "%d-%m-%Y");
            sql.append(" AND ").append(cell).append(" LIKE :").append(param).append("Like ESCAPE '!'");
            params.addValue(param + "Like", "%" + typed.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        List<String> values = f.values() == null ? List.of() : f.values();
        if (values.size() > MAX_VALUES) throw new BusinessRuleException("Choose at most %d values in a column.".formatted(MAX_VALUES));
        if (values.isEmpty()) return f.exclude() ? sql.toString() : sql + " AND FALSE";
        params.addValue(param, values);
        return sql + " AND " + text(col, "%Y-%m-%d") + (f.exclude() ? " NOT IN (:" : " IN (:") + param + ")";
    }

    static GatewayStatus gatewayStatus(String status, String orderId, String qrId, Instant qrCloseBy, Instant now) {
        if ("PAID".equals(status)) return GatewayStatus.PAID;
        if (qrId != null && qrCloseBy != null) return qrCloseBy.isAfter(now) ? GatewayStatus.QR_OPEN : GatewayStatus.QR_EXPIRED;
        if (orderId != null) return GatewayStatus.CHECKOUT_OPENED;
        return GatewayStatus.NOT_STARTED;
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        java.sql.Date bd = rs.getDate("booking_date");
        String status = rs.getString("status");
        String orderId = rs.getString("gateway_order_id");
        String qrId = rs.getString("gateway_qr_id");
        return new Row(uuid(rs, "id"), uuid(rs, "shipment_id"), rs.getString("shipment_number"),
                bd == null ? null : bd.toLocalDate(), instant(rs.getTimestamp("booked_at")), rs.getString("shipment_status"),
                rs.getString("branch_name"), blankToNull(rs.getString("booked_by")), rs.getString("sender_name"),
                rs.getString("sender_contact"), rs.getString("receiver_name"), com.courier.modules.shipment.domain.DestinationCity.spelled(rs.getString("to_city")), rs.getBigDecimal("amount"),
                status, gatewayStatus(status, orderId, qrId, instant(rs.getTimestamp("qr_close_by")), Instant.now()), orderId, qrId,
                rs.getString("gateway_payment_id"), rs.getBigDecimal("paid_amount"), instant(rs.getTimestamp("paid_at")));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static UUID uuid(ResultSet rs, String col) throws SQLException {
        byte[] b = rs.getBytes(col);
        if (b == null || b.length != 16) return null;
        ByteBuffer buf = ByteBuffer.wrap(b);
        return new UUID(buf.getLong(), buf.getLong());
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static boolean isAdmin() {
        return com.courier.shared.security.SecurityUtils.getCurrentUser()
                .map(u -> u.hasRole(com.courier.shared.security.Roles.COMPANY_ADMIN) || u.isSuperAdmin())
                .orElse(false);
    }
}
