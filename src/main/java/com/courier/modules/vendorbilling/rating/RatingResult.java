package com.courier.modules.vendorbilling.rating;

import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.RateBasis;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A priced unit. Every amount is rounded to paise and {@code total} is their sum. {@code billedKgByParcel} is kept for
 * splitting a manifest LR's cost by billed kg; {@code steps} explain the working in plain words.
 */
public record RatingResult(Leg leg, UUID lineId, String laneLevel, String laneLabel, RateBasis basis, BigDecimal billedKg,
                           int boxes, BigDecimal freight, List<AddonAmount> addons, BigDecimal total,
                           Map<String, BigDecimal> billedKgByParcel, List<String> steps) {

    public record AddonAmount(AddonCode code, BigDecimal amount, String working) {
    }
}
