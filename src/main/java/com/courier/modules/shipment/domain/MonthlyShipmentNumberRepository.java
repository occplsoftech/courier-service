package com.courier.modules.shipment.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Serials behind auto-generated shipment numbers ({@code <YYMM><4-digit serial>}, V232). Plain JDBC, and every
 * method must run inside the booking's (or cancellation's) transaction: {@code LAST_INSERT_ID()} belongs to the
 * connection, and the row locks keep two concurrent bookings from getting the same serial.
 */
@Repository
public class MonthlyShipmentNumberRepository {

    private final JdbcTemplate jdbc;

    public MonthlyShipmentNumberRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The month's next serial, starting at 1. One counter for all companies. */
    public long next(String period) {
        jdbc.update("INSERT INTO monthly_shipment_sequences (period, sequence_value) VALUES (?, LAST_INSERT_ID(1)) "
                + "ON DUPLICATE KEY UPDATE sequence_value = LAST_INSERT_ID(sequence_value + 1)", period);
        Long serial = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return serial == null ? 0 : serial;
    }

    public void release(byte[] companyId, String period, long serial) {
        jdbc.update("INSERT IGNORE INTO released_monthly_shipment_numbers (company_id, period, serial) VALUES (?, ?, ?)",
                companyId, period, serial);
    }

    /** The company's lowest freed serial of the month, removed from the pool; empty when none. */
    public Optional<Long> takeReleased(byte[] companyId, String period) {
        List<Long> rows = jdbc.queryForList("SELECT serial FROM released_monthly_shipment_numbers "
                + "WHERE company_id = ? AND period = ? ORDER BY serial LIMIT 1 FOR UPDATE", Long.class, companyId, period);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        jdbc.update("DELETE FROM released_monthly_shipment_numbers WHERE company_id = ? AND period = ? AND serial = ?",
                companyId, period, rows.get(0));
        return Optional.of(rows.get(0));
    }

    /** True when any shipment of any company, deleted ones included, has this number. */
    public boolean isTaken(String shipmentNumber) {
        return !jdbc.queryForList("SELECT 1 FROM shipments WHERE shipment_number = ? LIMIT 1", Integer.class, shipmentNumber).isEmpty();
    }
}
