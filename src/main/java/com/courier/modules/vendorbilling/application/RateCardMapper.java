package com.courier.modules.vendorbilling.application;

import com.courier.modules.vendorbilling.application.RateCardService.Loaded;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.modules.vendorbilling.rating.RateTerms;

import java.util.List;

/** Turns a stored card into the engine's plain terms. */
public final class RateCardMapper {

    private RateCardMapper() {
    }

    public static RateTerms.Card terms(Loaded l) {
        RateCard c = l.card();
        // Monthly fixed lines are not lane prices: the cost line writer applies them before the engine (phase 6).
        List<RateTerms.Line> ls = l.lines().stream().filter(x -> x.getBasis() != RateBasis.MONTHLY_FIXED).map(x -> line(x, l)).toList();
        List<RateTerms.Addon> as = l.addons().stream()
                .map(a -> new RateTerms.Addon(a.getLeg(), a.getCode(), a.getCalc(), a.getValue(), a.getMinValue())).toList();
        return new RateTerms.Card(c.getWeightType(), c.getVolumetricDivisor(), c.getCftFactor(), c.getCompareLevel(),
                c.getRoundingStep(), ls, as);
    }

    private static RateTerms.Line line(RateLine x, Loaded l) {
        List<RateTerms.Slab> slabs = l.slabsByLine().getOrDefault(x.getId(), List.of()).stream()
                .map(s -> new RateTerms.Slab(s.getFromKg(), s.getToKg(), s.getRate())).toList();
        return new RateTerms.Line(x.getId(), x.getLeg(), RateCardRules.pincodes(x.getDestPincodes()), x.getOriginCityId(),
                x.getDestCityId(), x.getDestDistrictId(), x.getDestZone(), x.getLaneLabel(), x.getBasis(), x.getRate(),
                x.getBoxRate(), x.getMinKg(), x.getMinCharge(), x.getExcessRate(), x.getBaseAmount(), x.getBaseKg(),
                x.getExtraKgStep(), x.getPct(), x.getFallbackBasis(), x.getFallbackRate(), slabs);
    }
}
