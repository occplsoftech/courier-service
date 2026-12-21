package com.courier.modules.shipment.domain;

import com.courier.CourierApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ShipmentRepository#findBranchBookedForBusinessCustomer} against a real MySQL: the customer's own shipments in the
 * date window, newest first, without the shipments of the customer's portal bookings.
 *
 * <p>Needs a reachable MySQL, so Surefire's default pattern does not run it: {@code mvn -Dtest=ShipmentBranchBookedIT test}.
 * Runs in a transaction that is rolled back (foreign-key checks off inside it, so only the columns the query reads are filled).
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
class ShipmentBranchBookedIT {

    @Autowired
    private ShipmentRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void branchBookedLeavesOutPortalShipments() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID company = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-12-10T06:00:00Z");

        UUID counterOld = shipment(company, customer, "C1", t0, null);
        UUID counterNew = shipment(company, customer, "C2", t0.plusSeconds(3600), "BUSINESS_BOOKING");
        shipment(company, customer, "P1", t0.plusSeconds(60), "PORTAL");
        UUID linked = shipment(company, customer, "P2", t0.plusSeconds(120), "BUSINESS_BOOKING");
        UUID viaPickup = shipment(company, customer, "P3", t0.plusSeconds(180), "BUSINESS_BOOKING");
        shipment(company, other, "O1", t0.plusSeconds(240), null);
        shipment(company, customer, "OLD", Instant.parse("2026-11-01T06:00:00Z"), null);

        booking(company, customer, linked, null);
        booking(company, customer, null, "PK-1");
        jdbc.update("INSERT INTO pickup_requests (id, company_id, pickup_no, address_line, contact_mobile, contact_name, pincode, "
                + "shipment_id, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), "PK-1", "addr", "9999999999", "X", "411001", bytes(viaPickup));

        var page = repository.findBranchBookedForBusinessCustomers(company, java.util.List.of(customer), Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2027-01-01T00:00:00Z"), PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(Shipment::getId).containsExactly(counterNew, counterOld);
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    private UUID shipment(UUID company, UUID customer, String number, Instant created, String via) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO shipments (id, company_id, business_customer_id, shipment_number, tracking_number, booked_via, status, "
                + "actual_weight, chargeable_weight, booking_branch_id, booking_date, delivery_pincode, pickup_pincode, payment_mode_id, "
                + "receiver_address, receiver_contact, receiver_name, sender_address, sender_contact, sender_name, service_type_id, "
                + "created_at, updated_at) VALUES (?,?,?,?,?,?,'BOOKED',1,1,?,CURDATE(),'400001','411001',?,'a','1','r','a','1','s',?,?,?)",
                bytes(id), bytes(company), bytes(customer), number + "-" + id.toString().substring(0, 8), "T" + id.toString().substring(0, 12),
                via, bytes(UUID.randomUUID()), bytes(UUID.randomUUID()), bytes(UUID.randomUUID()),
                Timestamp.from(created), Timestamp.from(created));
        return id;
    }

    private void booking(UUID company, UUID customer, UUID shipmentId, String orderRef) {
        jdbc.update("INSERT INTO portal_bookings (id, company_id, customer_id, quote_id, quote_option_id, idempotency_key, request_hash, "
                + "provider_code, status, total_amount, shipment_id, provider_order_ref, created_at, updated_at) "
                + "VALUES (?,?,?,?,?,?,'h','OCCPL','BOOKED',10,?,?,NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(customer), bytes(UUID.randomUUID()), bytes(UUID.randomUUID()),
                UUID.randomUUID().toString(), shipmentId == null ? null : bytes(shipmentId), orderRef);
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
