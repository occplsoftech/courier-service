package com.courier.modules.shipment.application;

import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentTotals;
import com.courier.modules.shipment.domain.ShipmentTotals.Pieces;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.courier.modules.shipment.domain.ShipmentStatus.BOOKED;
import static com.courier.modules.shipment.domain.ShipmentStatus.CANCELLED;
import static com.courier.modules.shipment.domain.ShipmentStatus.DELIVERED;
import static com.courier.modules.shipment.domain.ShipmentStatus.RETURNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShipmentReportTotalsTest {

    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID LATUR = UUID.randomUUID();
    private static final UUID NAGPUR = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();
    private static final UUID TO_PAY = UUID.randomUUID();
    private static final UUID CREDIT = UUID.randomUUID();

    /** Net is 100, total commission 10, on freight 6, on other 3, company 1, ODA 5 and other charges 2, each times {@code charged}. */
    private static ShipmentTotals row(UUID from, UUID to, ShipmentStatus status, UUID mode, long shipments, long charged) {
        return new ShipmentTotals(from, to, status, mode, shipments, charged, BigDecimal.valueOf(shipments),
                times(charged, 100), times(charged, 6), times(charged, 3), times(charged, 1), times(charged, 10),
                times(charged, 5), times(charged, 2));
    }

    private static BigDecimal times(long n, int value) {
        return n == 0 ? null : BigDecimal.valueOf(n * value);
    }

    private final List<ShipmentTotals> totals = List.of(
            row(LATUR, PUNE, DELIVERED, CREDIT, 1, 1),
            row(PUNE, LATUR, DELIVERED, PAID, 4, 4),
            row(PUNE, null, BOOKED, TO_PAY, 3, 2),
            row(PUNE, LATUR, RETURNED, PAID, 1, 1),
            row(PUNE, NAGPUR, CANCELLED, CREDIT, 2, 0));

    @Test
    void summaryAddsUpEveryGroup() {
        var s = ShipmentReportTotals.summary(totals);
        assertThat(s.totalCount()).isEqualTo(11);
        assertThat(s.totalNetAmount()).isEqualByComparingTo("800");
        assertThat(s.totalChargeableWeight()).isEqualByComparingTo("11");
        assertThat(s.statusCounts()).isEqualTo(Map.of(DELIVERED, 5L, BOOKED, 3L, RETURNED, 1L, CANCELLED, 2L));
    }

    @Test
    void commissionCountsOnlyChargedShipmentsHighestFirst() {
        var rows = ShipmentReportTotals.commission(totals);
        assertThat(rows).extracting("bookingBranchId").containsExactly(PUNE, LATUR);
        assertThat(rows.get(0).shipmentCount()).isEqualTo(7);
        assertThat(rows.get(0).totalCommission()).isEqualByComparingTo("70");
        assertThat(ShipmentReportTotals.commission(List.of(totals.get(4)))).isEmpty();
    }

    @Test
    void performanceSplitsByOutcome() {
        var pune = ShipmentReportTotals.performance(totals).get(0);
        assertThat(pune.shipmentCount()).isEqualTo(10);
        assertThat(List.of(pune.deliveredCount(), pune.inTransitCount(), pune.returnedCount(), pune.cancelledCount()))
                .containsExactly(4L, 3L, 1L, 2L);
    }

    @Test
    void vendorAuditSplitsPaidAndToPayAndPaysDeliveryPerPiece() {
        PaymentMode paid = mock(PaymentMode.class);
        when(paid.isCollectAtBooking()).thenReturn(true);
        PaymentMode toPay = mock(PaymentMode.class);
        when(toPay.isCollectAtDelivery()).thenReturn(true);
        List<Pieces> pieces = List.of(new Pieces(PUNE, LATUR, DELIVERED, PAID, 9), new Pieces(PUNE, null, BOOKED, TO_PAY, 4),
                new Pieces(LATUR, PUNE, DELIVERED, CREDIT, 2), new Pieces(PUNE, NAGPUR, CANCELLED, CREDIT, 7));

        var rows = ShipmentReportTotals.vendorAudit(totals, pieces,
                Map.of(PAID, paid, TO_PAY, toPay, CREDIT, mock(PaymentMode.class)), branch -> new BigDecimal("3"));

        assertThat(rows).extracting("branchId").containsExactly(PUNE, LATUR);
        var pune = rows.get(0);
        assertThat(List.of(pune.paidOrderCount(), pune.paidOrderQuantity(), pune.topayOrderCount(), pune.topayOrderQuantity(),
                pune.totalBookedOrderCount(), pune.totalDeliveredOrderCount(), pune.cancelledOrderCount()))
                .containsExactly(5L, 9L, 3L, 4L, 10L, 1L, 2L);
        assertThat(rows.get(1).totalDeliveredOrderCount()).isEqualTo(4);
        assertThat(rows.get(1).deliveryCommission()).isEqualByComparingTo("27");
    }
}
