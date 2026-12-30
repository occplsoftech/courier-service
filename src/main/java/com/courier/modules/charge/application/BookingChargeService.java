package com.courier.modules.charge.application;

import com.courier.modules.charge.domain.BookingChargeCalc;
import com.courier.modules.charge.domain.BookingChargeCode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Charges Master (V192, V195): the company's booking charges the clerk ticks (Handling, Pick up, Delivery, AWB, Green Tax,
 * Reverse Pick Up and its Packing, COD, Other, Insurance, Appointment, To-Pay), a business customer's overrides of them — for All Modes
 * or one service type, for every package type or one — and what a customer's booking gets automatically: fuel surcharge,
 * FOV, CFT and COD slabs. {@code serviceTypeId} null everywhere below = All Modes, {@code packageTypeId} null = every
 * package type. A booking takes each value from the most specific place it is set: service and package type, then service
 * type, then package type, then All Modes with every package type, then the company's own (V306).
 */
public interface BookingChargeService {

    /**
     * One charge's setting. {@code valueLimit}, {@code percentAbove}: only for a % of the shipment value (Insurance):
     * {@code value} % up to the limit, {@code percentAbove} % on the rest.
     */
    record Rate(BookingChargeCode code, String name, BookingChargeCalc calc, BigDecimal value, BigDecimal minAmount,
                boolean active, BigDecimal valueLimit, BigDecimal percentAbove) {
        public Rate(BookingChargeCode code, String name, BookingChargeCalc calc, BigDecimal value, BigDecimal minAmount, boolean active) {
            this(code, name, calc, value, minAmount, active, null, null);
        }
    }

    /**
     * A charge for one customer and scope: what applies without an override here ({@code company}: the customer's
     * next less specific override if any, else the company's), and the override in this scope (null when none).
     */
    record CustomerRate(BookingChargeCode code, String name, Rate company, Rate override) {
        public Rate effective() {
            return override != null ? override : company;
        }
    }

    record RateInput(BookingChargeCalc calc, BigDecimal value, BigDecimal minAmount, Boolean active, BigDecimal valueLimit,
                     BigDecimal percentAbove) {
        public RateInput(BookingChargeCalc calc, BigDecimal value, BigDecimal minAmount, Boolean active) {
            this(calc, value, minAmount, active, null, null);
        }
    }

    /** A COD slab: {@code percent} of the COD amount when it is from {@code from} up to {@code to}. */
    record CodSlab(BigDecimal from, BigDecimal to, BigDecimal percent) {
    }

    /**
     * What a customer's booking gets automatically. Any field may be null: not set (in a scope's own row), or the system's
     * rule (effective). {@code fuelOn}: FREIGHT or TOTAL. {@code minChargeableWeight}: a parcel is charged on at least
     * this many kg (0 on a service type: none there, whatever All Modes says).
     */
    record Settings(BigDecimal fuelPercent, String fuelOn, BigDecimal fovPercent, BigDecimal fovValueLimit,
                    BigDecimal fovPercentAbove, BigDecimal fovMin, Integer cftSurface, Integer cftAir, List<CodSlab> codSlabs,
                    BigDecimal minChargeableWeight) {
        public static final Settings NONE = new Settings(null, null, null, null, null, null, null, null, null, null);
    }

    /** What an active charge comes to on one booking, for the clerk to tick. */
    /** {@code active} false: not set up (or switched off) in the Charges Master; offered anyway, amount 0, for the clerk to type. */
    record QuoteLine(BookingChargeCode code, String name, BookingChargeCalc calc, BigDecimal value, BigDecimal minAmount,
                     BigDecimal amount, boolean customerRate, boolean active, BigDecimal valueLimit, BigDecimal percentAbove) {
    }

    /** The clerk's charges for a booking, and the customer's automatic settings (effective) for the booking screen. */
    record Quote(List<QuoteLine> lines, Settings settings) {
    }

    /** A charge the clerk ticked; {@code amount} null = as calculated (COD is always calculated). */
    record Picked(BookingChargeCode code, BigDecimal amount) {
    }

    record Line(BookingChargeCode code, String name, BigDecimal amount) {
    }

    /** What the picked charges add to a booking: the COD charge, the rest together, and each line. */
    record Resolved(BigDecimal codCharge, BigDecimal othersTotal, List<Line> lines) {
    }

    List<Rate> companyRates();

    Rate saveCompanyRate(BookingChargeCode code, RateInput input);

    List<CustomerRate> customerRates(UUID customerId, UUID serviceTypeId, UUID packageTypeId);

    Rate saveCustomerRate(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BookingChargeCode code, RateInput input);

    void resetCustomerRate(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BookingChargeCode code);

    /**
     * One line of the Customer Charges table: what a customer has of their own for one scope ({@code serviceTypeId} null =
     * All Modes, {@code packageTypeId} null = every package type). {@code settings} fields are null and {@code charges} has no entry where nothing is set here.
     */
    record ChargeRow(UUID customerId, String customerCode, String customerName, UUID serviceTypeId, UUID packageTypeId, Settings settings,
                     List<Rate> charges) {
    }

