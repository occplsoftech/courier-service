package com.courier.modules.international.application;

import com.courier.CourierApplication;
import com.courier.modules.international.application.InternationalBookingService.BookCommand;
import com.courier.modules.international.application.InternationalBookingService.Booked;
import com.courier.modules.international.application.InternationalBookingService.Charges;
import com.courier.modules.international.application.InternationalBookingService.CourierCommand;
import com.courier.modules.international.application.InternationalBookingService.PackageLine;
import com.courier.modules.international.domain.IntlEnums.BillType;
import com.courier.modules.international.domain.IntlEnums.Direction;
import com.courier.modules.international.domain.IntlEnums.KycType;
import com.courier.modules.international.domain.IntlEnums.PayBy;
import com.courier.modules.international.domain.IntlEnums.Product;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.company.CompanyContext;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Books an international shipment and corrects it against a real MySQL.
 *
 * <p>Needs a reachable MySQL, so Surefire's default pattern does not run it: {@code mvn -Dtest=InternationalEditIT test}.
 * Runs in a transaction that is rolled back (foreign-key checks off inside it).
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
class InternationalEditIT {

    @Autowired private InternationalBookingService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void correctsABooking() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        CompanyContext.setCompanyId(company);
        var admin = new AuthenticatedUser(UUID.randomUUID(), company, "a@test", Set.of("COMPANY_ADMIN"), Set.of(), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        jdbc.update("INSERT INTO branches (id, company_id, branch_code, branch_name, status, created_at, updated_at) "
                + "VALUES (?,?,'B1','Pune','ACTIVE',NOW(6),NOW(6))", bytes(branch), bytes(company));
        jdbc.update("INSERT INTO master_payment_modes (id, company_id, code, name, status, collect_at_booking, collect_at_delivery, "
                + "created_at, updated_at) VALUES (?,?,'PAID','Paid','ACTIVE',1,0,NOW(6),NOW(6))", bytes(UUID.randomUUID()), bytes(company));
        jdbc.update("INSERT INTO master_service_types (id, company_id, code, name, status, created_at, updated_at) "
                + "VALUES (?,?,'AIR','Air','ACTIVE',NOW(6),NOW(6))", bytes(UUID.randomUUID()), bytes(company));
        UUID courier = service.createCourier(new CourierCommand("DHL", "DHL Express", new BigDecimal("10"), true)).getId();

        Booked first = service.book(command(courier, "John", "1000", List.of(row(2, "3.5"), row(1, "1"))));
        UUID id = first.shipment().getId();
        sync();
        Long version = service.get(id).shipment().getVersion();
        service.updateCourier(courier, new CourierCommand("DHL", "DHL Express", new BigDecimal("25"), false));
        sync();

        service.update(id, version, command(courier, "John Smith", "2000", List.of(row(1, "4"))));
        sync();

        Booked now = service.get(id);
        assertThat(now.shipment().getReceiverName()).isEqualTo("John Smith");
        assertThat(now.shipment().getShipmentNumber()).isEqualTo("AWBTEST1");
        assertThat(now.shipment().getVersion()).isGreaterThan(version);
        assertThat(now.boxes()).singleElement().satisfies(b -> assertThat(b.actualWeight()).isEqualByComparingTo("4"));
        assertThat(now.charge().getNetAmount()).as("booked fuel 10%, not the master's 25%").isEqualByComparingTo("2200.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shipment_charges WHERE shipment_id = ?", Integer.class, (Object) bytes(id))).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT field_name FROM shipment_field_changes WHERE shipment_id = ? AND source = 'INTERNATIONAL'",
                String.class, (Object) bytes(id)))
                .contains("Receiver", "Boxes", "Freight", "Total amount").doesNotContain("KYC number", "Forward number", "Payment mode");

        assertThatThrownBy(() -> service.update(id, version, command(courier, "Old copy", "1", List.of(row(1, "1")))))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    private void sync() {
        em.flush();
        em.clear();
    }

    private static PackageLine row(int boxes, String weight) {
        return new PackageLine(boxes, new BigDecimal(weight), null, null, null, null);
    }

    private BookCommand command(UUID courier, String consignee, String freight, List<PackageLine> rows) {
        return new BookCommand(branch, null, Direction.EXPORT, BillType.CASH, Product.NON_DOCUMENT, courier, "AWBTEST1", "FW1", "Clothes",
                null, "Ravi Shah", "9876543210", "12 MG Road, Pune", "411001", "Maharashtra", "Pune", KycType.PAN, "ABCDE1234F",
                consignee, null, "1 High St", "London", "SW1A 1AA", "GB", "United Kingdom", "+44 20 7946 0000", null, rows,
                new Charges(new BigDecimal(freight), null, null, null, null, null, null, null, null), PayBy.CASH, null, new BigDecimal("5000"));
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
