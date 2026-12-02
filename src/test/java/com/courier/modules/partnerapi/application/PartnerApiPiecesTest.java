package com.courier.modules.partnerapi.application;

import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The partner API's building blocks: signing, the public status codes, the AWB series, the label barcode, safe URLs. */
class PartnerApiPiecesTest {

    @Test
    @DisplayName("signature: HMAC-SHA256 over timestamp, method, path and body; any change to them breaks it")
    void signature() {
        String sts = PartnerSignature.stringToSign("1764700000", "post", "/api/partner/v1/shipments", "{\"a\":1}");
        assertThat(sts).isEqualTo("1764700000\nPOST\n/api/partner/v1/shipments\n{\"a\":1}");
        String sig = PartnerSignature.sign("sk_secret", sts);
        assertThat(sig).hasSize(64).matches("[0-9a-f]+");
        assertThat(PartnerSignature.matches(sig, sig.toUpperCase())).isTrue();
        assertThat(PartnerSignature.matches(sig, PartnerSignature.sign("sk_other", sts))).isFalse();
        assertThat(PartnerSignature.matches(sig, PartnerSignature.sign("sk_secret", sts.replace("{\"a\":1}", "{\"a\":2}")))).isFalse();
        assertThat(PartnerSignature.matches(sig, null)).isFalse();
        // Known answer (RFC 4231 style check of our wiring): HMAC-SHA256("key", "The quick brown fox jumps over the lazy dog")
        assertThat(PartnerSignature.sign("key", "The quick brown fox jumps over the lazy dog"))
                .isEqualTo("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
    }

    @Test
    @DisplayName("timestamp: within five minutes of our clock")
    void freshness() {
        assertThat(PartnerSignature.fresh("1000", 1000 + 299)).isTrue();
        assertThat(PartnerSignature.fresh("1000", 1000 - 300)).isTrue();
        assertThat(PartnerSignature.fresh("1000", 1000 + 301)).isFalse();
        assertThat(PartnerSignature.fresh("abc", 1000)).isFalse();
    }

    @Test
    @DisplayName("status lines map to the fixed public codes; internal notes are not sent")
    void statusCodes() {
        PartnerStatus st = new PartnerStatus(null, null, null, null);
        assertThat(st.event(ShipmentStatus.BOOKED, null, "Shipment booked", false).code()).isEqualTo("BOOKED");
        assertThat(st.event(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.BOOKED, "Added to manifest", false).code()).isEqualTo("MANIFESTED");
        assertThat(st.event(ShipmentStatus.DISPATCHED, ShipmentStatus.MANIFEST_CREATED, "x", false).code()).isEqualTo("IN_TRANSIT");
        assertThat(st.event(ShipmentStatus.IN_SCAN, ShipmentStatus.DISPATCHED, "In scan", false).code()).isEqualTo("REACHED_HUB");
        assertThat(st.event(ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.IN_SCAN, "DRS D1", false).code()).isEqualTo("OUT_FOR_DELIVERY");
        PartnerStatus.Event failed = st.event(ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY,
                "Delivery attempt 1 failed: Door locked", false);
        assertThat(failed.code()).isEqualTo("DELIVERY_FAILED");
        assertThat(failed.description()).contains("Door locked");
        assertThat(st.event(ShipmentStatus.DELIVERED, ShipmentStatus.OUT_FOR_DELIVERY, "Delivered to Ram", false).code()).isEqualTo("DELIVERED");
        assertThat(st.event(ShipmentStatus.IN_SCAN, ShipmentStatus.IN_SCAN, "Return to sender started: refused", true).code()).isEqualTo("RTO_INITIATED");
        assertThat(st.event(ShipmentStatus.DISPATCHED, ShipmentStatus.MANIFEST_CREATED, "x", true).code()).isEqualTo("RTO_IN_TRANSIT");
        assertThat(st.event(ShipmentStatus.RETURNED, ShipmentStatus.IN_SCAN, "Returned to sender", true).code()).isEqualTo("RTO_DELIVERED");
        assertThat(st.event(ShipmentStatus.CANCELLED, ShipmentStatus.BOOKED, "Wrong address", false).description()).isEqualTo("Wrong address");
        assertThat(st.event(ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY, "Taken off DRS D1", false)).isNull();
        assertThat(st.event(ShipmentStatus.IN_SCAN, ShipmentStatus.IN_SCAN, "Delivery choice: reattempt", false)).isNull();
        assertThat(PartnerStatus.CODES).contains("POD_UPLOADED");
    }

    @Test
    @DisplayName("AWB: the customer's prefix and a 6-digit serial")
    void awb() {
        assertThat(PartnerApiService.awbOf("GS0001", 1)).isEqualTo("GS0001-000001");
        assertThat(PartnerApiService.awbOf("GS", 1234567)).isEqualTo("GS-1234567");
    }

    @Test
    @DisplayName("label barcode: every Code 128 pattern is 11 modules (stop 13) with an even bar total, all different; checksum per the standard")
    void code128() {
        Set<String> seen = new HashSet<>();
        for (int v = 0; v <= 106; v++) {
            List<Integer> one = PartnerLabelPdf.Code128.widths(String.valueOf((char) (32 + Math.min(v, 94))));
            assertThat(one).isNotEmpty();
        }
        String[] patterns = patterns();
        for (int i = 0; i < patterns.length; i++) {
            String p = patterns[i];
            int sum = 0, bars = 0;
            for (int k = 0; k < p.length(); k++) {
                int w = p.charAt(k) - '0';
                sum += w;
                if (k % 2 == 0) bars += w;
            }
            assertThat(sum).as("pattern %d", i).isEqualTo(i == 106 ? 13 : 11);
            assertThat(bars % 2).as("bars of pattern %d", i).isZero();
            assertThat(seen.add(p)).as("pattern %d unique", i).isTrue();
        }
        // "PJJ123C" in set B: 104 + 48·1 + 42·2 + 42·3 + 17·4 + 18·5 + 19·6 + 35·7 = 879; 879 mod 103 = 55
        List<Integer> v = PartnerLabelPdf.Code128.values("PJJ123C");
        assertThat(v.get(0)).isEqualTo(104);
        assertThat(v.get(v.size() - 2)).isEqualTo(55);
        assertThat(v.get(v.size() - 1)).isEqualTo(106);
    }

    private static String[] patterns() {
        try {
            var f = PartnerLabelPdf.Code128.class.getDeclaredField("PATTERNS");
            f.setAccessible(true);
            return (String[]) f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("label: a PDF that starts and ends as one")
    void label() {
        com.courier.modules.shipment.domain.Shipment s = new com.courier.modules.shipment.domain.Shipment();
        s.setShipmentNumber("GS0001-000001");
        s.setReceiverName("Ram (Sharma) \\ Traders");
        s.setReceiverAddress("Flat 4, Shivaji Nagar, near the long road that goes on and on to the station, Pune");
        s.setDeliveryPincode("411005");
        byte[] pdf = PartnerLabelPdf.render(s, "GrandSpeed", "Surface", "ORD-1");
        String text = new String(pdf, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertThat(text).startsWith("%PDF-1.4").endsWith("%%EOF\n").contains("AWB  GS0001-000001").contains("Ram \\(Sharma\\) \\\\ Traders");
    }

    @Test
    @DisplayName("status updates go only to an https address on the public internet")
    void urls() {
        assertThatThrownBy(() -> PartnerWebhooks.PartnerUrls.check("http://example.com/hook")).hasMessageContaining("https");
        assertThatThrownBy(() -> PartnerWebhooks.PartnerUrls.check("https://127.0.0.1/hook")).hasMessageContaining("public");
        assertThatThrownBy(() -> PartnerWebhooks.PartnerUrls.check("https://10.1.2.3/hook")).hasMessageContaining("public");
        assertThatThrownBy(() -> PartnerWebhooks.PartnerUrls.check("https://169.254.169.254/latest")).hasMessageContaining("public");
        assertThatThrownBy(() -> PartnerWebhooks.PartnerUrls.check("not a url")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("retries: 1 min, 5 min, 15 min, 1 h, 6 h, 24 h")
    void retries() {
        assertThat(PartnerWebhooks.RETRIES).hasSize(6);
        assertThat(PartnerWebhooks.RETRIES.get(5).toHours()).isEqualTo(24);
    }
}
