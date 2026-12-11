package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ShipmentBoxServiceTest {

    private static final UUID SHIPMENT = UUID.randomUUID();

    private static List<ShipmentBox> apply(List<ShipmentBox> existing, List<ShipmentBox> changed) {
        List<ShipmentBox> all = new ArrayList<>(existing);
        for (ShipmentBox c : changed) if (!all.contains(c)) all.add(c);
        return all;
    }

    @Test
    void makesOneLabelledBoxPerPackage() {
        List<ShipmentBox> made = ShipmentBoxService.sync("115451", SHIPMENT, 3, List.of());
        assertThat(made).extracting(ShipmentBox::getLabel).containsExactly("115451-001", "115451-002", "115451-003");
        assertThat(made).allMatch(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE && b.getShipmentId().equals(SHIPMENT));
    }

    @Test
    void isIdempotentAndFollowsThePackageCountBothWays() {
        List<ShipmentBox> boxes = ShipmentBoxService.sync("A1", SHIPMENT, 2, List.of());
        assertThat(ShipmentBoxService.sync("A1", SHIPMENT, 2, boxes)).isEmpty();

        boxes = apply(boxes, ShipmentBoxService.sync("A1", SHIPMENT, 4, boxes));     // grows
        assertThat(boxes).hasSize(4);

        List<ShipmentBox> shrink = ShipmentBoxService.sync("A1", SHIPMENT, 1, boxes); // shrinks: 2..4 removed, not deleted
        assertThat(shrink).extracting(ShipmentBox::getBoxNo).containsExactlyInAnyOrder(2, 3, 4);
        assertThat(boxes).filteredOn(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE).extracting(ShipmentBox::getBoxNo).containsExactly(1);

        List<ShipmentBox> back = ShipmentBoxService.sync("A1", SHIPMENT, 3, boxes);   // grows again: same rows reused
        assertThat(back).extracting(ShipmentBox::getBoxNo).containsExactlyInAnyOrder(2, 3);
        assertThat(boxes).hasSize(4);
    }

    @Test
    void relabelsWhenTheShipmentNumberChanges() {
        List<ShipmentBox> boxes = ShipmentBoxService.sync("OLD", SHIPMENT, 1, List.of());
        assertThat(ShipmentBoxService.sync("NEW", SHIPMENT, 1, boxes)).extracting(ShipmentBox::getLabel).containsExactly("NEW-001");
    }

    @Test
    void capsAtTheThreeDigitLabelLimit() {
        assertThat(ShipmentBoxService.boxCount(null)).isEqualTo(1);
        assertThat(ShipmentBoxService.boxCount(0)).isEqualTo(1);
        assertThat(ShipmentBoxService.boxCount(5000)).isEqualTo(999);
    }
}
