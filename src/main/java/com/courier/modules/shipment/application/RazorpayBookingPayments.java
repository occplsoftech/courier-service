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
import java.util.Locale;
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

    public record Filter(String status, LocalDate from, LocalDate to, UUID branchId, String q) {}

    private static final String FROM = """
            FROM shipment_payments p
            JOIN shipments s ON s.id = p.shipment_id AND s.company_id = p.company_id
            LEFT JOIN branches b ON b.id = p.booking_branch_id
            LEFT JOIN users u ON u.id = s.created_by
            """;

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Result search(Filter f, int page, int size) {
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
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNo = Math.max(page, 0);
        params.addValue("limit", pageSize).addValue("offset", (long) pageNo * pageSize);

        List<Row> rows = jdbc.query("""
                SELECT p.id, p.shipment_id, p.shipment_number, s.booking_date, s.created_at AS booked_at, s.status AS shipment_status,
                       b.branch_name, TRIM(CONCAT(COALESCE(u.first_name, ''), ' ', COALESCE(u.last_name, ''))) AS booked_by,
                       s.sender_name, s.sender_contact, s.receiver_name, s.to_city, p.amount, p.status, p.gateway_order_id,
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
                rs.getString("sender_contact"), rs.getString("receiver_name"), rs.getString("to_city"), rs.getBigDecimal("amount"),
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
