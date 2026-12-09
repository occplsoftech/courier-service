package com.courier.modules.company.infrastructure;

import com.courier.modules.tracking.domain.AttendanceSettings;
import com.courier.modules.tracking.domain.AttendanceStaffPort;
import com.courier.shared.domain.TimeOrderedUuid;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Reads staff with their place, department and manager in one statement; the report covers the whole company at once. */
@Component
@RequiredArgsConstructor
public class AttendanceStaffDirectory implements AttendanceStaffPort {

    private static final String NAME = "COALESCE(NULLIF(TRIM(%1$s.display_name), ''), "
            + "TRIM(CONCAT_WS(' ', %1$s.first_name, %1$s.last_name)))";

    // CAST keeps the times as text: a TIME or DATE read through the driver would be moved by the session time zone.
    private static final String SELECT = """
            SELECT u.id, %s AS name, COALESCE(NULLIF(u.employee_id, ''), u.employee_code) AS emp,
                   p.id AS place_id, p.branch_name AS place_name, u.department_id,
                   COALESCE(d.department_name, NULLIF(u.department, '')) AS department, NULLIF(TRIM(u.designation), '') AS designation,
                   u.status, %s AS manager, CAST(u.shift_start AS CHAR) AS shift_start,
                   CAST(u.shift_end AS CHAR) AS shift_end, u.weekly_off,
                   CAST(GREATEST(COALESCE(u.joining_date, '2000-01-01'), DATE(DATE_ADD(u.created_at, INTERVAL 330 MINUTE))) AS CHAR) AS count_from
            FROM users u
            LEFT JOIN branches p ON p.id = COALESCE(u.branch_id, u.hub_id)
            LEFT JOIN departments d ON d.id = u.department_id AND d.deleted = FALSE
            LEFT JOIN users m ON m.id = u.reporting_manager_id AND m.deleted = FALSE
            WHERE u.company_id = :company AND u.deleted = FALSE
              AND (p.id IS NULL OR p.branch_type <> 'PICKUP_DELIVERY_PARTNER')
              AND NOT EXISTS (SELECT 1 FROM user_roles r WHERE r.user_id = u.id
                              AND r.role IN ('CUSTOMER', 'SUPER_ADMIN', 'PLATFORM_ADMIN'))
            """.formatted(NAME.formatted("u"), NAME.formatted("m"));

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public List<Person> staff(UUID companyId, UUID placeId) {
        MapSqlParameterSource params = company(companyId);
        String sql = SELECT;
        if (placeId != null) {
            sql += " AND p.id = :place";
            params.addValue("place", TimeOrderedUuid.toBytes(placeId));
        }
        return jdbc.query(sql + " ORDER BY place_name, name, u.id", params, (rs, i) -> person(rs));
    }

    @Override
    public Optional<Person> person(UUID companyId, UUID userId) {
        return jdbc.query(SELECT + " AND u.id = :user", user(companyId, userId), (rs, i) -> person(rs)).stream().findFirst();
    }

    @Override
    public Optional<UUID> placeOf(UUID companyId, UUID userId) {
        return jdbc.query("SELECT COALESCE(branch_id, hub_id) AS place FROM users "
                        + "WHERE id = :user AND company_id = :company AND deleted = FALSE AND COALESCE(branch_id, hub_id) IS NOT NULL",
                user(companyId, userId), (rs, i) -> uuid(rs, "place")).stream().findFirst();
    }

    @Override
    public String companyName(UUID companyId) {
        return jdbc.queryForList("SELECT company_name FROM companies WHERE company_id = :company AND deleted = FALSE",
                company(companyId), String.class).stream().findFirst().orElse("");
    }

    @Override
    public void setShift(UUID companyId, UUID userId, LocalTime shiftStart, LocalTime shiftEnd, Set<DayOfWeek> weeklyOff) {
        jdbc.update("UPDATE users SET shift_start = :start, shift_end = :end, weekly_off = :off "
                        + "WHERE id = :user AND company_id = :company AND deleted = FALSE",
                user(companyId, userId).addValue("start", time(shiftStart)).addValue("end", time(shiftEnd))
                        .addValue("off", weeklyOff == null ? null : AttendanceSettings.days(weeklyOff)));
    }

    private static String time(LocalTime t) {
        return t == null ? null : t.toString();
    }

    private static LocalTime time(String t) {
        return t == null ? null : LocalTime.parse(t);
    }

    private static MapSqlParameterSource company(UUID companyId) {
        return new MapSqlParameterSource("company", TimeOrderedUuid.toBytes(companyId));
    }

    private static MapSqlParameterSource user(UUID companyId, UUID userId) {
        return company(companyId).addValue("user", TimeOrderedUuid.toBytes(userId));
    }

    private static Person person(ResultSet rs) throws SQLException {
        String off = rs.getString("weekly_off");
        String status = rs.getString("status");
        String manager = rs.getString("manager");
        return new Person(uuid(rs, "id"), rs.getString("name"), rs.getString("emp"), uuid(rs, "place_id"),
                rs.getString("place_name"), uuid(rs, "department_id"), rs.getString("department"),
                rs.getString("designation"), "ACTIVE".equals(status), status,
                manager == null || manager.isBlank() ? null : manager,
                LocalDate.parse(rs.getString("count_from")), time(rs.getString("shift_start")), time(rs.getString("shift_end")),
                off == null ? null : AttendanceSettings.days(off));
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        byte[] bytes = rs.getBytes(column);
        return bytes == null ? null : TimeOrderedUuid.fromBytes(bytes);
    }
}
