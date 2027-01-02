package com.courier.modules.districtfreight.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * What District Level Freight asks of the company's zone tariff ({@code modules/tariff} supplies the adapter): the
 * freight and extra charges for a booking, or empty when the tariff does not price shipments from the origin pincode
 * (the booking branch's) on the date. Once it applies it is authoritative: a missing rate is thrown, not skipped.
 */
public interface ZoneTariffPort {

    /** {@code businessCustomerId}: the business customer booked for, or null; their own rate card (V183) prices first. */
    Optional<TariffPrice> price(String originPincode, String destinationPincode, UUID serviceTypeId, UUID packageTypeId,
                                BigDecimal chargeableWeight, Integer pieces, BigDecimal declaredValue, LocalDate bookingDate,
                                UUID businessCustomerId);

    /** The same for a reverse pickup of the business customer: what the parcel costs from the delivery pincode to the pickup. */
    Optional<TariffPrice> priceReversePickup(String originPincode, String destinationPincode, UUID serviceTypeId, UUID packageTypeId,
                                             BigDecimal chargeableWeight, Integer pieces, BigDecimal declaredValue,
                                             LocalDate bookingDate, UUID businessCustomerId);

    /** True when the business customer's own card (V183) prices shipments from the pincode on the date (null = today). */
    boolean hasCustomerCard(String originPincode, LocalDate bookingDate, UUID businessCustomerId);

    /** True when the customer's own card from the delivery pincode is marked to price reverse pickups like this one. */
    boolean hasReverseCard(String originPincode, String destinationPincode, LocalDate bookingDate, UUID businessCustomerId);

    /**
     * @param label   "Zone tariff PUNE_CASH: PUNE → CENTRAL", shown where the freight came from
     * @param basis   how the freight was worked out, e.g. "200 up to 1 kg + 2 × 200 per extra kg"
     * @param extras  the card's charges (fuel, hamali, docket…) before GST, carried as Other Charges
     * @param customerCard true when the business customer's own rate card (V183) priced it, false for the company's card
     *                     (a credit customer priced from the company's card is at the default rate, V276)
     */
    /** {@code billedWeight}: the weight billed (a FIXED slab's upper weight), or null when it is the chargeable weight. */
    record TariffPrice(String label, String basis, BigDecimal freight, BigDecimal extras, boolean customerCard,
                       BigDecimal billedWeight) {

        public TariffPrice(String label, String basis, BigDecimal freight, BigDecimal extras, boolean customerCard) {
            this(label, basis, freight, extras, customerCard, null);
        }

        /** Priced from the company's card. */
        public TariffPrice(String label, String basis, BigDecimal freight, BigDecimal extras) {
            this(label, basis, freight, extras, false);
        }
    }
}
