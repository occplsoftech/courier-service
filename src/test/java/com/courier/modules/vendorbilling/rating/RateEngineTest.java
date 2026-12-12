package com.courier.modules.vendorbilling.rating;

import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.modules.vendorbilling.rating.RateTerms.Addon;
import com.courier.modules.vendorbilling.rating.RateTerms.Card;
import com.courier.modules.vendorbilling.rating.RateTerms.Destination;
import com.courier.modules.vendorbilling.rating.RateTerms.Line;
import com.courier.modules.vendorbilling.rating.RateTerms.Parcel;
import com.courier.modules.vendorbilling.rating.RateTerms.Piece;
import com.courier.modules.vendorbilling.rating.RateTerms.Slab;
import com.courier.modules.vendorbilling.rating.RateTerms.Unit;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exact-rupee checks: the specification's worked examples ("Rate engine" and "Leg charging") and the pricing order.
 * Parcels as in the spec: S-101 has 3 boxes, 24 kg actual, 32 kg chargeable (divisor 4500, per piece, 1 kg step);
 * S-107 has 1 box, 25 kg actual and chargeable, ODA pincode.
 */
class RateEngineTest {

    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();
    private static final UUID PUNE_DISTRICT = UUID.randomUUID();
    private static final Destination TO_PUNE = new Destination("411001", MUMBAI, PUNE, PUNE_DISTRICT, "WEST");

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static Piece box(String kg, int l, int w, int h) {
        return new Piece(d(kg), BigDecimal.valueOf(l), BigDecimal.valueOf(w), BigDecimal.valueOf(h));
    }

    /** 8 kg each; volumetric 10, 10.5, 10.5 kg → 10 + 11 + 11 = 32 kg chargeable. */
    private static Parcel s101() {
        return new Parcel("S-101", List.of(box("8", 50, 45, 20), box("8", 50, 45, 21), box("8", 50, 45, 21)), d("12000"),
                false, 0, 0, false, false, null);
    }

    /** 25 kg, volumetric 6 kg, ODA. */
    private static Parcel s107() {
        return new Parcel("S-107", List.of(box("25", 30, 30, 30)), d("5000"), true, 0, 0, false, false, null);
    }

