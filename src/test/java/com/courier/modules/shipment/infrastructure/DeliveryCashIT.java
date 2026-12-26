package com.courier.modules.shipment.infrastructure;

import com.courier.CourierApplication;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The delivery cash behind a user's opening balance, against a real MySQL: the total added up in the database is the same
 * money as the deliveries read one by one. Runs only when a datasource is given ({@code -Dspring.datasource.url=...}).
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class DeliveryCashIT {

    @Autowired
    private ShipmentUserActivityDirectory directory;

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID rider = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("the opening total counts a credit booking's collection amount, and matches the deliveries one by one")
    void openingTotalMatchesDeliveries() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        CompanyContext.setCompanyId(company);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), company, "it@x.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        UUID toPay = mode("TOPAY", 0, 1, 0, 0);
        UUID cod = mode("COD", 0, 1, 1, 0);
        UUID credit = mode("TBB", 0, 0, 0, 1);
        UUID paid = mode("PAID", 1, 0, 0, 0);
        delivered(toPay, "250", null);
        delivered(cod, "90", "1500");
        delivered(cod, "320", null);
        delivered(credit, "60", "800");
        delivered(credit, "600", null);
        delivered(paid, "40", null);
        UUID online = delivered(credit, "70", "900");
        jdbc.update("INSERT INTO delivery_collections (id, company_id, shipment_id, shipment_number, branch_id, method, status, "
                + "amount, paid_amount, created_at, updated_at) VALUES (?,?,?,'ON',?,'ONLINE','PAID',900,900,NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(online), bytes(branch));

        Instant from = Instant.now().minusSeconds(86_400);
        Instant to = Instant.now().plusSeconds(86_400);
        BigDecimal oneByOne = directory.deliveries(company, branch, from, to).stream()
                .filter(d -> !d.paidOnline()).map(d -> d.amountToCollect()).reduce(BigDecimal.ZERO, BigDecimal::add);

        // 250 To-Pay + 1500 COD + 320 counter COD + 800 collected on a credit booking
        assertThat(oneByOne).isEqualByComparingTo("2870");
        assertThat(directory.deliveryCash(company, branch, from, to)).containsOnlyKeys(rider);
        assertThat(directory.deliveryCash(company, branch, from, to).get(rider)).isEqualByComparingTo(oneByOne);
    }

    private UUID mode(String code, int atBooking, int atDelivery, int cod, int credit) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO master_payment_modes (id, company_id, code, name, collect_at_booking, collect_at_delivery, "
                + "is_cash_on_delivery, requires_credit_account, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,NOW(6),NOW(6))",
                bytes(id), bytes(company), code, code, atBooking, atDelivery, cod, credit);
        return id;
    }

    private UUID delivered(UUID mode, String net, String codAmount) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO shipments (id, company_id, shipment_number, tracking_number, status, actual_weight, "
                + "chargeable_weight, booking_branch_id, booking_date, delivery_pincode, pickup_pincode, payment_mode_id, "
                + "receiver_address, receiver_contact, receiver_name, sender_address, sender_contact, sender_name, service_type_id, "
                + "cod_amount, created_at, updated_at) VALUES (?,?,?,?,'DELIVERED',1,1,?,CURDATE(),'400001','411001',?,'a','1','r',"
                + "'a','1','s',?,?,NOW(6),NOW(6))", bytes(id), bytes(company), "S" + id.toString().substring(0, 12),
                "T" + id.toString().substring(0, 12), bytes(branch), bytes(mode), bytes(UUID.randomUUID()),
                codAmount == null ? null : new BigDecimal(codAmount));
        jdbc.update("INSERT INTO shipment_charges (id, company_id, shipment_id, net_amount, created_at, updated_at) "
                + "VALUES (?,?,?,?,NOW(6),NOW(6))", bytes(UUID.randomUUID()), bytes(company), bytes(id), new BigDecimal(net));
        jdbc.update("INSERT INTO delivery_assignment (id, company_id, shipment_id, delivery_branch_id, delivery_user_id, "
                + "assigned_at, delivered_at, status, created_at, updated_at) VALUES (?,?,?,?,?,NOW(6),NOW(6),'DELIVERED',NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(id), bytes(branch), bytes(rider));
        return id;
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
