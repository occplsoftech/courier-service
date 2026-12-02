package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The pieces of the shipment Activity list that turn stored records into readable lines. */
class ShipmentActivityServiceTest {

    @Test
    @DisplayName("an edit's audit details read as the changes and the new amount")
    void describe() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("shipmentNumber", "OCC123");
        d.put("changes", "Receiver: Ram → Shyam");
        d.put("previousNetAmount", "520");
        d.put("netAmount", "590");
        d.put("deliveryUserId", "x");
        assertThat(ShipmentActivityService.describe(d)).isEqualTo("Receiver: Ram → Shyam · Net amount 590 (was 520)");
        assertThat(ShipmentActivityService.describe(Map.of("shipmentNumber", "OCC123"))).isNull();
    }

    @Test
    @DisplayName("the DRS number a history line names; older lines say just DRS")
    void drsOf() {
        assertThat(ShipmentActivityService.drsOf("DRS DRS-00012")).isEqualTo("DRS-00012");
        assertThat(ShipmentActivityService.drsOf("DRS (local delivery from the booking branch) D-7")).isEqualTo("D-7");
        assertThat(ShipmentActivityService.drsOf("Taken off DRS D-7")).isEqualTo("D-7");
        assertThat(ShipmentActivityService.drsOf("DRS")).isNull();
        assertThat(ShipmentActivityService.drsOf("Delivered to Ram")).isNull();
    }

    @Test
    @DisplayName("an edit records what changed, old → new; a type shows only that it changed")
    void editChanges() {
        Shipment s = new Shipment();
        s.setReceiverName("Ram");
        s.setActualWeight(new BigDecimal("2.00"));
        s.setServiceTypeId(java.util.UUID.randomUUID());
        Map<String, String> before = ShipmentServiceImpl.editSnapshot(s);
        s.setReceiverName("Shyam");
        s.setActualWeight(new BigDecimal("3.5"));
        s.setServiceTypeId(java.util.UUID.randomUUID());
        s.setRemarks("fragile");
        assertThat(ShipmentServiceImpl.editChanges(before, ShipmentServiceImpl.editSnapshot(s)))
                .isEqualTo("Receiver: Ram → Shyam; Weight (kg): 2 → 3.5; Service type changed; Remarks: — → fragile");
        assertThat(ShipmentServiceImpl.editChanges(before, before)).isEmpty();
    }

    @Test
    void humanise() {
        assertThat(ShipmentActivityService.humanise("UPI_QR")).isEqualTo("Upi qr");
        assertThat(ShipmentActivityService.humanise(null)).isNull();
    }
}
