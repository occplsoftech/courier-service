package com.courier.modules.cashbill;

import com.courier.CourierApplication;
import com.courier.modules.cashbill.domain.CashBill;
import com.courier.modules.cashbill.domain.CashBillRepository;
import com.courier.modules.cashbill.domain.CashBillShipment;
import com.courier.modules.cashbill.domain.CashBillShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V288 and V294 against a real MySQL. Runs only when a datasource is given, e.g.
 * {@code mvn -Dtest=CashBillRepositoryIT -Dspring.datasource.url=jdbc:mysql://127.0.0.1:3407/db ... test}. Rolled back.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class CashBillRepositoryIT {

    @Autowired
    private CashBillRepository bills;

    @Autowired
    private CashBillShipmentRepository billShipments;

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static CashBill bill(UUID shipment, int no) {
        BigDecimal zero = BigDecimal.ZERO;
        return CashBill.builder().shipmentId(shipment).shipmentNumber("S1").billNumber("CB/2026-27/000" + no).seriesFy("2026-27")
                .seriesNo(no).billDate(LocalDate.of(2026, 12, 22)).status(CashBill.Status.ISSUED).customerName("A").chargeLines("[]")
                .taxableAmount(zero).nonTaxableAmount(zero).gstPercent(zero).cgstAmount(zero).sgstAmount(zero).igstAmount(zero)
                .roundOff(zero).totalAmount(zero).build();
    }

    private static CashBillShipment line(CashBill bill, int no, UUID shipment) {
        return CashBillShipment.builder().billId(bill.getId()).lineNo(no).shipmentId(shipment).live(true).shipmentNumber("S" + no)
                .bookingDate(LocalDate.of(2026, 12, 20)).receiverName("R").numberOfPackages(1).chargeableWeight(BigDecimal.ONE)
                .amount(BigDecimal.TEN).build();
    }

    @Test
    void seriesAndOneLiveBillPerShipment() {
        UUID company = UUID.randomUUID();
        byte[] c = TimeOrderedUuid.toBytes(company);
        bills.advanceSeries(c, "2026-27");
        assertThat(bills.lastNo(c, "2026-27")).isEqualTo(1);
        bills.advanceSeries(c, "2026-27");
        assertThat(bills.lastNo(c, "2026-27")).isEqualTo(2);
        bills.advanceSeries(c, "2027-28");
        assertThat(bills.lastNo(c, "2027-28")).isEqualTo(1);

        CompanyContext.setCompanyId(company);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        CashBill first = bills.saveAndFlush(bill(a, 1));
        List<CashBillShipment> lines = billShipments.saveAllAndFlush(List.of(line(first, 2, b), line(first, 1, a)));
        // Found from either shipment, in the bill's order, and only within the company.
        assertThat(bills.findLive(company, a)).contains(first);
        assertThat(bills.findLive(company, b)).contains(first);
        assertThat(bills.findLive(UUID.randomUUID(), a)).isEmpty();
        assertThat(billShipments.findByBill(company, first.getId())).extracting(CashBillShipment::getShipmentNumber)
                .containsExactly("S1", "S2");

        first.setStatus(CashBill.Status.CANCELLED);
        bills.saveAndFlush(first);
        lines.forEach(l -> l.setLive(null));
        billShipments.saveAllAndFlush(lines);
        assertThat(bills.findLive(company, a)).isEmpty();

        // Free again; cancelled lines do not count, a second live one is refused.
        CashBill second = bills.saveAndFlush(bill(a, 2));
        billShipments.saveAndFlush(line(second, 1, b));
        assertThat(bills.findLive(company, b)).contains(second);
        CashBill third = bills.saveAndFlush(bill(UUID.randomUUID(), 3));
        assertThatThrownBy(() -> billShipments.saveAndFlush(line(third, 1, b))).isInstanceOf(DataIntegrityViolationException.class);
    }
}
