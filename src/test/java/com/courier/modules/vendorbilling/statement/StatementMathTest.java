package com.courier.modules.vendorbilling.statement;

import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.statement.StatementMath.Taxed;
import com.courier.modules.vendorbilling.statement.StatementMath.Totals;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Exact-rupee checks for statement money and TDS. */
class StatementMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static Tds.Terms terms(Constitution c, String pan, String rate) {
        return new Tds.Terms("194C", rate == null ? null : d(rate), c, pan, false, null, d("30000"), d("100000"));
    }

    /** Spec acceptance test 10: ₹5,000 delivery + ₹100 to-pay share, 18% GST, 1% TDS, ₹1,200 collections → ₹4,767.00. */
    @Test
    void specStatementExample() {
        Totals t = StatementMath.totals(List.of(new Taxed(GstType.FORWARD, d("18"), d("5000")), new Taxed(GstType.FORWARD, d("18"), d("100"))));
        assertThat(t.taxable()).isEqualByComparingTo("5100.00");
        assertThat(t.forwardGst()).isEqualByComparingTo("918.00");
        assertThat(t.invoiceValue()).isEqualByComparingTo("6018.00");
        // the year's earlier statements already passed the annual threshold with TDS deducted
        Tds.Result tds = Tds.of(terms(Constitution.INDIVIDUAL, "ABCPE1234F", null), t.taxable(), d("120000"), d("120000"));
        assertThat(tds.amount()).isEqualByComparingTo("51.00");
        assertThat(StatementMath.net(t.invoiceValue(), tds.amount(), d("1200"), BigDecimal.ZERO)).isEqualByComparingTo("4767.00");
    }

    @Test
    void rcmGstIsShownButNeverPaidAndGroupsAreWorkedOnTheirOwnTaxable() {
        Totals t = StatementMath.totals(List.of(
                new Taxed(GstType.RCM, d("5"), d("1000.10")), new Taxed(GstType.RCM, d("5.00"), d("0.10")),
                new Taxed(GstType.FORWARD, d("12"), d("500")), new Taxed(GstType.NONE, d("18"), d("250")),
                new Taxed(GstType.FORWARD, d("12"), d("-100")))); // a debit note
        assertThat(t.gst()).hasSize(3);
        assertThat(t.rcmGst()).isEqualByComparingTo("50.01"); // 5% of 1,000.20, not 50.01 + 0.01 summed per line
        assertThat(t.forwardGst()).isEqualByComparingTo("48.00");
        assertThat(t.taxable()).isEqualByComparingTo("1650.20");
        assertThat(t.invoiceValue()).isEqualByComparingTo("1698.20");
    }

    @Test
    void aReceivableBroughtForwardCanMakeTheNetNegative() {
        assertThat(StatementMath.net(d("300"), BigDecimal.ZERO, BigDecimal.ZERO, d("-450"))).isEqualByComparingTo("-150.00");
    }

    @Test
    void noTdsWithinBothThresholds() {
        Tds.Result r = Tds.of(terms(Constitution.FIRM, "AAAFP1234Q", null), d("25000"), d("70000"), BigDecimal.ZERO);
        assertThat(r.amount()).isEqualByComparingTo("0");
        assertThat(r.working()).isEqualTo("No TDS yet: this statement ₹25,000.00 is within ₹30,000.00, and the year's total ₹95,000.00 is within ₹1,00,000.00.");
    }

    @Test
    void aSingleBillAboveThirtyThousandIsTaxedAtTwoPercentForAFirm() {
        Tds.Result r = Tds.of(terms(Constitution.FIRM, "AAAFP1234Q", null), d("30000.50"), BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(r.rate()).isEqualByComparingTo("2");
        assertThat(r.amount()).isEqualByComparingTo("600.00"); // 600.01 → whole rupees
        assertThat(r.working()).startsWith("194C at 2% for a firm or company on ₹30,000.50 = ₹600.00");
    }

    @Test
    void crossingTheAnnualThresholdCatchesUpEarlierBillsWithoutTds() {
        Tds.Result r = Tds.of(terms(Constitution.INDIVIDUAL, "ABCPE1234F", null), d("20000"), d("90000"), BigDecimal.ZERO);
        assertThat(r.base()).isEqualByComparingTo("110000");
        assertThat(r.amount()).isEqualByComparingTo("1100.00");
        assertThat(r.working()).contains("includes ₹90,000.00 billed earlier this year without TDS");
        // the next month only its own amount
        Tds.Result next = Tds.of(terms(Constitution.INDIVIDUAL, "ABCPE1234F", null), d("5000"), d("110000"), d("110000"));
        assertThat(next.amount()).isEqualByComparingTo("50.00");
    }

    @Test
    void withoutPanTwentyPercentEvenIfARateIsSet() {
        Tds.Result r = Tds.of(terms(Constitution.INDIVIDUAL, " ", "1"), d("40000"), BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(r.amount()).isEqualByComparingTo("8000.00");
        assertThat(r.working()).contains("20% because no PAN is on file");
    }

    @Test
    void anExemptPartnerOrNothingTaxableHasNoTds() {
        Tds.Terms ex = new Tds.Terms("194C", null, Constitution.INDIVIDUAL, "ABCPE1234F", true, "Transporter, 10 vehicles", d("30000"), d("100000"));
        assertThat(Tds.of(ex, d("90000"), d("500000"), BigDecimal.ZERO).working()).isEqualTo("No TDS: exempt (Transporter, 10 vehicles).");
        assertThat(Tds.of(terms(Constitution.FIRM, "X", null), d("-10"), d("500000"), BigDecimal.ZERO).amount()).isEqualByComparingTo("0");
    }

    @Test
    void ownRateWins() {
        assertThat(Tds.of(terms(Constitution.FIRM, "AAAFP1234Q", "0.5"), d("40000"), BigDecimal.ZERO, BigDecimal.ZERO).amount())
                .isEqualByComparingTo("200.00");
    }
}
