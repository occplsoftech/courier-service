package com.courier.modules.shipment.infrastructure;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.finance.domain.PendingCommissionPort.PendingCommission;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.OpenCommission;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShipmentPendingCommissionDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID NOT_INSTANT = UUID.randomUUID();
    private static final UUID NOTHING_OPEN = UUID.randomUUID();
    private static final UUID CASH = UUID.randomUUID();
    private static final UUID TO_PAY = UUID.randomUUID();

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final BranchService branches = mock(BranchService.class);
    private final PaymentModeService modes = mock(PaymentModeService.class);
    private final ShipmentPendingCommissionDirectory directory =
            new ShipmentPendingCommissionDirectory(shipments, branches, modes);

    private static OpenCommission open(UUID branch, ShipmentStatus status, UUID mode, String freight, String other) {
        return new OpenCommission(branch, status, mode, freight == null ? null : new BigDecimal(freight),
                other == null ? null : new BigDecimal(other));
    }

    @Test
    void paidCommissionIsPendingUntilInScanAndToPayUntilDelivery() {
        PaymentMode cash = mock(PaymentMode.class);
        when(cash.isCollectAtBooking()).thenReturn(true);
        PaymentMode toPay = mock(PaymentMode.class);
        when(toPay.isCollectAtDelivery()).thenReturn(true);
        when(modes.getById(CASH)).thenReturn(cash);
        when(modes.getById(TO_PAY)).thenReturn(toPay);
        when(branches.instantCommissionOf(BRANCH)).thenReturn(true);
        when(shipments.sumCommissionByBookingBranch(eq(COMPANY), any(), any())).thenReturn(List.of(
                open(BRANCH, ShipmentStatus.BOOKED, CASH, "10", "2"),
                open(BRANCH, ShipmentStatus.DISPATCHED, CASH, "5", null),
                open(BRANCH, ShipmentStatus.IN_SCAN, CASH, "100", "100"),
                open(BRANCH, ShipmentStatus.BOOKED, TO_PAY, "7", "1"),
                open(BRANCH, ShipmentStatus.OUT_FOR_DELIVERY, TO_PAY, "3", "0"),
                open(NOT_INSTANT, ShipmentStatus.BOOKED, CASH, "50", "50")));

        Map<UUID, PendingCommission> pending =
                directory.pendingCommissionFor(List.of(BRANCH, NOT_INSTANT, NOTHING_OPEN), COMPANY);

        assertThat(pending).containsOnlyKeys(BRANCH);
        assertThat(pending.get(BRANCH).bookingPending()).isEqualByComparingTo("17");
        assertThat(pending.get(BRANCH).deliveryPending()).isEqualByComparingTo("11");
    }

    @Test
    void noBranchesAsksNothing() {
        assertThat(directory.pendingCommissionFor(List.of(), COMPANY)).isEmpty();
    }
}
