package com.courier.modules.vendorbilling.report;

import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 7 reports (spec "Reports web"): cost and margin per shipment, lane and customer; the partner scorecard; and
 * how the monthly fixed deals are used. Read-only SQL over the frozen cost lines; company admins only.
 */
@Service
@RequiredArgsConstructor
public class BillingReportService {

    static final String ADMIN = "hasRole('COMPANY_ADMIN')";
    static final int MAX_DAYS = 92;
    /** Rows shown on screen; the Excel file has them all. */
    static final int SHOWN = 200;

    private final NamedParameterJdbcTemplate jdbc;

    // ---------------------------------------------------------------- margin

    public record ShipmentMargin(UUID shipmentId, String shipmentNo, LocalDate bookingDate, String customer, String lane,
                                 BigDecimal revenue, BigDecimal partnerCost, BigDecimal shareCost, BigDecimal fixedCost,
                                 BigDecimal cost, BigDecimal margin, BigDecimal marginPct) {
    }

    public record GroupMargin(String key, long shipments, BigDecimal revenue, BigDecimal cost, BigDecimal margin,
                              BigDecimal marginPct) {
    }

    /** {@code shipments}: the lowest margins first, at most {@link #SHOWN}; {@code withoutCost}: no partner cost yet. */
    public record MarginReport(LocalDate from, LocalDate to, long count, long withoutCost, BigDecimal revenue, BigDecimal cost,
                               BigDecimal margin, BigDecimal marginPct, List<ShipmentMargin> shipments,
                               List<GroupMargin> byLane, List<GroupMargin> byCustomer) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public MarginReport margins(LocalDate from, LocalDate to) {
        List<ShipmentMargin> all = marginRows(from, to);
        BigDecimal revenue = all.stream().map(ShipmentMargin::revenue).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cost = all.stream().map(ShipmentMargin::cost).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal margin = revenue.subtract(cost);
        long withoutCost = all.stream().filter(r -> r.cost().signum() == 0).count();
        List<ShipmentMargin> shown = all.stream().sorted(Comparator.comparing(ShipmentMargin::margin)
                .thenComparing(ShipmentMargin::shipmentNo)).limit(SHOWN).toList();
        return new MarginReport(from, to, all.size(), withoutCost, revenue, cost, margin, Margins.pct(margin, revenue), shown,
                Margins.group(all, ShipmentMargin::lane), Margins.group(all, ShipmentMargin::customer));
    }

