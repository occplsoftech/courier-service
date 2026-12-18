package com.courier.modules.shipment.api;

import com.courier.modules.shipment.domain.Shipment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BulkTrackMatchTest {

    private static Shipment shipment(String number, String forwarder) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setShipmentNumber(number);
        s.setTrackingNumber("AWB" + number);
        s.setForwarderNumber(forwarder);
        return s;
    }

    @Test
    @DisplayName("each pasted number finds its shipment by AWB, shipment number or forwarder number")
    void matchesAnyNumber() {
        Shipment a = shipment("1", "FWD-A");
        Shipment b = shipment("2", null);

        Map<String, Shipment> m = ShipmentController.matchNumbers(List.of("AWB1", "2", "FWD-A", "nope"), List.of(a, b));

        assertThat(m).containsEntry("AWB1", a).containsEntry("2", b).containsEntry("FWD-A", a).doesNotContainKey("nope");
    }

    @Test
    @DisplayName("our own number beats a forwarder number that happens to be the same text")
    void ownNumberBeatsForwarderNumber() {
        Shipment own = shipment("700", null);
        Shipment other = shipment("701", "700");

        assertThat(ShipmentController.matchNumbers(List.of("700"), List.of(other, own))).containsEntry("700", own);
    }
}
