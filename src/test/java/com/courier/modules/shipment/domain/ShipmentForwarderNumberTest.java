package com.courier.modules.shipment.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShipmentForwarderNumberTest {

    @Test
    void spacesInsideAForwarderNumberAreDropped() {
        Shipment s = new Shipment();

        s.setForwarderNumber(" MNM        1737738 555 ");
        assertThat(s.getForwarderNumber()).isEqualTo("MNM1737738555");

        s.setForwarderNumber("   ");
        assertThat(s.getForwarderNumber()).isNull();

        s.setForwarderNumber(null);
        assertThat(s.getForwarderNumber()).isNull();
    }
}