    private static Line line(Leg leg, RateBasis basis, String rate) {
        return new Line(UUID.randomUUID(), leg, null, null, null, null, null, null, basis, d(rate), null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static Line withMinKg(Line l, String minKg) {
        return new Line(l.id(), l.leg(), l.destPincodes(), l.originCityId(), l.destCityId(), l.destDistrictId(), l.destZone(),
                l.laneLabel(), l.basis(), l.rate(), l.boxRate(), d(minKg), l.minCharge(), l.excessRate(), l.baseAmount(),
                l.baseKg(), l.extraKgStep(), l.pct(), l.fallbackBasis(), l.fallbackRate(), l.slabs());
    }

    private static Card card(WeightType type, List<Line> lines, List<Addon> addons) {
        return new Card(type, d("4500"), null, CompareLevel.PIECE, BigDecimal.ONE, lines, addons);
    }

    private static Unit unit(Leg leg, Parcel... ps) {
        return new Unit(leg, TO_PUNE, List.of(ps), 1);
    }

    /** Prices each shipment as its own LR and adds the totals. */
    private static BigDecimal perShipment(Card c, Leg leg, Parcel... ps) {
        BigDecimal t = BigDecimal.ZERO;
        for (Parcel p : ps) t = t.add(RateEngine.price(c, unit(leg, p)).total());
        return t;
    }

    private static final Addon ODA_200 = new Addon(Leg.LAST_MILE, AddonCode.ODA, AddonCalc.PER_LR, d("200"), null);

    @Test
    void weightsFollowTheCard() {
        Card c = card(WeightType.CHARGEABLE, List.of(), List.of());
        assertThat(RateEngine.parcelKg(c, s101())).isEqualByComparingTo("32");
        assertThat(RateEngine.parcelKg(c, s107())).isEqualByComparingTo("25");
        assertThat(RateEngine.parcelKg(card(WeightType.ACTUAL, List.of(), List.of()), s101())).isEqualByComparingTo("24");
        Card lr = new Card(WeightType.CHARGEABLE, d("4500"), null, CompareLevel.LR, d("0.5"), List.of(), List.of());
        assertThat(RateEngine.parcelKg(lr, s101())).isEqualByComparingTo("31"); // max(24, 30.9..) rounded up to 0.5
        assertThat(RateEngine.roundUp(d("10.01"), d("0.5"))).isEqualByComparingTo("10.5");
    }

    @Test
    void linehaulPerKgOnOneManifestLrWithDocket() {
        Card c = card(WeightType.CHARGEABLE, List.of(withMinKg(line(Leg.LINEHAUL, RateBasis.PER_KG, "12"), "50")),
                List.of(new Addon(Leg.LINEHAUL, AddonCode.DOCKET, AddonCalc.PER_LR, d("150"), null)));
        RatingResult r = RateEngine.price(c, unit(Leg.LINEHAUL, s101(), s107()));
        assertThat(r.billedKg()).isEqualByComparingTo("57");
        assertThat(r.freight()).isEqualByComparingTo("684.00");
        assertThat(r.total()).isEqualByComparingTo("834.00");
        assertThat(r.billedKgByParcel()).containsEntry("S-101", d("32")).containsEntry("S-107", d("25"));
    }

    @Test
    void lastMilePerKgChargeableAndActual() {
        List<Line> lines = List.of(withMinKg(line(Leg.LAST_MILE, RateBasis.PER_KG, "9"), "10"));
        assertThat(perShipment(card(WeightType.CHARGEABLE, lines, List.of(ODA_200)), Leg.LAST_MILE, s101(), s107()))
                .isEqualByComparingTo("713.00");
        assertThat(perShipment(card(WeightType.ACTUAL, lines, List.of(ODA_200)), Leg.LAST_MILE, s101(), s107()))
                .isEqualByComparingTo("641.00");
    }

    @Test
    void boxWithMinimumPlusKgAboveTheIncludedWeight() {
        Line l = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, null, null, null, RateBasis.BOX_MIN_PLUS_KG,
                null, d("60"), d("20"), d("250"), d("10"), null, null, null, null, null, null, null);
        assertThat(RateEngine.price(card(WeightType.CHARGEABLE, List.of(l), List.of()), unit(Leg.LAST_MILE, s101())).total())
                .isEqualByComparingTo("370.00");
        assertThat(perShipment(card(WeightType.CHARGEABLE, List.of(l), List.of()), Leg.LAST_MILE, s101(), s107()))
                .isEqualByComparingTo("670.00");
        assertThat(perShipment(card(WeightType.ACTUAL, List.of(l), List.of()), Leg.LAST_MILE, s101(), s107()))
                .isEqualByComparingTo("590.00");
    }

    @Test
    void aCityLineBeatsTheDefault() {
        Line def = line(Leg.LAST_MILE, RateBasis.PER_BOX, "45");
        Line pune = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, PUNE, null, null, "Pune", RateBasis.PER_BOX,
                d("40"), null, null, null, null, null, null, null, null, null, null, null);
        Card c = card(WeightType.CHARGEABLE, List.of(def, pune), List.of());
        assertThat(perShipment(c, Leg.LAST_MILE, s101(), s107())).isEqualByComparingTo("160.00");
        RatingResult r = RateEngine.price(c, unit(Leg.LAST_MILE, s101()));
        assertThat(r.lineId()).isEqualTo(pune.id());
        assertThat(r.laneLevel()).isEqualTo("CITY");
    }

