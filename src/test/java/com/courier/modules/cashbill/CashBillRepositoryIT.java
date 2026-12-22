package com.courier.modules.cashbill;

import com.courier.CourierApplication;
import com.courier.modules.cashbill.domain.CashBill;
import com.courier.modules.cashbill.domain.CashBillRepository;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V288 against a real MySQL. Runs only when a datasource is given, e.g.
 * {@code mvn -Dtest=CashBillRepositoryIT -Dspring.datasource.url=jdbc:mysql://127.0.0.1:3407/db ... test}. Rolled back.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class CashBillRepositoryIT {

    @Autowired
    private CashBillRepository bills;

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
        UUID shipment = UUID.randomUUID();
        CashBill first = bills.saveAndFlush(bill(shipment, 1));
        assertThat(bills.findLive(company, shipment)).contains(first);
        assertThat(bills.findLive(UUID.randomUUID(), shipment)).isEmpty();

        first.setStatus(CashBill.Status.CANCELLED);
        bills.saveAndFlush(first);
        assertThat(bills.findLive(company, shipment)).isEmpty();
        bills.saveAndFlush(bill(shipment, 2));
        assertThatThrownBy(() -> bills.saveAndFlush(bill(shipment, 3))).isInstanceOf(DataIntegrityViolationException.class);
    }
}