    /** Every shipment booked in the period (not cancelled) with its revenue before GST and what our partners cost for it. */
    List<ShipmentMargin> marginRows(LocalDate from, LocalDate to) {
        check(from, to);
        MapSqlParameterSource p = params(from, to);
        List<Object[]> raw = jdbc.query("""
                SELECT s.id, s.shipment_number, s.booking_date, s.from_city, """ + com.courier.modules.shipment.domain.DestinationCity.SQL + """
                       ,
                       COALESCE(NULLIF(TRIM(c.company_name), ''), TRIM(CONCAT(COALESCE(c.first_name, ''), ' ', COALESCE(c.last_name, '')))) AS customer,
                       COALESCE(sc.net_amount - sc.gst_amount, 0) AS revenue,
                       (SELECT COALESCE(SUM(b.amount), 0) FROM cost_line_boxes b
                         WHERE b.shipment_id = s.id AND b.live = 1 AND b.deleted = FALSE) AS partner_cost,
                       (SELECT COALESCE(SUM(pc.share_amount), 0) FROM partner_collections pc
                         WHERE pc.shipment_id = s.id AND pc.status = 'ACTIVE' AND pc.deleted = FALSE) AS share_cost
                  FROM shipments s
                  LEFT JOIN shipment_charges sc ON sc.shipment_id = s.id AND sc.deleted = FALSE
                  LEFT JOIN customers c ON c.id = s.business_customer_id
                 WHERE s.company_id = :companyId AND s.deleted = FALSE AND s.status <> 'CANCELLED'
                   AND s.booking_date BETWEEN :from AND :to
                """, p, (rs, i) -> new Object[] {uuid(rs, 1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                rs.getString(5), rs.getString(6), money(rs.getBigDecimal(7)), money(rs.getBigDecimal(8)), money(rs.getBigDecimal(9))});
        Map<UUID, BigDecimal> fixed = fixedSpread(from, to);
        List<ShipmentMargin> out = new ArrayList<>(raw.size());
        for (Object[] r : raw) {
            UUID id = (UUID) r[0];
            BigDecimal revenue = (BigDecimal) r[6];
            BigDecimal partnerCost = (BigDecimal) r[7];
            BigDecimal share = (BigDecimal) r[8];
            BigDecimal fx = fixed.getOrDefault(id, BigDecimal.ZERO);
            BigDecimal cost = partnerCost.add(share).add(fx);
            BigDecimal margin = revenue.subtract(cost);
            String customer = r[5] == null || ((String) r[5]).isBlank() ? "Walk-in / individual" : (String) r[5];
            out.add(new ShipmentMargin(id, (String) r[1], (LocalDate) r[2], customer, lane((String) r[3], (String) r[4]),
                    revenue, partnerCost, share, fx, cost, margin, Margins.pct(margin, revenue)));
        }
        return out;
    }

    /** The monthly fixed charges of the months the period touches, spread over the shipments each covered. */
    private Map<UUID, BigDecimal> fixedSpread(LocalDate from, LocalDate to) {
        MapSqlParameterSource p = params(from.withDayOfMonth(1), to.withDayOfMonth(to.lengthOfMonth()));
        Map<UUID, BigDecimal> charges = new HashMap<>();
        List<Margins.Covered> covered = new ArrayList<>();
        jdbc.query("""
                SELECT f.id, f.taxable, z.unit_id
                  FROM cost_lines f
                  JOIN cost_lines z ON z.company_id = f.company_id AND z.rate_line_id = f.source_id AND z.unit_type = 'SHIPMENT'
                                   AND z.status <> 'REVERSED' AND z.deleted = FALSE AND z.source_type <> 'MONTHLY_FIXED'
                                   AND YEAR(z.event_date) = YEAR(f.event_date) AND MONTH(z.event_date) = MONTH(f.event_date)
                  JOIN shipments s ON s.id = z.unit_id
                 WHERE f.company_id = :companyId AND f.source_type = 'MONTHLY_FIXED' AND f.status = 'PRICED' AND f.deleted = FALSE
                   AND f.event_date BETWEEN :from AND :to
                   AND (f.unit_type = 'GROUP' OR s.business_customer_id = f.unit_id)
                """, p, rs -> {
            UUID charge = uuid(rs, 1);
            charges.put(charge, money(rs.getBigDecimal(2)));
            covered.add(new Margins.Covered(charge, uuid(rs, 3)));
        });
        return Margins.spread(charges, covered);
    }

    // ---------------------------------------------------------------- partner scorecard

    public record Scorecard(UUID partnerId, String partner, long lines, BigDecimal cost, long delivered, BigDecimal avgTatDays,
                            long returned, BigDecimal rtoPct, long linehaulLrs, long damaged, long disputes,
                            long disputesUpheld) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<Scorecard> scorecard(LocalDate from, LocalDate to) {
        check(from, to);
        MapSqlParameterSource p = params(from, to);
        Map<UUID, long[]> counts = new HashMap<>(); // lines, delivered, returned, linehaul, damaged, disputes, upheld
        Map<UUID, BigDecimal> cost = new HashMap<>();
        Map<UUID, BigDecimal> tat = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        jdbc.query("SELECT id, name FROM billing_partners WHERE company_id = :companyId AND deleted = FALSE", p,
                rs -> { names.put(uuid(rs, 1), rs.getString(2)); });
        jdbc.query("""
                SELECT partner_id, COUNT(*), COALESCE(SUM(CASE WHEN status = 'PRICED' THEN taxable END), 0),
                       COUNT(CASE WHEN leg = 'LINEHAUL' AND unit_type = 'MANIFEST' THEN 1 END)
                  FROM cost_lines
                 WHERE company_id = :companyId AND deleted = FALSE AND partner_id IS NOT NULL AND status <> 'REVERSED'
                   AND event_date BETWEEN :from AND :to
                 GROUP BY partner_id
                """, p, rs -> {
            long[] c = counts.computeIfAbsent(uuid(rs, 1), k -> new long[7]);
            c[0] = rs.getLong(2);
            c[3] = rs.getLong(4);
            cost.put(uuid(rs, 1), money(rs.getBigDecimal(3)));
        });
        jdbc.query("""
                SELECT l.partner_id, COUNT(DISTINCT l.unit_id), AVG(DATEDIFF(l.event_date, s.booking_date))
                  FROM cost_lines l JOIN shipments s ON s.id = l.unit_id
                 WHERE l.company_id = :companyId AND l.deleted = FALSE AND l.partner_id IS NOT NULL AND l.status <> 'REVERSED'
                   AND l.leg = 'LAST_MILE' AND l.source_type = 'DELIVERY' AND l.unit_type = 'SHIPMENT'
                   AND l.event_date BETWEEN :from AND :to
                 GROUP BY l.partner_id
                """, p, rs -> {
            counts.computeIfAbsent(uuid(rs, 1), k -> new long[7])[1] = rs.getLong(2);
            BigDecimal avg = rs.getBigDecimal(3);
            if (avg != null) tat.put(uuid(rs, 1), avg.setScale(1, RoundingMode.HALF_UP));
        });
        jdbc.query("""
                SELECT partner_id, COUNT(DISTINCT unit_id) FROM cost_lines
                 WHERE company_id = :companyId AND deleted = FALSE AND partner_id IS NOT NULL AND status <> 'REVERSED'
                   AND leg = 'RTO' AND event_date BETWEEN :from AND :to
                 GROUP BY partner_id
                """, p, rs -> { counts.computeIfAbsent(uuid(rs, 1), k -> new long[7])[2] = rs.getLong(2); });
        jdbc.query("""
                SELECT l.partner_id, COUNT(DISTINCT e.shipment_id)
                  FROM shipment_exceptions e
                  JOIN cost_line_boxes b ON b.shipment_id = e.shipment_id AND b.live = 1 AND b.deleted = FALSE
                  JOIN cost_lines l ON l.id = b.cost_line_id AND l.partner_id IS NOT NULL
                 WHERE e.company_id = :companyId AND e.exception_type = 'DAMAGED'
                   AND e.raised_at >= :fromTs AND e.raised_at < :toTs
                 GROUP BY l.partner_id
                """, p, rs -> { counts.computeIfAbsent(uuid(rs, 1), k -> new long[7])[4] = rs.getLong(2); });
        jdbc.query("""
                SELECT partner_id, COUNT(*), COUNT(CASE WHEN outcome IN ('NOTE', 'WITHDRAWN') THEN 1 END)
                  FROM line_disputes
                 WHERE company_id = :companyId AND deleted = FALSE AND created_at >= :fromTs AND created_at < :toTs
                 GROUP BY partner_id
                """, p, rs -> {
            long[] c = counts.computeIfAbsent(uuid(rs, 1), k -> new long[7]);
            c[5] = rs.getLong(2);
            c[6] = rs.getLong(3);
        });
        List<Scorecard> out = new ArrayList<>();
        counts.forEach((id, c) -> {
            long attempted = c[1] + c[2];
            BigDecimal rto = attempted == 0 ? null
                    : BigDecimal.valueOf(c[2] * 100).divide(BigDecimal.valueOf(attempted), 1, RoundingMode.HALF_UP);
            out.add(new Scorecard(id, names.getOrDefault(id, "Partner"), c[0], cost.getOrDefault(id, BigDecimal.ZERO), c[1],
                    tat.get(id), c[2], rto, c[3], c[4], c[5], c[6]));
        });
        out.sort(Comparator.comparing(Scorecard::cost).reversed().thenComparing(Scorecard::partner));
        return out;
    }

    // ---------------------------------------------------------------- fixed deals

    /** {@code perLr}: the month's charge over its LRs; {@code capUsedPct}: LRs over the cap (null without a cap). */
    public record FixedUse(UUID costLineId, String partner, String covers, String unitType, LocalDate date, BigDecimal fixed,
                           BigDecimal overCap, BigDecimal taxable, int lrs, Integer days, Integer cap, BigDecimal perLr,
                           BigDecimal capUsedPct) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<FixedUse> fixedUse(LocalDate from, LocalDate to) {
        check(from, to);
        return jdbc.query("""
                SELECT l.id, bp.name, l.unit_ref, l.unit_type, l.event_date, l.freight, l.addons_total, l.taxable,
                       COALESCE(l.fixed_lrs, 0), l.fixed_days,
                       CASE WHEN l.unit_type = 'CUSTOMER' THEN fc.lr_cap ELSE rl.group_lr_cap END
                  FROM cost_lines l
                  LEFT JOIN billing_partners bp ON bp.id = l.partner_id
                  LEFT JOIN rate_fixed_customers fc ON fc.line_id = l.source_id AND fc.customer_id = l.unit_id AND fc.deleted = FALSE
                  LEFT JOIN rate_lines rl ON rl.id = l.source_id
                 WHERE l.company_id = :companyId AND l.deleted = FALSE AND l.source_type = 'MONTHLY_FIXED' AND l.status = 'PRICED'
                   AND l.event_date BETWEEN :from AND :to
                 ORDER BY l.event_date DESC, bp.name, l.unit_ref
                """, params(from, to), (rs, i) -> {
            int lrs = rs.getInt(9);
            Integer days = (Integer) rs.getObject(10, Integer.class);
            Integer cap = (Integer) rs.getObject(11, Integer.class);
            BigDecimal taxable = money(rs.getBigDecimal(8));
            return new FixedUse(uuid(rs, 1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class),
                    money(rs.getBigDecimal(6)), money(rs.getBigDecimal(7)), taxable, lrs, days, cap,
                    lrs == 0 ? null : taxable.divide(BigDecimal.valueOf(lrs), 2, RoundingMode.HALF_UP),
                    cap == null || cap == 0 ? null : BigDecimal.valueOf(lrs * 100L).divide(BigDecimal.valueOf(cap), 1, RoundingMode.HALF_UP));
        });
    }

    // ---------------------------------------------------------------- Excel

    /** One report as an Excel file: {@code margins} (shipments, lanes, customers), {@code scorecard} or {@code fixed}. */
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public byte[] export(String report, LocalDate from, LocalDate to) {
        try (ReportWorkbook wb = new ReportWorkbook()) {
            switch (report == null ? "" : report) {
                case "margins" -> {
                    List<ShipmentMargin> all = marginRows(from, to);
                    wb.sheet("Shipments", List.of("Shipment", "Booked", "Customer", "Lane", "Revenue before GST", "Partner cost",
                            "Collection shares", "Fixed charges", "Cost", "Margin", "Margin %"), all.stream()
                            .sorted(Comparator.comparing(ShipmentMargin::bookingDate).thenComparing(ShipmentMargin::shipmentNo))
                            .map(r -> List.<Object>of(r.shipmentNo(), r.bookingDate(), r.customer(), r.lane(), r.revenue(), r.partnerCost(),
                                    r.shareCost(), r.fixedCost(), r.cost(), r.margin(), pctCell(r.marginPct()))).toList());
                    wb.sheet("Lanes", groupHeaders("Lane"), Margins.group(all, ShipmentMargin::lane).stream().map(BillingReportService::groupRow).toList());
                    wb.sheet("Customers", groupHeaders("Customer"), Margins.group(all, ShipmentMargin::customer).stream().map(BillingReportService::groupRow).toList());
                }
                case "scorecard" -> wb.sheet("Partner scorecard", List.of("Partner", "Lines", "Cost", "Delivered", "Avg days to deliver",
                        "Returned (RTO)", "RTO %", "Linehaul LRs", "Damaged", "Disputes", "Disputes upheld"), scorecard(from, to).stream()
                        .map(r -> List.<Object>of(r.partner(), r.lines(), r.cost(), r.delivered(), pctCell(r.avgTatDays()), r.returned(),
                                pctCell(r.rtoPct()), r.linehaulLrs(), r.damaged(), r.disputes(), r.disputesUpheld())).toList());
                case "fixed" -> wb.sheet("Fixed deals", List.of("Partner", "Covers", "Month end", "Fixed", "Above cap", "Charged",
                        "LRs", "Days", "LR cap", "Per LR", "Cap used %"), fixedUse(from, to).stream()
                        .map(r -> java.util.Arrays.<Object>asList(r.partner(), r.covers(), r.date(), r.fixed(), r.overCap(), r.taxable(),
                                r.lrs(), r.days(), r.cap(), r.perLr(), pctCell(r.capUsedPct()))).toList());
                default -> throw new BusinessRuleException("Choose a report: margins, scorecard or fixed.");
            }
            return wb.bytes();
        }
    }

    private static List<String> groupHeaders(String key) {
        return List.of(key, "Shipments", "Revenue before GST", "Cost", "Margin", "Margin %");
    }

    private static List<Object> groupRow(GroupMargin g) {
        return java.util.Arrays.asList(g.key(), g.shipments(), g.revenue(), g.cost(), g.margin(), pctCell(g.marginPct()));
    }

    /** Percentages and day counts go in as plain numbers (no money format); blank when unknown. */
    private static Object pctCell(BigDecimal v) {
        return v == null ? "" : v.doubleValue();
    }

    // ----------------------------------------------------------------

    static void check(LocalDate from, LocalDate to) {
        if (from == null || to == null) throw new BusinessRuleException("Choose the period: from and to.");
        if (from.isAfter(to)) throw new BusinessRuleException("The start date is after the end date.");
        if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new BusinessRuleException("Choose at most %d days at a time.".formatted(MAX_DAYS));
        }
    }

    static String lane(String fromCity, String toCity) {
        String a = fromCity == null || fromCity.isBlank() ? "?" : fromCity.trim();
        String b = toCity == null || toCity.isBlank() ? "?" : toCity.trim();
        return a + " → " + b;
    }

    private static MapSqlParameterSource params(LocalDate from, LocalDate to) {
        return new MapSqlParameterSource().addValue("companyId", bytes(CompanyContext.requireCompanyId()))
                .addValue("from", from).addValue("to", to)
                .addValue("fromTs", java.sql.Timestamp.valueOf(from.atStartOfDay()))
                .addValue("toTs", java.sql.Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }

    static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static UUID uuid(ResultSet rs, int col) throws SQLException {
        byte[] b = rs.getBytes(col);
        if (b == null) return null;
        ByteBuffer bb = ByteBuffer.wrap(b);
        return new UUID(bb.getLong(), bb.getLong());
    }
}
