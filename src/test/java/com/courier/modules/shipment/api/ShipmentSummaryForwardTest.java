package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** List rows carry what the Shipment Booking report shows: origin pincode and the courier partner's AWB. */
class ShipmentSummaryForwardTest {

    private final ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), mock(SignedLinks.class));

    @Test
    @DisplayName("a forwarded shipment's row has the partner and its AWB; a plain one has neither")
    void forwardOnRow() {
        Shipment s = new Shipment();
        s.setPickupPincode("411030");
        s.setForwarderNumber("CL-778");
        s.setForwardProvider("DELHIVERY");
        s.setForwardAwb("1490811234567");

        var row = mapper.toSummary(s, null, null, null, null, null, null);
        assertThat(row.pickupPincode()).isEqualTo("411030");
        assertThat(row.forwarderNumber()).isEqualTo("CL-778");
        assertThat(row.forwardProvider()).isEqualTo("DELHIVERY");
        assertThat(row.forwardAwb()).isEqualTo("1490811234567");

        var plain = mapper.toSummary(new Shipment(), null, null, null, null, null, null);
        assertThat(plain.forwardProvider()).isNull();
        assertThat(plain.forwardAwb()).isNull();
    }

    @Test
    void listRowCarriesTheEnteredBoxSizesOnly() {
        var sized = new com.courier.modules.shipment.domain.ShipmentItem();
        sized.setQuantity(2);
        sized.setLengthCm(new java.math.BigDecimal("30"));
        var unsized = new com.courier.modules.shipment.domain.ShipmentItem();

        var boxes = mapper.toSummary(new Shipment(), null, null, null, null, null, null, java.util.List.of(sized, unsized)).boxes();
        assertThat(boxes).hasSize(1);
        assertThat(boxes.get(0).quantity()).isEqualTo(2);
        assertThat(boxes.get(0).lengthCm()).isEqualByComparingTo("30");
        assertThat(mapper.toSummary(new Shipment(), null, null, null, null, null, null, java.util.List.of(unsized)).boxes()).isNull();
    }
}
