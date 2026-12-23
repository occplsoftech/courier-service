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

    @Test
    @DisplayName("who did a step: the company's role names, else the system roles; where from: browser or app, and IP")
    void userAndDevice() {
        assertThat(ShipmentActivityService.roles("Branch Clerk", "OPERATOR")).isEqualTo("Branch Clerk");
        assertThat(ShipmentActivityService.roles(null, "BRANCH_MANAGER,OPERATOR")).isEqualTo("Branch manager, Operator");
        assertThat(ShipmentActivityService.roles(null, null)).isNull();
        assertThat(ShipmentActivityService.device(
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36", "49.36.10.2"))
                .isEqualTo("Chrome on Windows · IP 49.36.10.2");
        assertThat(ShipmentActivityService.device("okhttp/4.12.0 (Linux; Android 14)", null)).isEqualTo("Android app");
        assertThat(ShipmentActivityService.device(null, null)).isNull();
    }

    @org.junit.jupiter.api.Test
    void forwardingNumberChangeReadsWell() {
        java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
        d.put("shipmentNumber", "PUN-7"); d.put("forwarderNumber", "CL-55871"); d.put("previousForwarderNumber", "CL-1");
        org.assertj.core.api.Assertions.assertThat(ShipmentActivityService.describe(d)).isEqualTo("Forwarding No. CL-55871 · was CL-1");
    }

    private static ShipmentActivityService.Activity step(String at, String title, String details, String user) {
        return new ShipmentActivityService.Activity(java.time.Instant.parse(at), "DELIVERY", title, details, user, null, null, null);
    }

    @Test
    @DisplayName("a failed attempt entered by someone other than that run's rider says so; the rider's own does not")
    void officeEntries() {
        Map<String, String> riders = Map.of("2026-12-19T06:18:00Z", "Rider: Saurabh", "2026-12-21T05:59:00Z", "Rider: Amol",
                "2026-12-22T06:00:00Z", "Co-loader: Fast");
        Map<String, String> ids = Map.of("2026-12-19T06:18:00Z", "AA", "2026-12-21T05:59:00Z", "BB");
        var list = new java.util.ArrayList<>(java.util.List.of(
                step("2026-12-19T06:18:01Z", "Out for delivery", null, "CC|Office"),
                step("2026-12-21T05:55:00Z", "Received (in-scan)", "Delivery attempt 1 failed: On hold (CLOSED)", "CC|Office"),
                step("2026-12-21T05:59:01Z", "Out for delivery", null, "CC|Office"),
                step("2026-12-21T07:00:00Z", "Delivery attempt 2 failed: On hold", null, "CC|Office"),
                step("2026-12-21T08:00:00Z", "Delivery attempt 3 failed: On hold", null, "BB|Amol"),
                step("2026-12-21T08:30:00Z", "Delivery attempt 4 failed: On hold", null, "DD|"),
                step("2026-12-22T06:00:01Z", "Out for delivery", null, "CC|Office"),
                step("2026-12-22T07:00:00Z", "Delivery attempt 5 failed: On hold", null, "CC|Office")));
        ShipmentActivityService.markOfficeEntries(list, riders, ids);
        assertThat(list).extracting(ShipmentActivityService.Activity::details).containsExactly(null,
                "Delivery attempt 1 failed: On hold (CLOSED) · Entered by office for rider Saurabh", null,
                "Entered by office for rider Amol", null, null, null, null);
    }

    @Test
    @DisplayName("a rejected entry names the reason chosen, and app or browser")
    void rejectedEntry() {
        assertThat(ShipmentActivityService.reasonSuffix("PREMISES_CLOSED")).isEqualTo(": Premises closed");
        assertThat(ShipmentActivityService.reasonSuffix("NOPE")).isEmpty();
        assertThat(ShipmentActivityService.reasonSuffix(null)).isEmpty();
        assertThat(ShipmentActivityService.loggedDevice("Unknown", "Unknown", "42.1.1.1")).isEqualTo("App (not a web browser) · IP 42.1.1.1");
        assertThat(ShipmentActivityService.loggedDevice("Chrome", "Windows", null)).isEqualTo("Chrome on Windows");
    }
}
