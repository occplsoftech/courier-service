package com.courier.modules.tariff.application;

import com.courier.modules.tariff.domain.ChargeAppliesWhen;
import com.courier.modules.tariff.domain.ChargeCalcMethod;
import com.courier.modules.tariff.domain.SlabRateType;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.TotalRounding;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Rate cards of the zone tariff: the card (from zone, dates, GST, rounding), its lanes of weight slabs (to zone × service
 * type × package type) and its charge rules. A lane's slabs are always replaced together so they can be checked as a
 * whole. Writes are {@code COMPANY_ADMIN}; reads are any signed-in user.
 */
public interface TariffRateCardService {

    RateCardDetail create(CardInput input);

    RateCardDetail update(UUID cardId, CardInput input, Long expectedVersion);

    RateCardDetail getById(UUID cardId);

    List<RateCardSummary> search(UUID fromZoneId, TariffStatus status, String search);

    /** As {@link #search}, with {@code owner} ALL, COMPANY or CUSTOMER (business customers' own cards). */
    List<RateCardSummary> search(UUID fromZoneId, TariffStatus status, String search, String owner);

    /** Refused while another active card of the same from zone covers any of the same dates, or the card has no rates. */
    RateCardDetail activate(UUID cardId);

    RateCardDetail deactivate(UUID cardId);

    /** Soft-deletes the card with its slabs and charges. */
    void delete(UUID cardId);

    /** Replaces every slab of one lane. */
    RateCardDetail saveLane(UUID cardId, LaneInput lane);

    default RateCardDetail deleteLane(UUID cardId, UUID toZoneId, UUID serviceTypeId, UUID packageTypeId) {
        return deleteLane(cardId, toZoneId, null, null, null, serviceTypeId, packageTypeId);
    }

    /** The city's lane when {@code toCityId} is given, else the district's, else the state's when {@code toStateId} is, else the to zone's. */
    RateCardDetail deleteLane(UUID cardId, UUID toZoneId, UUID toStateId, UUID toDistrictId, UUID toCityId,
                              UUID serviceTypeId, UUID packageTypeId);

    RateCardDetail addCharge(UUID cardId, ChargeInput input);

    RateCardDetail updateCharge(UUID cardId, UUID chargeId, ChargeInput input);

    RateCardDetail deleteCharge(UUID cardId, UUID chargeId);

    record CardInput(String code, String name, UUID fromZoneId, LocalDate effectiveFrom, LocalDate effectiveTo,
                     BigDecimal gstPercent, Integer volumetricDivisor, TotalRounding totalRounding, String description,
                     /** Null leaves it as it is. Business customers' cards only. */
                     Boolean reversePickup) {
        public CardInput(String code, String name, UUID fromZoneId, LocalDate effectiveFrom, LocalDate effectiveTo,
                         BigDecimal gstPercent, Integer volumetricDivisor, TotalRounding totalRounding, String description) {
            this(code, name, fromZoneId, effectiveFrom, effectiveTo, gstPercent, volumetricDivisor, totalRounding, description, null);
        }
    }

    record SlabInput(BigDecimal weightFromKg, BigDecimal weightToKg, SlabRateType rateType, BigDecimal rate, BigDecimal stepKg) {
    }

    /**
     * {@code toCityId}: the rates are for that city only, {@code toDistrictId}: for that district only, {@code toStateId} alone: for that state only, neither: for the
     * whole to zone. A delivery takes the narrowest: city, district, state, then the zones.
     */
    record LaneInput(UUID toZoneId, UUID toStateId, UUID toDistrictId, UUID toCityId, UUID serviceTypeId, UUID packageTypeId,
                     List<SlabInput> slabs) {
        public LaneInput(UUID toZoneId, UUID serviceTypeId, UUID packageTypeId, List<SlabInput> slabs) {
            this(toZoneId, null, null, null, serviceTypeId, packageTypeId, slabs);
        }
    }

    record ChargeInput(String code, String name, UUID toZoneId, UUID serviceTypeId, UUID packageTypeId,
                       ChargeAppliesWhen appliesWhen, ChargeCalcMethod calcMethod, BigDecimal value, BigDecimal minAmount,
                       BigDecimal maxAmount, Boolean taxable, Integer displayOrder, TariffStatus status) {
    }

    /** {@code labels}: code of every zone, service type and package type, and name of every state and city, the card mentions, by id. */
    record RateCardDetail(TariffRateCard card, List<TariffRateSlab> slabs, List<TariffChargeRule> charges,
                          Map<UUID, String> labels) {
    }

    record RateCardSummary(TariffRateCard card, String fromZoneCode, int laneCount, int chargeCount) {
    }
}
