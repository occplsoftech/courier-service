package com.courier.modules.cashbill.application;

import com.courier.modules.pricing.domain.RoundingRule;
import com.courier.modules.shipment.domain.ShipmentCharge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class CashBillTaxTest {

    private static final BigDecimal PCT = new BigDecimal("18.00");

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void addsUp(CashBillTax.Figures f) {
        assertThat(f.taxable().add(f.nonTaxable()).add(f.gst()).add(f.roundOff())).isEqualByComparingTo(f.total());
        assertThat(f.lines().stream().map(CashBillTax.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(f.taxable());
    }

    @Test
    @DisplayName("same state: the GST charged is split into equal CGST and SGST and the total is what was charged")
    void intraState() {
        var f = CashBillTax.of(ShipmentCharge.builder().freight(d("150")).docketCharge(d("40")).handlingCharge(d("40"))
                .gstAmount(d("34.2")).roundOff(d("0.8")).netAmount(d("225")).build(), BigDecimal.ZERO, PCT, true);
        assertThat(f.taxable()).isEqualByComparingTo("190");
        assertThat(f.cgst()).isEqualByComparingTo("17.10").isEqualByComparingTo(f.sgst());
        assertThat(f.igst()).isZero();
        assertThat(f.gstPercent()).isEqualByComparingTo("18");
        assertThat(f.roundOff()).isEqualByComparingTo("0.80");
        assertThat(f.total()).isEqualByComparingTo("225");
        addsUp(f);
    }

    @Test
    @DisplayName("another state: IGST; an odd paisa of CGST + SGST goes to the round-off")
    void interStateAndOddPaisa() {
        ShipmentCharge c = ShipmentCharge.builder().freight(d("100.05")).gstAmount(d("18.01")).netAmount(d("118.06")).build();
        var inter = CashBillTax.of(c, BigDecimal.ZERO, PCT, false);
        assertThat(inter.igst()).isEqualByComparingTo("18.01");
        assertThat(inter.cgst()).isZero();
        addsUp(inter);
        var intra = CashBillTax.of(c, BigDecimal.ZERO, PCT, true);
        assertThat(intra.cgst()).isEqualByComparingTo("9.00").isEqualByComparingTo(intra.sgst());
        assertThat(intra.roundOff()).isEqualByComparingTo("0.01");
        addsUp(intra);
    }

    @Test
    @DisplayName("appointment delivery and additional charges carry no GST and stay out of the taxable value")
    void nonTaxable() {
        var f = CashBillTax.of(ShipmentCharge.builder().freight(d("100")).appointmentDeliveryCharge(d("50"))
                .gstAmount(d("18")).netAmount(d("168")).build(), d("25"), PCT, true);
        assertThat(f.taxable()).isEqualByComparingTo("100");
        assertThat(f.nonTaxable()).isEqualByComparingTo("75");
        assertThat(f.total()).isEqualByComparingTo("193");
        assertThat(f.gstPercent()).isEqualByComparingTo("18");
        addsUp(f);
    }

    @Test
    @DisplayName("no GST charged: the bill shows none, whatever the company's rate is now")
    void noGstCharged() {
        var f = CashBillTax.of(ShipmentCharge.builder().freight(d("84")).netAmount(d("84")).build(), BigDecimal.ZERO, PCT, true);
        assertThat(f.gst()).isZero();
        assertThat(f.gstPercent()).isZero();
        assertThat(f.taxable()).isEqualByComparingTo("84");
        addsUp(f);
    }

    @Test
    @DisplayName("GST added on the bill: on top of the taxable value only, total to the whole rupee as at booking")
    void gstAdded() {
        var none = CashBillTax.of(ShipmentCharge.builder().freight(d("84")).appointmentDeliveryCharge(d("50")).netAmount(d("134")).build(),
                BigDecimal.ZERO, PCT, true);
        var intra = CashBillTax.withGst(none, PCT, RoundingRule.NEAREST_ONE, true);
        assertThat(intra.cgst()).isEqualByComparingTo("7.56").isEqualByComparingTo(intra.sgst());
        assertThat(intra.total()).isEqualByComparingTo("149");
        assertThat(intra.roundOff()).isEqualByComparingTo("-0.12");
        addsUp(intra);
        var inter = CashBillTax.withGst(none, PCT, RoundingRule.NEAREST_ONE, false);
        assertThat(inter.igst()).isEqualByComparingTo("15.12");
        assertThat(inter.total()).isEqualByComparingTo("149");
        addsUp(inter);
    }

    @Test
    @DisplayName("booked at another rate: the rate is worked back from the amounts; a discount shows in Other charges")
    void otherRateAndDiscount() {
        var f = CashBillTax.of(ShipmentCharge.builder().freight(d("200")).discountAmount(d("50")).gstAmount(d("7.5"))
                .netAmount(d("157.5")).build(), BigDecimal.ZERO, PCT, true);
        assertThat(f.gstPercent()).isEqualByComparingTo("5");
        assertThat(f.lines()).last().isEqualTo(new CashBillTax.Line("Other charges", d("-50.00")));
        addsUp(f);
    }
}
