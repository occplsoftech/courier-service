package com.courier.modules.shipment.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The Pricing Engine's own charge breakup ({@code com.courier.modules.pricing.application
 * .PricingResult}), persisted verbatim at booking time — one row per shipment, so a later
 * rate or configuration change never reprices history. Re-booking (an edit while the
 * shipment is still {@code BOOKED}) replaces this row's figures; it never appends a second.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "shipment_charges",
        uniqueConstraints = @UniqueConstraint(name = "uk_shipment_charges_shipment",
                columnNames = {"company_id", "shipment_id"}))
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipmentCharge extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "freight", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal freight = BigDecimal.ZERO;

    @Column(name = "fuel_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal fuelCharge = BigDecimal.ZERO;

    @Column(name = "handling_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal handlingCharge = BigDecimal.ZERO;

    @Column(name = "oda_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal odaCharge = BigDecimal.ZERO;

    @Column(name = "insurance_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal insuranceCharge = BigDecimal.ZERO;

    /** The rate card's docket, mathadi (loading) and packing charges, kept apart for the tax invoice (V280). They are
     *  also counted in {@link #handlingCharge} (portal bookings) or {@link #otherCharges} (staff bookings), so totals
     *  never add these. Null on bookings before V280 or priced without a customer rate card. */
    @Column(name = "docket_charge", precision = 19, scale = 4)
    private BigDecimal docketCharge;

    @Column(name = "mathadi_charge", precision = 19, scale = 4)
    private BigDecimal mathadiCharge;

    @Column(name = "packing_charge", precision = 19, scale = 4)
    private BigDecimal packingCharge;

    /** A customer zone rate card's fuel surcharge and FOV (V285), kept apart for the tax invoice's Fuel and FOV columns.
     *  Like docket / mathadi / packing they ride in {@link #otherCharges} (the booking's net amount, GST and commission
     *  are unchanged), so totals never add these. Null when no customer zone card priced the booking. */
    @Column(name = "card_fuel_charge", precision = 19, scale = 4)
    private BigDecimal cardFuelCharge;

    @Column(name = "card_fov_charge", precision = 19, scale = 4)
    private BigDecimal cardFovCharge;

    /** The weight billed when a zone tariff FIXED slab priced it: the slab's upper weight (V309). Null = the chargeable weight. */
    @Column(name = "billing_weight", precision = 10, scale = 3)
    private BigDecimal billingWeight;

    /** Sum of ACTIVE {@code charge} module rows matched to this shipment's service type
     *  and weight/distance at booking time (e.g. a "Hamali" KG-slab charge) — GST-
     *  inclusive, part of the Pricing Engine's own pre-GST subtotal, unlike
     *  {@link #appointmentDeliveryCharge}. */
    @Column(name = "applicable_charges", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal applicableCharges = BigDecimal.ZERO;

    @Column(name = "gst_amount", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal gstAmount = BigDecimal.ZERO;

    @Column(name = "discount_amount", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "round_off", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal roundOff = BigDecimal.ZERO;

    /** The most a booking's net amount can move by rounding: half of the largest step, Nearest 10. */
    private static final BigDecimal MAX_ROUNDING = new BigDecimal("5");

    /**
     * The part of a stored round-off that is only rounding, which an invoice leaves out of its rows (it rounds once, on
     * the grand total). A bigger amount is not rounding: a portal booking keeps there what its agreed price holds beyond
     * its named charges, and that is billed.
     */
    public static BigDecimal roundingOnly(BigDecimal roundOff) {
        return roundOff == null || roundOff.abs().compareTo(MAX_ROUNDING) > 0 ? BigDecimal.ZERO : roundOff;
    }

    @Column(name = "other_charges", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal otherCharges = BigDecimal.ZERO;

    /** Manual, typed at booking time when {@code Shipment.appointmentDelivery} is
     *  checked — deliberately carries no GST of its own (direct user request), unlike
     *  {@link #otherCharges}: added straight into {@link #netAmount}, never folded into
     *  {@link #gstAmount}. */
    @Column(name = "appointment_delivery_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal appointmentDeliveryCharge = BigDecimal.ZERO;

    /** Manual, typed at booking time when {@code Shipment.deliveryType} is {@code DOOR} —
     *  taxed with GST (direct user request; folded into {@link #gstAmount}), unlike
     *  {@link #appointmentDeliveryCharge} which stays GST-free. Forced to zero
     *  server-side when {@code deliveryType} is {@code OFFICE}, regardless of what was
     *  typed. */
    @Column(name = "door_delivery_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal doorDeliveryCharge = BigDecimal.ZERO;

    /** The company's configured To-Pay charge ({@code CompanySettings.toPayCharge}) at
     *  booking time, charged only when the payment mode collects at delivery — added by the
     *  backend, never typed. Taxed with GST (folded into {@link #gstAmount}). Frozen here so
     *  a later change to the setting never rewrites an existing shipment. */
    @Column(name = "to_pay_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal toPayCharge = BigDecimal.ZERO;

    /** Cash on Delivery: 2% of the COD collection amount, at least 100 ({@code ShipmentServiceImpl.codCharge}).
     *  Taxed with GST (folded into {@link #gstAmount}). Zero on every other booking. */
    @Column(name = "cod_charge", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal codCharge = BigDecimal.ZERO;

    /** {@code freight * commissionOnBasicFreight%} — the booking branch's own percentage
     *  ({@code Branch}) at booking time. */
    @Column(name = "commission_on_basic_freight", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal commissionOnBasicFreight = BigDecimal.ZERO;

    /** The branch's share of other charges: {@code otherCharges * (100 -
     *  commissionOnOtherCharges)%} — the remainder after the company's own cut. */
    @Column(name = "branch_commission_on_other_amount", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal branchCommissionOnOtherAmount = BigDecimal.ZERO;

    /** {@code freight * companyServiceChargePercentage%} — the company's own commission on
     *  basic freight, same booking-branch percentage. */
    @Column(name = "company_commission_on_basic_freight", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal companyCommissionOnBasicFreight = BigDecimal.ZERO;

    /** {@code commissionOnBasicFreight + branchCommissionOnOtherAmount +
     *  companyCommissionOnBasicFreight} — every commission line on this shipment, stored
     *  rather than re-derived on every report. <b>Not</b> what gets credited to the branch
     *  wallet — that uses only the branch's own two lines, since this also folds in the
     *  company's own cut. See {@code ShipmentBookingWalletListener}. */
    @Column(name = "total_commission", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal totalCommission = BigDecimal.ZERO;

    @Column(name = "net_amount", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal netAmount = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "matched_route_id", columnDefinition = "BINARY(16)")
    private UUID matchedRouteId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "matched_rate_id", columnDefinition = "BINARY(16)")
    private UUID matchedRateId;

    /** The Freight Factor grid cell's own factor, or an accepted override of it — null
     *  unless this shipment priced through the Freight Factor fallback ({@code
     *  matchedRouteId}/{@code matchedRateId} both null). See {@code
     *  PricingResult#appliedFreightFactor}. */
    @Column(name = "applied_freight_factor", precision = 19, scale = 4)
    private BigDecimal appliedFreightFactor;

    /** The system's own net amount when the operator changed the final amount at booking (V193); null otherwise. */
    @Column(name = "system_net_amount", precision = 19, scale = 4)
    private BigDecimal systemNetAmount;
    /** Why the final amount was changed (V193). */
    @Column(name = "final_amount_reason", length = 255)
    private String finalAmountReason;
    /** Who changed the final amount (V193). */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.BINARY)
    @Column(name = "final_amount_changed_by", columnDefinition = "BINARY(16)")
    private java.util.UUID finalAmountChangedBy;
    /** Rate/KG fixed by a company admin after booking (see V101); null = follows the slab. */
    @Column(name = "rate_per_kg_override", precision = 19, scale = 4)
    private BigDecimal ratePerKgOverride;

    // ---------------------------------------------------------------- international split (V261)
    // Set only on an international booking. other_charges holds destination + ESS + transport + clearance + other and
    // gst_amount CGST + SGST + IGST, so totals over shipment_charges stay right; these keep the split for the bill.

    @Column(name = "intl_destination_charge", precision = 12, scale = 2)
    private BigDecimal intlDestinationCharge;

    @Column(name = "intl_ess_charge", precision = 12, scale = 2)
    private BigDecimal intlEssCharge;

    @Column(name = "intl_transport_charge", precision = 12, scale = 2)
    private BigDecimal intlTransportCharge;

    @Column(name = "intl_clearance_charge", precision = 12, scale = 2)
    private BigDecimal intlClearanceCharge;

    @Column(name = "intl_other_charge", precision = 12, scale = 2)
    private BigDecimal intlOtherCharge;

    @Column(name = "intl_fuel_percent", precision = 5, scale = 2)
    private BigDecimal intlFuelPercent;

    @Column(name = "intl_cgst_amount", precision = 12, scale = 2)
    private BigDecimal intlCgstAmount;

    @Column(name = "intl_sgst_amount", precision = 12, scale = 2)
    private BigDecimal intlSgstAmount;

    @Column(name = "intl_igst_amount", precision = 12, scale = 2)
    private BigDecimal intlIgstAmount;
}
