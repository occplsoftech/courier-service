package com.courier.modules.shipment.domain;

import com.courier.CourierApplication;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.shipment.application.DeliveryCollectionService;
import jakarta.persistence.EntityManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.courier.shared.company.CompanyContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The delivery_collections queries against a real MySQL: V277 applied by Flyway, the context up (Hibernate validates the
 * schema and every {@code @Query}), the previous-QR LIKE with its '!' escape, the optional branch on BINARY(16), and the
 * Razorpay webhook settling a delivery QR with real method security and no logged-in user.
 *
 * <p>Runs only when a datasource is given, e.g.
 * {@code mvn -Dtest=DeliveryCollectionRepositoryIT -Dspring.datasource.url=jdbc:mysql://127.0.0.1:3407/db ... test}.
 * The transaction is rolled back (foreign-key checks off inside it).
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class DeliveryCollectionRepositoryIT {

    @Autowired
    private DeliveryCollectionRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Flyway flyway;

    @Autowired
    private DeliveryCollectionService deliveryCollections;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private CompanyPaymentGatewayResolver gatewayResolver;

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void queriesRunOnMysql() {
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("276");
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID company = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID branch1 = UUID.randomUUID();
        UUID branch2 = UUID.randomUUID();
        CompanyContext.setCompanyId(company);

        UUID a = row(company, branch1, "A", "ONLINE", "PAID", "qr_A", "qr_X1,qr_Y2", Instant.parse("2026-12-17T10:00:00Z"));
        UUID b = row(company, branch2, "B", "ONLINE", "PAID", null, null, Instant.parse("2026-12-17T11:00:00Z"));
        row(company, branch1, "C", "CASH", "PAID", null, "qr_C", Instant.parse("2026-12-17T12:00:00Z"));
        row(company, branch1, "D", "ONLINE", "PENDING", "qr_D", "qrXAB", null);
        row(other, branch1, "E", "ONLINE", "PAID", null, null, Instant.parse("2026-12-17T13:00:00Z"));
        // paid 420 online, charges rose, reopened to PENDING with a top-up QR: the 420 must still be listed (N1)
        UUID f = row(company, branch1, "F", "ONLINE", "PENDING", "qr_F2", "qr_F1", Instant.parse("2026-12-17T09:00:00Z"));
        // pending, nothing captured: never listed
        row(company, branch1, "G", "ONLINE", "PENDING", "qr_G", null, null);

        assertThat(repository.findByPreviousQrId("qr_Y2")).map(DeliveryCollection::getShipmentId).contains(a);
        assertThat(repository.findByPreviousQrId("qr_X1")).map(DeliveryCollection::getShipmentId).contains(a);
        assertThat(repository.findByPreviousQrId("qr_C")).map(DeliveryCollection::getShipmentNumber).contains("C");
        // '_' is escaped: qr_AB must not match qrXAB
        assertThat(repository.findByPreviousQrId("qr_AB")).isEmpty();
        assertThat(repository.findByPreviousQrId("qr_X")).isEmpty();

        assertThat(repository.findFirstByGatewayQrId("qr_A")).map(DeliveryCollection::getShipmentId).contains(a);
        assertThat(repository.findByShipmentWithinCompany(b, company)).isPresent();
        assertThat(repository.findByShipmentWithinCompany(b, other)).isEmpty();

        assertThat(repository.findPaidOnlineByBranch(company, null)).extracting(DeliveryCollection::getShipmentId)
                .containsExactly(b, a, f);
        assertThat(repository.findPaidOnlineByBranch(company, branch1)).extracting(DeliveryCollection::getShipmentId)
                .containsExactly(a, f);
        assertThat(repository.findPaidOnlineByBranch(company, branch1).get(1).getPaidAmount()).isEqualByComparingTo("420.00");
        assertThat(repository.findPaidOnlineByBranch(company, branch2)).extracting(DeliveryCollection::getShipmentId)
                .containsExactly(b);
        assertThat(repository.findPaidOnlineByBranch(company, UUID.randomUUID())).isEmpty();
    }

    /**
     * C3: the Razorpay webhook has no logged-in user. With the real method security in place and an empty security
     * context, a delivery QR's payment settles the collection (what is due is read without any secured service).
     */
    @Test
    void webhookSettlesWithoutLoggedInUser() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID company = UUID.randomUUID();
        UUID mode = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        jdbc.update("INSERT INTO master_payment_modes (id, company_id, code, name, collect_at_delivery, created_at, updated_at) "
                + "VALUES (?,?,'TOPAY','To Pay',1,NOW(6),NOW(6))", bytes(mode), bytes(company));
        jdbc.update("INSERT INTO shipments (id, company_id, shipment_number, tracking_number, status, actual_weight, "
                + "chargeable_weight, booking_branch_id, booking_date, delivery_pincode, pickup_pincode, payment_mode_id, "
                + "receiver_address, receiver_contact, receiver_name, sender_address, sender_contact, sender_name, service_type_id, "
                + "created_at, updated_at) VALUES (?,?,?,?,'OUT_FOR_DELIVERY',1,1,?,CURDATE(),'400001','411001',?,'a','1','r','a','1','s',?,"
                + "NOW(6),NOW(6))", bytes(shipment), bytes(company), "WH-" + shipment.toString().substring(0, 8),
                "T" + shipment.toString().substring(0, 12), bytes(UUID.randomUUID()), bytes(mode), bytes(UUID.randomUUID()));
        jdbc.update("INSERT INTO shipment_charges (id, company_id, shipment_id, net_amount, created_at, updated_at) "
                + "VALUES (?,?,?,450,NOW(6),NOW(6))", bytes(UUID.randomUUID()), bytes(company), bytes(shipment));
        jdbc.update("INSERT INTO delivery_collections (id, company_id, shipment_id, shipment_number, branch_id, method, status, "
                + "amount, gateway_qr_id, created_at, updated_at) VALUES (?,?,?,'WH',?,'ONLINE','PENDING',450,'qr_IT1',NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(shipment), bytes(UUID.randomUUID()));
        PaymentGatewayPort gateway = mock(PaymentGatewayPort.class);
        when(gatewayResolver.resolve(company)).thenReturn(gateway);
        when(gateway.fetchQrPayments("qr_IT1")).thenReturn(List.of(
                new PaymentGatewayPort.GatewayPayment("RAZORPAY", "pay_IT1", null, new BigDecimal("450.00"), "INR", true)));
        CompanyContext.clear();
        SecurityContextHolder.clearContext();

        assertThat(deliveryCollections.settleFromWebhook("qr_IT1")).isTrue();
        entityManager.flush();

        assertThat(jdbc.queryForObject("SELECT status FROM delivery_collections WHERE gateway_qr_id = 'qr_IT1'", String.class))
                .isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT gateway_payment_id FROM delivery_collections WHERE gateway_qr_id = 'qr_IT1'",
                String.class)).isEqualTo("pay_IT1");
    }

    /** R3: a part payment arriving by webhook after a failed attempt (not out for delivery) is recorded and listed. */
    @Test
    void webhookRecordsPartPaymentOffDelivery() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID company = UUID.randomUUID();
        UUID mode = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        jdbc.update("INSERT INTO master_payment_modes (id, company_id, code, name, collect_at_delivery, created_at, updated_at) "
                + "VALUES (?,?,'TOPAY','To Pay',1,NOW(6),NOW(6))", bytes(mode), bytes(company));
        jdbc.update("INSERT INTO shipments (id, company_id, shipment_number, tracking_number, status, actual_weight, "
                + "chargeable_weight, booking_branch_id, booking_date, delivery_pincode, pickup_pincode, payment_mode_id, "
                + "receiver_address, receiver_contact, receiver_name, sender_address, sender_contact, sender_name, service_type_id, "
                + "created_at, updated_at) VALUES (?,?,?,?,'IN_SCAN',1,1,?,CURDATE(),'400001','411001',?,'a','1','r','a','1','s',?,"
                + "NOW(6),NOW(6))", bytes(shipment), bytes(company), "PP-" + shipment.toString().substring(0, 8),
                "T" + shipment.toString().substring(0, 12), bytes(UUID.randomUUID()), bytes(mode), bytes(UUID.randomUUID()));
        jdbc.update("INSERT INTO shipment_charges (id, company_id, shipment_id, net_amount, created_at, updated_at) "
                + "VALUES (?,?,?,450,NOW(6),NOW(6))", bytes(UUID.randomUUID()), bytes(company), bytes(shipment));
        jdbc.update("INSERT INTO delivery_collections (id, company_id, shipment_id, shipment_number, branch_id, method, status, "
                + "amount, gateway_qr_id, created_at, updated_at) VALUES (?,?,?,'PP',?,'ONLINE','PENDING',450,'qr_IT2',NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(shipment), bytes(branch));
        PaymentGatewayPort gateway = mock(PaymentGatewayPort.class);
        when(gatewayResolver.resolve(company)).thenReturn(gateway);
        when(gateway.fetchQrPayments("qr_IT2")).thenReturn(List.of(
                new PaymentGatewayPort.GatewayPayment("RAZORPAY", "pay_IT2", null, new BigDecimal("400.00"), "INR", true)));
        CompanyContext.clear();
        SecurityContextHolder.clearContext();

        assertThat(deliveryCollections.settleFromWebhook("qr_IT2")).isTrue();
        entityManager.flush();
        entityManager.clear();

        assertThat(jdbc.queryForObject("SELECT status FROM delivery_collections WHERE gateway_qr_id = 'qr_IT2'", String.class))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM delivery_collections WHERE gateway_qr_id = 'qr_IT2'",
                BigDecimal.class)).isEqualByComparingTo("400.00");
        CompanyContext.setCompanyId(company);
        assertThat(repository.findPaidOnlineByBranch(company, branch)).singleElement()
                .satisfies(c -> assertThat(c.getPaidAmount()).isEqualByComparingTo("400.00"));
    }

    private UUID row(UUID company, UUID branch, String number, String method, String status, String qrId,
                     String previous, Instant paidAt) {
        UUID shipment = UUID.randomUUID();
        jdbc.update("INSERT INTO delivery_collections (id, company_id, shipment_id, shipment_number, branch_id, method, "
                        + "status, amount, gateway_qr_id, previous_qr_ids, paid_amount, paid_at, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,NOW(6),NOW(6))",
                bytes(UUID.randomUUID()), bytes(company), bytes(shipment), number, bytes(branch), method, status,
                new BigDecimal("420.00"), qrId, previous, paidAt == null ? null : new BigDecimal("420.00"),
                paidAt == null ? null : Timestamp.from(paidAt));
        return shipment;
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
