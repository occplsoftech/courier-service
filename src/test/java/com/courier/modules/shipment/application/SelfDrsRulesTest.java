package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SelfDrsRulesTest {

    private static final UUID MINE = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final UUID ME = UUID.randomUUID();

    private static Shipment shipment(ShipmentStatus status, UUID booking, UUID delivery) {
        Shipment s = Shipment.builder().trackingNumber("AWB1").bookingBranchId(booking).deliveryBranchId(delivery).build();
        s.forceStatus(status);
        return s;
    }

    private static Optional<DeliveryAssignment> assignedTo(UUID user) {
        DeliveryAssignment a = DeliveryAssignment.builder().build();
        a.setDeliveryUserId(user);
        return Optional.of(a);
    }

    @Test
    void localBookingAtMyBranchIsOk() {
        SelfDrsRules.Verdict v = SelfDrsRules.judge(shipment(ShipmentStatus.BOOKED, MINE, null), MINE, ME, Optional.empty());
        assertThat(v.ok()).isTrue();
        assertThat(v.kind()).isEqualTo(SelfDrsRules.Kind.LOCAL_BOOKING);
    }

    @Test
    void inScannedAtMyBranchIsOk() {
        SelfDrsRules.Verdict v = SelfDrsRules.judge(shipment(ShipmentStatus.IN_SCAN, OTHER, MINE), MINE, ME, Optional.empty());
        assertThat(v.ok()).isTrue();
        assertThat(v.kind()).isEqualTo(SelfDrsRules.Kind.IN_SCANNED);
    }

    @Test
    void inScannedAtOtherBranchRejected() {
        assertThat(SelfDrsRules.judge(shipment(ShipmentStatus.IN_SCAN, MINE, OTHER), MINE, ME, Optional.empty()).reason())
                .isEqualTo("Not at your branch.");
    }

    @Test
    void bookedElsewhereRejected() {
        assertThat(SelfDrsRules.judge(shipment(ShipmentStatus.BOOKED, OTHER, null), MINE, ME, Optional.empty()).reason())
                .isEqualTo("Not at your branch.");
    }

    @Test
    void manifestedBookingRejected() {
        Shipment s = shipment(ShipmentStatus.MANIFEST_CREATED, MINE, null);
        s.setManifestId(UUID.randomUUID());
        assertThat(SelfDrsRules.judge(s, MINE, ME, Optional.empty()).reason()).startsWith("Not ready for delivery");
    }

    @Test
    void onMyDrs() {
        assertThat(SelfDrsRules.judge(shipment(ShipmentStatus.OUT_FOR_DELIVERY, OTHER, MINE), MINE, ME, assignedTo(ME)).reason())
                .isEqualTo("Already on your DRS.");
        assertThat(SelfDrsRules.judge(shipment(ShipmentStatus.OUT_FOR_DELIVERY, OTHER, MINE), MINE, ME, assignedTo(ME)).mine())
                .isTrue();
    }

    @Test
    void onOtherDrs() {
        assertThat(SelfDrsRules.judge(shipment(ShipmentStatus.OUT_FOR_DELIVERY, OTHER, MINE), MINE, ME,
                assignedTo(UUID.randomUUID())).reason()).isEqualTo("Already on another DRS.");
    }

    @Test
    void rtoRejected() {
        Shipment s = shipment(ShipmentStatus.IN_SCAN, OTHER, MINE);
        s.setRto(true);
        assertThat(SelfDrsRules.judge(s, MINE, ME, Optional.empty()).reason()).isEqualTo("Being returned to the sender.");
    }

    @Test
    void deliveredRejected() {
        assertThat(SelfDrsRules.judge(shipment(ShipmentStatus.DELIVERED, OTHER, MINE), MINE, ME, Optional.empty()).reason())
                .isEqualTo("Already delivered.");
    }
}
