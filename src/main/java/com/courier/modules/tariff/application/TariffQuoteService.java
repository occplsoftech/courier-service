package com.courier.modules.tariff.application;

import com.courier.modules.tariff.domain.TariffPriceCalculator;
import com.courier.modules.tariff.domain.TariffRateCard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Prices a shipment on the zone tariff: the pickup pincode's Region (else its Zone) picks the active rate card, the delivery
 * pincode's TO zone picks the lane, and the card's slabs, charges and GST do the rest.
 */
public interface TariffQuoteService {

    Quote quote(QuoteInput input);

    /**
     * Like {@link #quote}, but empty when the zone tariff does not apply to the pickup pincode: it is in no from zone,
     * or that zone has no active rate card on the date. Once a card applies it is authoritative, so a missing to zone
     * or lane is still refused, not skipped.
     */
    Optional<Quote> quoteIfApplies(QuoteInput input);

    /** True when the business customer's own active card prices pickups at the pincode on the date (null = today). */
    boolean hasCustomerCard(String originPincode, LocalDate bookingDate, UUID customerId);

    /** True when the customer's own card from the delivery pincode, marked for reverse pickup, prices this pickup backwards. */
    boolean hasReverseCard(String originPincode, String destinationPincode, LocalDate bookingDate, UUID customerId);

    /**
     * Every lane the applicable card has to the delivery pincode's zone for documents ({@code documents}) or for
     * parcels, one quote each, cheapest first. Empty when the tariff does not apply or has no such lane. The input's
     * service and package type are ignored.
     */
    List<Quote> quoteOptions(QuoteInput input, boolean documents);

    /**
     * Every lane, documents and parcels, of the card that applies to the pickup pincode, to the delivery pincode's zone:
     * the calculator's "all options" view, cheapest first. Unlike {@link #quoteOptions} a pickup pincode the tariff does
     * not cover is refused with the reason. Lanes that cannot price this shipment (too heavy) come back in
     * {@code unavailable} with why. The input's service and package type are ignored.
     */
    Options quoteAll(QuoteInput input);

    /**
     * Every active service type with the volumetric divisor it prices parcels with — the divisor {@link #quote} uses:
     * the card's own when today's active rate card for that service has one, else the service type's, else the
     * deployment default. Ordered by service priority, then code.
     */
    List<ServiceDivisor> volumetricDivisors();

    record ServiceDivisor(String serviceTypeCode, String serviceTypeName, int divisor) {
    }

    record Unavailable(String serviceTypeCode, String serviceTypeName, String packageTypeCode, String reason) {
    }

    record Options(List<Quote> quotes, List<Unavailable> unavailable) {
    }

    /**
     * {@code bookingDate} null means today (India time). Dimensions per piece in cm, optional. {@code customerId}: the
     * business customer booked for, or null; when that customer uses business rates, a lane on their own rate card
     * (V183) prices before the company's card. {@code reversePickup}: a return pickup for that customer. It costs what the
     * same parcel costs the other way, from the delivery pincode to the pickup, for every service (owner, 2026-12-29).
     */
    record QuoteInput(String originPincode, String destinationPincode, UUID serviceTypeId, UUID packageTypeId,
                      BigDecimal actualWeightKg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm,
                      Integer pieces, BigDecimal declaredValue, boolean cod, LocalDate bookingDate, UUID customerId,
                      boolean reversePickup) {

        public QuoteInput(String originPincode, String destinationPincode, UUID serviceTypeId, UUID packageTypeId,
                          BigDecimal actualWeightKg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm,
                          Integer pieces, BigDecimal declaredValue, boolean cod, LocalDate bookingDate, UUID customerId) {
            this(originPincode, destinationPincode, serviceTypeId, packageTypeId, actualWeightKg, lengthCm, widthCm,
                    heightCm, pieces, declaredValue, cod, bookingDate, customerId, false);
        }

        public QuoteInput(String originPincode, String destinationPincode, UUID serviceTypeId, UUID packageTypeId,
                          BigDecimal actualWeightKg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm,
                          Integer pieces, BigDecimal declaredValue, boolean cod, LocalDate bookingDate) {
            this(originPincode, destinationPincode, serviceTypeId, packageTypeId, actualWeightKg, lengthCm, widthCm,
                    heightCm, pieces, declaredValue, cod, bookingDate, null);
        }
    }

    /**
     * {@code deliveryDays}: from the delivery pincode's TAT for the network this lane runs on when the pincode master
     * has one ({@code tatHours}, rounded up to whole days), else the service type's own delivery days.
     * {@code ratePlace}: the city, district or state whose own rate priced it; null when a zone's rate did.
     */
    record Quote(TariffRateCard card, TariffZoneService.Resolution from, TariffZoneService.Resolution to,
                 UUID serviceTypeId, String serviceTypeCode, String serviceTypeName, Integer deliveryDays,
                 UUID packageTypeId, String packageTypeCode, boolean oda, TariffPriceCalculator.Price price,
                 Integer tatHours, String ratePlace) {

        public Quote(TariffRateCard card, TariffZoneService.Resolution from, TariffZoneService.Resolution to,
                     UUID serviceTypeId, String serviceTypeCode, String serviceTypeName, Integer deliveryDays,
                     UUID packageTypeId, String packageTypeCode, boolean oda, TariffPriceCalculator.Price price) {
            this(card, from, to, serviceTypeId, serviceTypeCode, serviceTypeName, deliveryDays, packageTypeId,
                    packageTypeCode, oda, price, null, null);
        }
    }
}
