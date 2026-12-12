package com.courier.modules.vendorbilling.application;

import com.courier.modules.pdp.domain.PdpRateCard;
import com.courier.modules.pdp.domain.PdpRateSlab;
import com.courier.modules.vendorbilling.application.PdpRateCopyService.PdpCard;
import com.courier.modules.vendorbilling.application.RateCardCommand.AddonCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.modules.vendorbilling.rating.RateEngine;
import com.courier.modules.vendorbilling.rating.RateTerms;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PdpRateCopyServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 11);
    private static final UUID PUNE = UUID.randomUUID();

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static PdpCard pdp(UUID district, String min, String mathadi, String oda, String failed, String ret, String... slabs) {
        PdpRateCard c = PdpRateCard.builder().districtId(district).minChargeableWeight(d(min)).mathadiCharge(d(mathadi))
                .odaCharge(d(oda)).failedAttemptFee(d(failed)).returnFee(d(ret)).build();
        List<PdpRateSlab> ss = new ArrayList<>();
        for (String s : slabs) {
            String[] p = s.split(":");
            ss.add(PdpRateSlab.builder().minWeight(d(p[0])).maxWeight(p[1].isEmpty() ? null : d(p[1])).ratePerKg(d(p[2])).build());
        }
        return new PdpCard(c, ss);
    }

    @Test
    void mapsDeliveryPickupAndFees() {
        List<String> notes = new ArrayList<>();
        RateCardCommand cmd = PdpRateCopyService.fromPdp(UUID.randomUUID(),
                List.of(pdp(PUNE, "5", "20", "50", "30", "0", "0:10:9", "10::7"),
                        pdp(null, "3", "15", "40", "25", "60", "0:10:8", "10::6")),
                List.of(pdp(null, "2", "0", "0", "10", "0", "0::4")), TODAY, notes);

        assertThat(cmd.validFrom()).isEqualTo(TODAY);
        assertThat(cmd.weightType()).isEqualTo(WeightType.ACTUAL);
        assertThat(cmd.roundingStep()).isEqualByComparingTo("0.001");
        List<LineCmd> ls = cmd.lines();
        // default delivery first, its RTO line, then Pune; then pickup
        assertThat(ls).extracting(LineCmd::leg).containsExactly(Leg.LAST_MILE, Leg.RTO, Leg.LAST_MILE, Leg.FIRST_MILE);
        assertThat(ls.get(0).destDistrictId()).isNull();
        assertThat(ls.get(0).basis()).isEqualTo(RateBasis.SLAB_KG);
        assertThat(ls.get(0).minKg()).isEqualByComparingTo("3");
        assertThat(ls.get(0).slabs()).hasSize(2);
        assertThat(ls.get(1).basis()).isEqualTo(RateBasis.PER_LR);
        assertThat(ls.get(1).rate()).isEqualByComparingTo("60");
        assertThat(ls.get(2).destDistrictId()).isEqualTo(PUNE);
        assertThat(ls.get(3).minKg()).isEqualByComparingTo("2");

        assertThat(cmd.addons()).containsExactly(
                new AddonCmd(Leg.LAST_MILE, AddonCode.HANDLING, AddonCalc.PER_LR, d("15"), null),
                new AddonCmd(Leg.LAST_MILE, AddonCode.ODA, AddonCalc.PER_LR, d("40"), null),
                new AddonCmd(Leg.LAST_MILE, AddonCode.REATTEMPT, AddonCalc.PER_ATTEMPT, d("25"), null),
                new AddonCmd(Leg.FIRST_MILE, AddonCode.REATTEMPT, AddonCalc.PER_ATTEMPT, d("10"), null));
        assertThat(notes).containsExactly("District cards had different mathadi / ODA / failed-attempt amounts; the default card's were used.");
        assertThat(RateCardRules.problems(cmd)).isEmpty();
    }

    @Test
    void theCopiedCardPricesAsPdpBillingDid() {
        // PDP delivery: max(actual 2.4, min 3) = 3 kg x 8 = 24, + mathadi 15, + ODA 40 (ODA pincode)
        RateCardCommand cmd = PdpRateCopyService.fromPdp(UUID.randomUUID(),
                List.of(pdp(null, "3", "15", "40", "25", "0", "0:10:8", "10::6")), List.of(), TODAY, new ArrayList<>());
        LineCmd l = cmd.lines().get(0);
        RateTerms.Card card = new RateTerms.Card(cmd.weightType(), null, null, cmd.compareLevel(), cmd.roundingStep(),
                List.of(new RateTerms.Line(UUID.randomUUID(), l.leg(), Set.of(), null, null, null, null, "Default", l.basis(),
                        null, null, l.minKg(), null, null, null, null, null, null, null, null,
                        l.slabs().stream().map(s -> new RateTerms.Slab(s.fromKg(), s.toKg(), s.rate())).toList())),
                cmd.addons().stream().map(a -> new RateTerms.Addon(a.leg(), a.code(), a.calc(), a.value(), a.minValue())).toList());
        var r = RateEngine.price(card, new RateTerms.Unit(Leg.LAST_MILE,
                new RateTerms.Destination("411001", null, null, null, null),
                List.of(new RateTerms.Parcel("A", List.of(new RateTerms.Piece(d("2.4"), null, null, null)), null, true, 0, 0,
                        false, false, null)), 1));
        assertThat(r.freight()).isEqualByComparingTo("24");
        assertThat(r.total()).isEqualByComparingTo("79");
    }

    @Test
    void slabsThatDontStartAtZeroAreFlagged() {
        List<String> notes = new ArrayList<>();
        PdpRateCopyService.fromPdp(UUID.randomUUID(), List.of(pdp(null, "1", "0", "0", "0", "0", "1:5:10", "5::8")),
                List.of(), TODAY, notes);
        assertThat(notes).containsExactly("To fix before sending: Line 1: the first slab starts at 0 kg.");
    }
}