    /**
     * Changes to one line. {@code settings} null = leave them; all fields null = remove them. {@code charges}: only the ones
     * that change; a null value removes the customer's own charge.
     */
    record ChargeRowInput(Settings settings, Map<BookingChargeCode, RateInput> charges) {
    }

    /** Every active business customer's All Modes line, and a line for each service / package type they have something of their own for. */
    List<ChargeRow> customerChargeRows();

    /** The same lines for one active business customer. */
    List<ChargeRow> customerChargeRows(UUID customerId);

    /** Saves one line, all or nothing; returns it as saved. */
    ChargeRow saveCustomerChargeRow(UUID customerId, UUID serviceTypeId, UUID packageTypeId, ChargeRowInput input);

    /** This scope's own settings row (fields null when not set here). */
    Settings customerSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId);

    Settings saveCustomerSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId, Settings settings);

    void resetCustomerSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId);

    /** How many values of their own (charges, and settings rows per service type) a customer has. */
    int customerChargeCount(UUID customerId);

    /** {@code to}'s own charges and settings, for every service and package type, become {@code from}'s. */
    void copyCustomerCharges(UUID from, UUID to);

    /**
     * {@link #copyCustomerCharges} to several customers at once, all or nothing. Customers with charges of their own are
     * refused, by name, unless {@code replace}. Gives how many customers got the charges.
     */
    int copyCustomerCharges(UUID from, java.util.Collection<UUID> to, boolean replace);

    /** The settings a booking uses, field by field from the most specific scope that sets it; null = the system's rule. */
    Settings effectiveSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId);

    /**
     * Every active charge for this booking (the customer's value where overridden) and the customer's settings.
     * {@code shipmentValue}: what a % of the value is taken on; null counts as 0, so only its minimum applies.
     */
    Quote quote(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal freight, BigDecimal chargeableKg, int pieces, BigDecimal codAmount,
                boolean returnPickup, BigDecimal shipmentValue);

    /**
     * The picked charges on a booking. {@code picked} null (a screen without the Charges Master): only COD, from the
     * master, when there is a COD amount. Otherwise only what was picked; COD only if picked.
     */
    Resolved resolve(UUID customerId, UUID serviceTypeId, UUID packageTypeId, List<Picked> picked, BigDecimal freight, BigDecimal chargeableKg,
                     int pieces, BigDecimal codAmount, BigDecimal shipmentValue);

    /**
     * As {@link #resolve} on an edit: a charge already on the booking ({@code booked}) may stay although the Charges Master
     * has since switched it off.
     */
    Resolved resolveOnEdit(UUID customerId, UUID serviceTypeId, UUID packageTypeId, List<Picked> picked, BigDecimal freight, BigDecimal chargeableKg,
                           int pieces, BigDecimal codAmount, List<Line> booked, BigDecimal shipmentValue);

    /**
     * A credit (TBB) booking's picks with every charge the customer has their own active rate for added (as calculated)
     * when not already picked: the clerk does not tick them. COD, To-Pay and Installation are left to their own rules.
     * {@code picked} null (a screen without the Charges Master) keeps the COD charge it would have had. The Reverse Pick Up
     * and its Packing charge are added only on a reverse pickup ({@link #isReversePickup}), and taken off any other booking.
     */
    List<Picked> withCustomerCharges(UUID customerId, UUID serviceTypeId, UUID packageTypeId, List<Picked> picked, BigDecimal codAmount,
                                     boolean returnPickup);

    /** A reverse pickup: booked as a Reverse Shipment ({@code returnPickup}), or on the Reverse Pick Up service type. */
    boolean isReversePickup(boolean returnPickup, UUID serviceTypeId);

    /** True when the customer has their own FOV rule for this service type (or All Modes). */
    boolean hasCustomerFov(UUID customerId, UUID serviceTypeId, UUID packageTypeId);

    /** The customer's FOV on this value, or null when they have no FOV rule (the system's 0.2%, min 100 applies). */
    BigDecimal fov(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal value);

    /** The customer's fuel surcharge: % of {@code freight} or of {@code total} (before GST); zero when none. */
    BigDecimal fuel(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal freight, BigDecimal total);

    /** The customer's volumetric divisor (CFT) for this service type, or null (the service type's own applies). */
    Integer cft(UUID customerId, UUID serviceTypeId, UUID packageTypeId, boolean air);

    /** The least kg a parcel of this customer is charged on for this service type, or null when there is no minimum. */
    BigDecimal minWeight(UUID customerId, UUID serviceTypeId, UUID packageTypeId);

    /** Keeps a booking's picked charges with it. */
    void record(UUID shipmentId, List<Line> lines);

    /** Puts {@code lines} in place of the ones a booking has; unchanged lines are left alone. */
    void replace(UUID shipmentId, List<Line> lines);

    List<Line> linesFor(UUID shipmentId);
}
