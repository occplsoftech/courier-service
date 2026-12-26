package com.courier.modules.shipment.domain;

import com.courier.CourierApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ShipmentRepository#findHandlers} against a real MySQL: who booked and who delivered, by name.
 *
 * <p>Needs a reachable MySQL, so Surefire's default pattern does not run it: {@code mvn -Dtest=ShipmentHandlersIT test}.
 * Runs in a transaction that is rolled back (foreign-key checks off inside it, so only the columns the query reads are filled).
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
class ShipmentHandlersIT {

    @Autowired
    private ShipmentRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID company = UUID.randomUUID();

    @Test
    void namesWhoBookedAndWhoDelivered() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID clerk = user("Asha", "Patil");
        UUID rider = user("Ravi", null);

        UUID out = shipment(clerk, "OUT_FOR_DELIVERY", null, null, null);
        assignment(out, rider, null);
        UUID delivered = shipment(clerk, "DELIVERED", null, null, null);
        assignment(delivered, rider, null);
        history(delivered, clerk);
        UUID byAdmin = shipment(null, "DELIVERED", null, "PORTAL", null);
        assignment(byAdmin, null, null);
        history(byAdmin, clerk);
        UUID partner = shipment(clerk, "DELIVERED", null, null, "DELHIVERY");
        UUID old = shipment(clerk, "DELIVERED", "ORD-1", null, null);
        assignment(old, null, "Old delivery person: Suresh");
        history(old, clerk);

        assertThat(who(out)).containsExactly("Asha Patil", null);
        assertThat(who(delivered)).containsExactly("Asha Patil", "Ravi");
        assertThat(who(byAdmin)).containsExactly("Customer portal", "Asha Patil (marked delivered)");
        assertThat(who(partner)).containsExactly("Asha Patil", "DELHIVERY");
        assertThat(who(old)).containsExactly("Old software", "Suresh");
    }

    @Test
    void namesWhoHasTheDeliveryRun() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID out = shipment(null, "OUT_FOR_DELIVERY", null, null, null);
        assignment(out, user("Ravi", "Kale"), null);
        UUID old = shipment(null, "OUT_FOR_DELIVERY", "ORD-1", null, null);
        assignment(old, null, "Old delivery person: Suresh");
        UUID nobody = shipment(null, "OUT_FOR_DELIVERY", null, null, null);
        assignment(nobody, null, null);
        UUID coLoader = shipment(null, "OUT_FOR_DELIVERY", null, null, null);
        assignment(coLoader, null, null);
        UUID loader = UUID.randomUUID();
        jdbc.update("UPDATE delivery_assignment SET co_loader_id = ? WHERE shipment_id = ?", bytes(loader), bytes(coLoader));
        jdbc.update("INSERT INTO co_loaders (id, company_id, name, created_at, updated_at) VALUES (?,?,'DTDC',NOW(6),NOW(6))",
                bytes(loader), bytes(company));

        assertThat(repository.findDeliveryPerson(bytes(out), bytes(company))).containsExactly("Ravi Kale");
        assertThat(repository.findDeliveryPerson(bytes(old), bytes(company))).containsExactly("Suresh");
        assertThat(repository.findDeliveryPerson(bytes(coLoader), bytes(company))).containsExactly("DTDC");
        assertThat(repository.findDeliveryPerson(bytes(nobody), bytes(company))).containsExactly((String) null);
        assertThat(repository.findDeliveryPerson(bytes(shipment(null, "BOOKED", null, null, null)), bytes(company))).isEmpty();
        assertThat(repository.findDeliveryPerson(bytes(out), bytes(UUID.randomUUID()))).as("another company").isEmpty();

        assertThat(repository.findDeliveryHolders(bytes(out), bytes(company))).containsExactly(new Object[]{"Ravi Kale", null, null});
        assertThat(repository.findDeliveryHolders(bytes(old), bytes(company))).containsExactly(new Object[]{"Suresh", null, null});
        assertThat(repository.findDeliveryHolders(bytes(coLoader), bytes(company))).containsExactly(new Object[]{null, "DTDC", null});
        assertThat(repository.findDeliveryHolders(bytes(nobody), bytes(company))).containsExactly(new Object[]{null, null, null});
        assertThat(repository.findDeliveryHolders(bytes(out), bytes(UUID.randomUUID()))).as("another company").isEmpty();
    }

    private String[] who(UUID id) {
        List<Object[]> rows = repository.findHandlers(List.of(bytes(id)));
        assertThat(rows).hasSize(1);
        return new String[]{(String) rows.get(0)[1], (String) rows.get(0)[2]};
    }

    private UUID user(String first, String last) {
        UUID id = UUID.randomUUID();
        String key = id.toString().substring(0, 12);
        jdbc.update("INSERT INTO users (id, company_id, username, email, password_hash, status, first_name, last_name, created_at, updated_at) "
                + "VALUES (?,?,?,?,'x','ACTIVE',?,?,NOW(6),NOW(6))", bytes(id), bytes(company), key, key + "@example.com", first, last);
        return id;
    }

    private UUID shipment(UUID by, String status, String legacy, String via, String provider) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO shipments (id, company_id, created_by, status, legacy_order_id, booked_via, forward_provider, "
                + "shipment_number, tracking_number, actual_weight, chargeable_weight, booking_branch_id, booking_date, delivery_pincode, "
                + "pickup_pincode, payment_mode_id, receiver_address, receiver_contact, receiver_name, sender_address, sender_contact, "
                + "sender_name, service_type_id, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,1,1,?,CURDATE(),'400001','411001',?,"
                + "'a','1','r','a','1','s',?,NOW(6),NOW(6))",
                bytes(id), bytes(company), by == null ? null : bytes(by), status, legacy, via, provider,
                "S" + id.toString().substring(0, 12), "T" + id.toString().substring(0, 12),
                bytes(UUID.randomUUID()), bytes(UUID.randomUUID()), bytes(UUID.randomUUID()));
        return id;
    }

    private void assignment(UUID shipment, UUID rider, String remarks) {
        jdbc.update("INSERT INTO delivery_assignment (id, company_id, shipment_id, delivery_branch_id, delivery_user_id, delivery_remarks, "
                + "assigned_at, status, created_at, updated_at) VALUES (?,?,?,?,?,?,NOW(6),'ASSIGNED',NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(shipment), bytes(UUID.randomUUID()),
                rider == null ? null : bytes(rider), remarks);
    }

    private void history(UUID shipment, UUID by) {
        jdbc.update("INSERT INTO shipment_status_history (id, company_id, shipment_id, status, changed_by, changed_at, created_at, updated_at) "
                + "VALUES (?,?,?,'DELIVERED',?,NOW(6),NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(shipment), bytes(by));
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