    @Test
    void laneOrderPincodeOriginCityCityDistrictZoneDefault() {
        Line def = line(Leg.LAST_MILE, RateBasis.PER_LR, "1");
        Line zone = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, null, "west", null, RateBasis.PER_LR, d("2"),
                null, null, null, null, null, null, null, null, null, null, null);
        Line district = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, PUNE_DISTRICT, null, null, RateBasis.PER_LR,
                d("3"), null, null, null, null, null, null, null, null, null, null, null);
        Line city = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, PUNE, null, null, null, RateBasis.PER_LR, d("4"),
                null, null, null, null, null, null, null, null, null, null, null);
        Line cityFromMumbai = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, MUMBAI, PUNE, null, null, null, RateBasis.PER_LR,
                d("5"), null, null, null, null, null, null, null, null, null, null, null);
        Line cityFromElsewhere = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, UUID.randomUUID(), PUNE, null, null, null,
                RateBasis.PER_LR, d("9"), null, null, null, null, null, null, null, null, null, null, null);
        Line pin = new Line(UUID.randomUUID(), Leg.LAST_MILE, Set.of("411001", "411002"), null, null, null, null, null,
                RateBasis.PER_LR, d("6"), null, null, null, null, null, null, null, null, null, null, null);
        List<Line> all = new java.util.ArrayList<>(List.of(def, zone, district, city, cityFromMumbai, cityFromElsewhere, pin));
        String[] expected = {"6", "5", "4", "3", "2", "1"};
        for (String e : expected) {
            Card c = card(WeightType.ACTUAL, all, List.of());
            assertThat(RateEngine.price(c, unit(Leg.LAST_MILE, s107())).total()).as("level " + e).isEqualByComparingTo(e);
            all.removeIf(l -> l.rate().compareTo(d(e)) == 0);
        }
        Card none = card(WeightType.ACTUAL, List.of(line(Leg.LINEHAUL, RateBasis.PER_LR, "1")), List.of());
        assertThatThrownBy(() -> RateEngine.price(none, unit(Leg.LAST_MILE, s107())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No rate line for last mile to pincode 411001");
    }

    @Test
    void rtoAtHundredPercentOfForwardFreightOnly() {
        Line rto = new Line(UUID.randomUUID(), Leg.RTO, null, null, null, null, null, null, RateBasis.PCT_OF_FORWARD, null,
                null, null, null, null, null, null, null, d("100"), RateBasis.PER_LR, d("30"), null);
        Card c = card(WeightType.CHARGEABLE, List.of(rto), List.of(ODA_200));
        Parcel returned = new Parcel("S-107", s107().pieces(), null, true, 0, 0, false, false, d("45"));
        RatingResult r = RateEngine.price(c, unit(Leg.RTO, returned));
        assertThat(r.total()).isEqualByComparingTo("45.00"); // the ODA add-on is a last-mile one, not on RTO
        Parcel unknown = new Parcel("S-107", s107().pieces(), null, true, 0, 0, false, false, null);
        RatingResult fb = RateEngine.price(c, unit(Leg.RTO, unknown));
        assertThat(fb.basis()).isEqualTo(RateBasis.PER_LR);
        assertThat(fb.total()).isEqualByComparingTo("30.00");
    }

    @Test
    void legChargingSamePartnerBothRoles() {
        Line lhKg = withMinKg(line(Leg.LINEHAUL, RateBasis.PER_KG, "12"), "50");
        Line lhFree = line(Leg.LINEHAUL, RateBasis.FREE, "0");
        Line lmBox = line(Leg.LAST_MILE, RateBasis.PER_BOX, "45");
        Line lmFree = line(Leg.LAST_MILE, RateBasis.FREE, "0");
        Addon docket = new Addon(Leg.LINEHAUL, AddonCode.DOCKET, AddonCalc.PER_LR, d("150"), null);
        Addon fuelEverywhere = new Addon(null, AddonCode.FUEL, AddonCalc.PCT_OF_FREIGHT, d("10"), null);

        // free co-loading: the linehaul line is FREE and no linehaul add-on is entered, so linehaul costs nothing
        Card free = card(WeightType.CHARGEABLE, List.of(lhFree, lmBox), List.of(ODA_200));
        assertThat(RateEngine.price(free, unit(Leg.LINEHAUL, s101(), s107())).total()).isEqualByComparingTo("0.00");
        assertThat(perShipment(free, Leg.LAST_MILE, s101(), s107())).isEqualByComparingTo("380.00");

        Card both = card(WeightType.CHARGEABLE, List.of(lhKg, lmBox), List.of(docket, ODA_200));
        assertThat(RateEngine.price(both, unit(Leg.LINEHAUL, s101(), s107())).total()
                .add(perShipment(both, Leg.LAST_MILE, s101(), s107()))).isEqualByComparingTo("1214.00");

        Card deliveryFree = card(WeightType.CHARGEABLE, List.of(lhKg, lmFree), List.of(docket, fuelEverywhere));
        assertThat(RateEngine.price(deliveryFree, unit(Leg.LINEHAUL, s101(), s107())).total()).isEqualByComparingTo("902.40"); // 684 + 68.40 fuel + 150
        assertThat(perShipment(deliveryFree, Leg.LAST_MILE, s101(), s107())).isEqualByComparingTo("0.00"); // card-wide fuel skips FREE
    }

    @Test
    void addOnsInOrderWithTheirOwnMinimums() {
        Line l = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, null, null, null, RateBasis.PER_KG, d("9"), null,
                null, d("300"), null, null, null, null, null, null, null, null);
        Card c = card(WeightType.CHARGEABLE, List.of(l), List.of(
                new Addon(Leg.LAST_MILE, AddonCode.HANDLING, AddonCalc.PER_BOX, d("5"), d("20")),
                new Addon(null, AddonCode.FUEL, AddonCalc.PCT_OF_FREIGHT, d("12.5"), null),
                new Addon(null, AddonCode.FOV, AddonCalc.PCT_OF_VALUE, d("0.2"), d("100")),
                new Addon(Leg.LAST_MILE, AddonCode.REATTEMPT, AddonCalc.PER_ATTEMPT, d("25"), null)));
        Parcel p = new Parcel("S-200", s101().pieces(), d("12000"), false, 2, 0, false, false, null);
        RatingResult r = RateEngine.price(c, unit(Leg.LAST_MILE, p));
        assertThat(r.freight()).isEqualByComparingTo("300.00"); // 32 × 9 = 288 → line minimum 300
        assertThat(r.addons()).extracting(RatingResult.AddonAmount::code)
                .containsExactly(AddonCode.FUEL, AddonCode.FOV, AddonCode.HANDLING, AddonCode.REATTEMPT);
        assertThat(r.addons()).extracting(RatingResult.AddonAmount::amount).map(BigDecimal::toPlainString)
                .containsExactly("37.50", "100.00", "20.00", "50.00"); // fuel on 300; FOV 24 → min 100; 3 × 5 → min 20; 2 × 25
        assertThat(r.total()).isEqualByComparingTo("507.50");
    }

    @Test
    void slabsBasePlusKgTripAndValue() {
        Line slab = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, null, null, null, RateBasis.SLAB_KG, null, null,
                d("5"), null, null, null, null, null, null, null, null,
                List.of(new Slab(d("0"), d("10"), d("15")), new Slab(d("10"), d("50"), d("11")), new Slab(d("50"), null, d("9"))));
        Card c = card(WeightType.CHARGEABLE, List.of(slab), List.of());
        assertThat(RateEngine.price(c, unit(Leg.LAST_MILE, s101())).total()).isEqualByComparingTo("352.00"); // 32 × 11
        Parcel light = new Parcel("L", List.of(new Piece(d("2"), null, null, null)), null, false, 0, 0, false, false, null);
        assertThat(RateEngine.price(c, unit(Leg.LAST_MILE, light)).total()).isEqualByComparingTo("75.00"); // min 5 kg × 15

        Line base = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, null, null, null, RateBasis.BASE_PLUS_KG, d("12"),
                null, null, null, null, d("80"), d("5"), d("0.5"), null, null, null, null);
        Parcel p = new Parcel("B", List.of(new Piece(d("6.2"), null, null, null)), null, false, 0, 0, false, false, null);
        Card half = new Card(WeightType.ACTUAL, null, null, CompareLevel.PIECE, d("0.1"), List.of(base), List.of());
        assertThat(RateEngine.price(half, unit(Leg.LAST_MILE, p)).total()).isEqualByComparingTo("116.00"); // 80 + 3 steps × 12

        Line trip = line(Leg.LINEHAUL, RateBasis.PER_TRIP, "4500");
        assertThat(RateEngine.price(card(WeightType.ACTUAL, List.of(trip), List.of()),
                new Unit(Leg.LINEHAUL, TO_PUNE, List.of(s101()), 2)).total()).isEqualByComparingTo("9000.00");

        Line value = new Line(UUID.randomUUID(), Leg.LAST_MILE, null, null, null, null, null, null, RateBasis.PCT_OF_VALUE, null,
                null, null, d("100"), null, null, null, null, d("0.2"), null, null, null);
        assertThat(RateEngine.price(card(WeightType.ACTUAL, List.of(value), List.of()), unit(Leg.LAST_MILE, s101())).total())
                .isEqualByComparingTo("100.00"); // 24 → minimum 100
    }

    @Test
    void cftFactorVolumetric() {
        Card cft = new Card(WeightType.CHARGEABLE, null, d("10"), CompareLevel.PIECE, BigDecimal.ONE, List.of(), List.of());
        // 60 × 60 × 60 cm = 216000 cm³ = 7.628 cft × 10 = 76.28 kg → 77
        Parcel p = new Parcel("C", List.of(box("20", 60, 60, 60)), null, false, 0, 0, false, false, null);
        assertThat(RateEngine.parcelKg(cft, p)).isEqualByComparingTo("77");
    }
}
