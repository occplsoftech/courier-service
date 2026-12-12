package com.courier.modules.vendorbilling.application;

import com.courier.modules.vendorbilling.application.RateCardCommand.AddonCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.FixedCustomerCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.ShareCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.SlabCmd;
import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RateCardRulesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    static LineCmd perKg(Leg leg, String pins, BigDecimal rate) {
        return new LineCmd(leg, pins, null, null, null, null, RateBasis.PER_KG, rate, null, null, null, null, null, null,
                null, null, null, null, List.of());
    }

    static LineCmd slab(Leg leg, List<SlabCmd> slabs) {
        return new LineCmd(leg, null, null, null, null, null, RateBasis.SLAB_KG, null, null, null, null, null, null, null,
                null, null, null, null, slabs);
    }

    static RateCardCommand card(List<LineCmd> lines, List<AddonCmd> addons, List<ShareCmd> shares) {
        return new RateCardCommand(UUID.randomUUID(), PartnerRole.VENDOR, LocalDate.of(2027, 1, 1), null, null,
                WeightType.CHARGEABLE, d("4500"), null, null, d("0.5"), null, null, null, lines, addons, shares);
    }

    @Test
    void aGoodCardHasNoProblems() {
        assertThat(RateCardRules.problems(card(List.of(perKg(Leg.LAST_MILE, null, d("12"))),
                List.of(new AddonCmd(null, AddonCode.FUEL, AddonCalc.PCT_OF_FREIGHT, d("10"), null)),
                List.of(new ShareCmd(CollectionComponent.TOPAY_FREIGHT, d("100")))))).isEmpty();
    }

    @Test
    void headerChecks() {
        RateCardCommand c = new RateCardCommand(null, PartnerRole.VENDOR, LocalDate.of(2027, 2, 1), LocalDate.of(2027, 1, 1),
                null, WeightType.CHARGEABLE, null, null, null, d("0"), null, null, null, List.of(), List.of(), List.of());
        assertThat(RateCardRules.problems(c)).containsExactly(
                "The end date is before the start date.",
                "A chargeable-weight card needs the volumetric divisor (e.g. 4500) or the CFT factor.",
                "The rounding step must be above 0 and at most 10 kg (usually 0.5 or 1).",
                "Add at least one rate line.");
    }

    @Test
    void slabsMustStartAtZeroAndFollowOn() {
        assertThat(RateCardRules.slabProblems(List.of(new SlabCmd(d("0"), d("5"), d("20")), new SlabCmd(d("5"), null, d("15")))))
                .isEmpty();
        assertThat(RateCardRules.slabProblems(List.of(new SlabCmd(d("1"), d("5"), d("20")))))
                .containsExactly("the first slab starts at 0 kg.");
        assertThat(RateCardRules.slabProblems(List.of(new SlabCmd(d("0"), d("5"), d("20")), new SlabCmd(d("6"), null, d("15")))))
                .containsExactly("slabs must follow on without gaps or overlaps (one starts at 6 kg).");
        assertThat(RateCardRules.slabProblems(List.of(new SlabCmd(d("0"), null, d("20")), new SlabCmd(d("5"), null, d("15")))))
                .containsExactly("only the last slab may be open-ended.");
        assertThat(RateCardRules.slabProblems(List.of())).containsExactly("add the weight slabs.");
    }

    @Test
    void lineChecks() {
        LineCmd twoLanes = new LineCmd(Leg.LAST_MILE, "411001", null, UUID.randomUUID(), null, null, RateBasis.PER_KG, d("10"),
                null, null, null, null, null, null, null, null, null, null, List.of());
        assertThat(RateCardRules.lineProblems(twoLanes)).containsExactly("give one destination only: pincodes, a city, a district or a zone.");
        assertThat(RateCardRules.lineProblems(perKg(Leg.LAST_MILE, "411001, 41100", d("10"))))
                .containsExactly("these aren't 6-digit pincodes: 41100.");
        assertThat(RateCardRules.lineProblems(perKg(Leg.LAST_MILE, null, null))).containsExactly("enter the rate.");
        LineCmd fwdOnLastMile = new LineCmd(Leg.LAST_MILE, null, null, null, null, null, RateBasis.PCT_OF_FORWARD, null, null,
                null, null, null, null, null, null, d("50"), RateBasis.SLAB_KG, d("5"), List.of());
        assertThat(RateCardRules.lineProblems(fwdOnLastMile)).containsExactly(
                "a share of the forward freight is only for RTO or reverse pickup.",
                "the fallback is per kg, per box or per LR.");
        LineCmd fallbackOnPerKg = new LineCmd(Leg.RTO, null, null, null, null, null, RateBasis.PER_KG, d("10"), null, null, null,
                null, null, null, null, null, RateBasis.PER_LR, d("30"), List.of());
        assertThat(RateCardRules.lineProblems(fallbackOnPerKg)).containsExactly("only a share of forward freight takes a fallback.");
    }

    @Test
    void twoLinesForTheSameLaneAreRefused() {
        assertThat(RateCardRules.ties(List.of(perKg(Leg.LAST_MILE, "411001,411002", d("10")),
                perKg(Leg.LAST_MILE, "411002", d("12")), perKg(Leg.RTO, "411002", d("12")))))
                .containsExactly("Two lines price last mile to pincode 411002; keep one.");
        assertThat(RateCardRules.ties(List.of(perKg(Leg.LAST_MILE, null, d("10")), perKg(Leg.LAST_MILE, "", d("12")))))
                .containsExactly("Two lines price last mile to every destination (default); keep one.");
    }

    @Test
    void addonAndShareChecks() {
        List<String> p = RateCardRules.problems(card(List.of(perKg(Leg.LAST_MILE, null, d("12"))),
                List.of(new AddonCmd(null, AddonCode.FUEL, AddonCalc.PCT_OF_FREIGHT, d("120"), null),
                        new AddonCmd(null, AddonCode.FUEL, AddonCalc.PCT_OF_FREIGHT, d("10"), null)),
                List.of(new ShareCmd(CollectionComponent.COD, d("101")), new ShareCmd(CollectionComponent.COD, d("50")))));
        assertThat(p).hasSize(4);
        assertThat(p.get(0)).contains("at most 100");
        assertThat(p.get(1)).contains("entered twice");
        assertThat(p.get(2)).contains("0 to 100%");
        assertThat(p.get(3)).contains("entered twice");
    }

    @Test
    void pincodesAreCleanedAndDeduplicated() {
        assertThat(RateCardRules.pincodes(" 411001, 411002 411001;x ")).containsExactly("411001", "411002");
    }

    static LineCmd fixed(Leg leg, FixedMode mode, BigDecimal groupAmount, Integer cap, BigDecimal overCap, List<FixedCustomerCmd> ticked) {
        return new LineCmd(leg, null, null, null, null, null, RateBasis.MONTHLY_FIXED, null, null, null, null, null, null, null,
                null, null, null, null, List.of(), mode, groupAmount, true, cap, overCap, ticked);
    }

    private static FixedCustomerCmd ticked(UUID id, String amount, LocalDate from, LocalDate to) {
        return new FixedCustomerCmd(id, amount == null ? null : d(amount), from, to, true, null, null);
    }

    @Test
    void monthlyFixedLines() {
        UUID apex = UUID.randomUUID();
        LocalDate jan = LocalDate.of(2027, 1, 1);
        LineCmd perCustomer = fixed(Leg.LAST_MILE, FixedMode.PER_CUSTOMER, null, null, null, List.of(ticked(apex, "15000", jan, null)));
        assertThat(RateCardRules.problems(card(List.of(perCustomer, perKg(Leg.LAST_MILE, null, d("10"))), List.of(), List.of()))).isEmpty();

        assertThat(RateCardRules.lineProblems(fixed(Leg.LAST_MILE, null, null, null, null, List.of()))).containsExactly(
                "choose an amount per customer or one amount for the group.", "tick at least one customer.");
        assertThat(RateCardRules.lineProblems(fixed(Leg.LAST_MILE, FixedMode.PER_CUSTOMER, null, null, null,
                List.of(ticked(apex, null, jan, jan.minusDays(1)), new FixedCustomerCmd(apex, d("1"), jan, null, true, 10, null)))))
                .containsExactly("a customer is ticked twice.",
                        "give each customer the date it is covered from (and to, if it ends), the end not before the start.",
                        "enter each customer's monthly amount.",
                        "give a customer's LR cap and its rate above the cap together (cap 0 or more).");
        assertThat(RateCardRules.lineProblems(fixed(Leg.LAST_MILE, FixedMode.GROUP, null, 15, null, List.of(ticked(apex, null, jan, null)))))
                .containsExactly("enter the group's monthly amount.",
                        "give the group's LR cap and its rate above the cap together (cap 0 or more).");
        LineCmd withLane = new LineCmd(Leg.LAST_MILE, "411001", null, null, null, null, RateBasis.MONTHLY_FIXED, null, null, null, null,
                null, null, null, null, null, null, null, List.of(), FixedMode.GROUP, d("25000"), true, null, null,
                List.of(ticked(apex, null, jan, null)));
        assertThat(RateCardRules.lineProblems(withLane))
                .containsExactly("a monthly fixed line has no destination: it covers the ticked customers wherever they go.");
    }

    @Test
    void aCustomerOnTwoFixedLinesOfOneLegAtOnceIsRefused() {
        UUID apex = UUID.randomUUID();
        LocalDate jan = LocalDate.of(2027, 1, 1);
        LineCmd a = fixed(Leg.LAST_MILE, FixedMode.PER_CUSTOMER, null, null, null, List.of(ticked(apex, "15000", jan, LocalDate.of(2027, 3, 31))));
        LineCmd b = fixed(Leg.LAST_MILE, FixedMode.GROUP, d("25000"), null, null, List.of(ticked(apex, null, LocalDate.of(2027, 3, 1), null)));
        LineCmd later = fixed(Leg.LAST_MILE, FixedMode.GROUP, d("25000"), null, null, List.of(ticked(apex, null, LocalDate.of(2027, 4, 1), null)));
        LineCmd otherLeg = fixed(Leg.FIRST_MILE, FixedMode.GROUP, d("25000"), null, null, List.of(ticked(apex, null, jan, null)));
        assertThat(RateCardRules.problems(card(List.of(a, b), List.of(), List.of())))
                .containsExactly("A customer is ticked on two monthly fixed lines for last mile at the same time; keep one.");
        assertThat(RateCardRules.problems(card(List.of(a, later, otherLeg), List.of(), List.of()))).isEmpty();
    }
}
