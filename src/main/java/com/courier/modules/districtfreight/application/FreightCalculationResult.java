package com.courier.modules.districtfreight.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The authoritative outcome of {@link FreightCalculationService#calculate} — every field
 * Shipment Booking's own "Freight Calculation" section displays, plus what {@code
 * ShipmentServiceImpl} needs to feed the freight amount into the existing commission
 * calculation unchanged.
 */
public record FreightCalculationResult(
        UUID matchedFreightId,
        UUID bookingBranchId,
        String bookingBranchCode,
        String bookingBranchName,
        UUID districtId,
        String districtCode,
        String districtName,
        UUID destinationPincodeId,
        String destinationPincode,
        String destinationCityName,
        BigDecimal chargeableWeight,
        String weightSlabLabel,
        BigDecimal ratePerKg,
        BigDecimal baseFreight,
        boolean odaApplicable,
        BigDecimal odaCharge,
        BigDecimal totalFreight,
        /** Name of the Business Customer pricing zone that priced this booking — null when
         *  District Level Freight did (the default). */
        String customerZoneName,
        /** The zone rate card's non-freight lines (docket + mathadi + pack + fuel % + FOV %),
         *  which the booking must carry as Other Charges. Zero for District Level Freight. */
        BigDecimal customerExtraCharges,
        /** The destination pincode's promised delivery time in hours for the booking's service network (document,
         *  surface or air), from the pincode master (V171). Null when not on file or no service was named. */
        Integer tatHours,
        /** A Business Customer's booking priced at the company's default rate (V276): neither their own rate structure
         *  nor their own zone rates priced it, so the company zone tariff or District Level Freight did. Always false
         *  for a cash booking (no customer) and for a customer priced from their own rates. */
        boolean defaultRate,
        /** A customer zone rate card's docket, mathadi and packing charges (V280), fuel surcharge and FOV (V285), all
         *  already inside {@code customerExtraCharges}, kept apart for the tax invoice. Null when no customer zone card
         *  priced the booking. */
        CardCharges cardCharges,
        /** Why there is no price: no rate is set up and the company lets credit bookings go ahead without one (V302). The
         *  amounts are then zero. Null when the booking is priced. */
        String ratePendingReason,
        /** How the ODA charge came about when the ODA rates (distance and weight) set it, or why an ODA pincode has none.
         *  Null when they do not apply or the pincode is not ODA. */
        String odaNote,
        /** The weight billed when it is not the chargeable weight: a zone tariff FIXED slab's upper weight (10 kg in a
         *  0.001–20 kg slab is billed as 20 kg). Null otherwise. Amounts never depend on it. */
        BigDecimal billingWeight
) {
    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight, String customerZoneName,
                                    BigDecimal customerExtraCharges, Integer tatHours, boolean defaultRate,
                                    CardCharges cardCharges, String ratePendingReason, String odaNote) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, customerZoneName,
                customerExtraCharges, tatHours, defaultRate, cardCharges, ratePendingReason, odaNote, null);
    }

    /** The same result, billed at {@code weight} (null = the chargeable weight). */
    public FreightCalculationResult withBillingWeight(BigDecimal weight) {
        return new FreightCalculationResult(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName,
                districtId, districtCode, districtName, destinationPincodeId, destinationPincode, destinationCityName,
                chargeableWeight, weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight,
                customerZoneName, customerExtraCharges, tatHours, defaultRate, cardCharges, ratePendingReason, odaNote, weight);
    }

    /** No rate is set up: the booking may be saved, marked "rate pending" (credit bookings only). */
    public boolean ratePending() {
        return ratePendingReason != null;
    }

    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight, String customerZoneName,
                                    BigDecimal customerExtraCharges, Integer tatHours, boolean defaultRate,
                                    CardCharges cardCharges, String ratePendingReason) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, customerZoneName,
                customerExtraCharges, tatHours, defaultRate, cardCharges, ratePendingReason, null);
    }

    /** The same result with the ODA charge of the ODA rates in place of any on the rate card. */
    public FreightCalculationResult withOda(boolean applicable, BigDecimal charge, String note) {
        return new FreightCalculationResult(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName,
                districtId, districtCode, districtName, destinationPincodeId, destinationPincode, destinationCityName,
                chargeableWeight, weightSlabLabel, ratePerKg, baseFreight, applicable, charge, baseFreight.add(charge),
                customerZoneName, customerExtraCharges, tatHours, defaultRate, cardCharges, ratePendingReason, note, billingWeight);
    }

    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight, String customerZoneName,
                                    BigDecimal customerExtraCharges, Integer tatHours, boolean defaultRate,
                                    CardCharges cardCharges) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, customerZoneName,
                customerExtraCharges, tatHours, defaultRate, cardCharges, null);
    }

    /** The zone rate card's charges, each at least zero: docket, mathadi, packing, and its fuel surcharge and FOV (V285). */
    public record CardCharges(BigDecimal docket, BigDecimal mathadi, BigDecimal packing, BigDecimal fuel, BigDecimal fov) {
        public CardCharges(BigDecimal docket, BigDecimal mathadi, BigDecimal packing) {
            this(docket, mathadi, packing, null, null);
        }
    }

    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight, String customerZoneName,
                                    BigDecimal customerExtraCharges, Integer tatHours, boolean defaultRate) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, customerZoneName,
                customerExtraCharges, tatHours, defaultRate, null);
    }

    /** The same result, carrying the zone rate card's docket / mathadi / packing. */
    public FreightCalculationResult withCardCharges(CardCharges charges) {
        return new FreightCalculationResult(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName,
                districtId, districtCode, districtName, destinationPincodeId, destinationPincode, destinationCityName,
                chargeableWeight, weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight,
                customerZoneName, customerExtraCharges, tatHours, defaultRate, charges, ratePendingReason, odaNote, billingWeight);
    }

    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight, String customerZoneName,
                                    BigDecimal customerExtraCharges, Integer tatHours) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, customerZoneName,
                customerExtraCharges, tatHours, false);
    }

    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight, String customerZoneName,
                                    BigDecimal customerExtraCharges) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, customerZoneName,
                customerExtraCharges, null);
    }

    /** The same result, carrying the destination's delivery time. */
    public FreightCalculationResult withTatHours(Integer hours) {
        return new FreightCalculationResult(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName,
                districtId, districtCode, districtName, destinationPincodeId, destinationPincode, destinationCityName,
                chargeableWeight, weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight,
                customerZoneName, customerExtraCharges, hours, defaultRate, cardCharges, ratePendingReason, odaNote, billingWeight);
    }

    /** The same result, marked as (or not as) a credit customer's booking priced at the default rate. */
    public FreightCalculationResult withDefaultRate(boolean marked) {
        return new FreightCalculationResult(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName,
                districtId, districtCode, districtName, destinationPincodeId, destinationPincode, destinationCityName,
                chargeableWeight, weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight,
                customerZoneName, customerExtraCharges, tatHours, marked, cardCharges, ratePendingReason, odaNote, billingWeight);
    }

    /** District Level Freight's shape — no customer zone involved. */
    public FreightCalculationResult(UUID matchedFreightId, UUID bookingBranchId, String bookingBranchCode,
                                    String bookingBranchName, UUID districtId, String districtCode,
                                    String districtName, UUID destinationPincodeId, String destinationPincode,
                                    String destinationCityName, BigDecimal chargeableWeight, String weightSlabLabel,
                                    BigDecimal ratePerKg, BigDecimal baseFreight, boolean odaApplicable,
                                    BigDecimal odaCharge, BigDecimal totalFreight) {
        this(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName, districtId, districtCode,
                districtName, destinationPincodeId, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, ratePerKg, baseFreight, odaApplicable, odaCharge, totalFreight, null,
                BigDecimal.ZERO);
    }
}
