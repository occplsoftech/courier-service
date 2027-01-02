package com.courier.modules.shipment.application;

import java.time.LocalDate;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.shipment.domain.BranchCommissionSummary;
import com.courier.modules.shipment.domain.BranchPerformanceSummary;
import com.courier.modules.shipment.domain.VendorAuditRow;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.FlowType;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentDocument;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentSummaryStats;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shipment Booking use cases — the core transaction of the platform.
 *
 * <p>This module does not re-decide anything Customer, Master, the Pricing Engine or
 * Branch Wallet already own: it validates the sender/receiver/addresses exist (Customer),
 * lets the Pricing Engine validate the route/serviceability/rate and price the booking in
 * one call, and — for a PREPAID booking — debits the branch wallet through the seam
 * {@code WalletService.debitForBooking} adds. See {@code MEMORY/modules/shipment-booking.md}.
 *
 * <p><b>Audiences:</b>
 * <ul>
 *   <li>{@code COMPANY_ADMIN}, {@code BRANCH_MANAGER}, {@code OPERATOR} — book, update
 *       (while still {@code BOOKED}), cancel and upload documents.</li>
 *   <li>Any other authenticated user of the company — read only.</li>
 * </ul>
 * A {@code SUPER_ADMIN} never reaches a shipment at all — it is a company's own
 * operational record, the same invariant every other business module in this project
 * asserts.
 */
public interface ShipmentService {

    /**
     * Books a shipment: validates sender/receiver/addresses, computes the weight from the
     * item grid, prices it through the Pricing Engine, generates the AWB and shipment
     * number, persists everything, writes the initial {@code BOOKED} status history entry
     * — and, for a PREPAID payment mode, checks the branch wallet can afford it before
     * committing, then debits it once the booking has committed.
     *
     * @throws com.courier.shared.exception.BusinessRuleException any validation failure —
     *         see the module doc for the full list, most of which are the Pricing
     *         Engine's own refusals surfacing unchanged
     */
    /**
     * The shipment a customer's portal booking turns into, issued at booking so the AWB and shipment number exist straight
     * away. No {@code @PreAuthorize}: the portal has resolved the customer and is the only caller. Never priced again.
     */
    /**
     * Why a customer portal booking could not be issued as a shipment right now, from the company's own set-up (payment mode for
     * the payment kind, an active service type, an active package type); empty when it could. Asks what
     * {@link #createFromPortalBooking} would refuse, without booking anything.
     */
    java.util.Optional<String> portalBookingSetupProblem(String paymentKind, String serviceCode);

    Shipment createFromPortalBooking(com.courier.modules.shipment.application.command.PortalShipmentCommand command);

    /**
     * Saves an international booking (V261) as a shipment, already checked by the international booking screen: the airway
     * number as its shipment and tracking number, {@code bookedVia} INTERNATIONAL, its box rows and charges as given. Picks
     * the company's cash (or, with {@code credit}, credit-account) payment mode and its first active service and package
     * type, writes the BOOKED history entry and publishes {@code Booked}, so tracking, out-scan and delivery see it as any
     * other shipment. The branch wallet is not touched.
     */
    Shipment createInternational(com.courier.modules.shipment.domain.Shipment shipment,
                                 com.courier.modules.shipment.domain.ShipmentCharge charge,
                                 List<com.courier.modules.shipment.domain.ShipmentItem> items, boolean credit,
                                 String historyRemarks);

    /**
     * Saves a corrected international booking, already checked by the international booking screen: {@code next} holds the
     * new details, {@code charge} and {@code items} replace the stored ones. Only while BOOKED. The airway number, the
     * branch and who booked it stay. On a customer invoice only the company admin may change the customer or the amount.
     */
    Shipment updateInternational(UUID id, Long expectedVersion, com.courier.modules.shipment.domain.Shipment next,
                                 com.courier.modules.shipment.domain.ShipmentCharge charge,
                                 List<com.courier.modules.shipment.domain.ShipmentItem> items, boolean credit);

    /** The customer invoice an international booking is on; null when on none. */
    String internationalInvoiceNumber(UUID id);

    /** Whether a shipment of the company already has this shipment number. No {@code @PreAuthorize}: the portal checks a customer's own. */
    boolean isShipmentNumberInUse(UUID companyId, String shipmentNumber);

    /** The package type {@link #createFromPortalBooking} files a parcel or documents under; null when none is set up. */
    UUID portalPackageTypeId(UUID companyId, boolean document);

    /**
     * The next number of a business customer's own series, {@code <CUSTOMER_CODE><4-digit serial>} (e.g. VIWA0001, V224), skipping one already
     * used. Null when the customer has no code or it is too long for a shipment number (the monthly number is used then).
     * No {@code @PreAuthorize}: the portal's bulk booking is the caller.
     */
    String nextCustomerShipmentNumber(UUID companyId, UUID customerId, String customerCode);

    /**
     * Step 1 of handing a shipment to a courier: marks it as being forwarded, so a second attempt is refused. Refused unless
     * {@link com.courier.modules.shipment.domain.Shipment#forwardBlocker()} is null. No {@code @PreAuthorize}: only the forwarding
     * module (which checks who may forward) calls it.
     */
    Shipment beginForward(UUID id, String providerCode, String serviceName);

    /** Step 2 (courier accepted): records its AWB, label and cost and moves the shipment to FORWARDED. */
    Shipment completeForward(UUID id, com.courier.modules.shipment.application.command.ForwardRecord record);

    /** Step 2 (courier did not accept, or we cannot tell): clears the attempt, or when {@code unknown} keeps it flagged for checking. */
    default Shipment abandonForward(UUID id, boolean unknown, String note) {
        return abandonForward(id, unknown, note, null);
    }

    /** As above; when {@code unknown}, the courier's order id (if it gave one) is kept so the order can be found and cancelled later. */
    Shipment abandonForward(UUID id, boolean unknown, String note, String orderRef);

    /** A person has confirmed the courier holds nothing for an unconfirmed forward (or it was cancelled there): clears it so the shipment can be forwarded again. */
    Shipment clearUnconfirmedForward(UUID id, String reason);

    /**
     * A delivery attempt failed: the shipment (OUT_FOR_DELIVERY) goes back to its delivery branch (IN_SCAN) with the reason, the
     * attempt is counted, and it stays an open case until it is sent out again, delivered or returned. The customer is told.
     */
    Shipment markUndelivered(UUID shipmentId, com.courier.modules.shipment.domain.UndeliveredReason reason, String note);

    /**
     * Takes back a delivery recorded by mistake (owner, 2026-12-19): Company Admin, or a Branch Manager for a shipment of
     * their branch, with a reason. The shipment is at its delivery branch again (IN_SCAN), free for a new DRS; its POD is
     * removed, cash collected at delivery is due again, and what the delivery paid (COD, DRS charge, delivery
     * commissions, partner earning, vendor cost line) is reversed. Money received online through Razorpay stays received.
     */
    Shipment undoDelivery(UUID shipmentId, String reason);

    /**
     * The customer's choice for an open failed attempt (no {@code @PreAuthorize}: the customer portal has checked the booking is theirs).
     * REATTEMPT needs a date from today to 7 days ahead; CHANGE_ADDRESS writes the new address (and phone, if given) onto the shipment.
     */
    Shipment recordDeliveryChoice(UUID shipmentId, com.courier.modules.shipment.domain.DeliveryChoice choice,
                                  java.time.LocalDate date, String address, String phone);

    /** Open failed-delivery cases, oldest first: every one for the company admin, the ones at or for their branch otherwise. */
    List<Shipment> openUndelivered();

    /**
     * Starts the return to the sender (RTO), from the delivery branch or out for delivery; closes any open failed-attempt case.
     * The shipment then travels back to its booking branch on a normal Load Sheet (or, delivered from its own booking branch,
     * waits there) and ends with {@link #handBackToSender}.
     */
    Shipment returnToSender(UUID shipmentId, String reason);

    /**
     * The customer dropped this portal-booked parcel at {@code branchId}: its history shows that branch received it. At its booking
     * branch it stays Booked, so manifest and DRS work as before, and nothing is added once it has moved on. At another branch it is
     * In scan there, for that branch to deliver or send on; refused once it has moved on. No {@code @PreAuthorize}: the
     * pickup module has checked the caller may receive it.
     */
    void receivedBySelfDrop(UUID shipmentId, UUID branchId);

    /** Marks a shipment as a return pickup (a branch booked it by hand for a portal return pickup). Idempotent. */
    void markReturnPickup(UUID companyId, UUID shipmentId);

    /** Returns on their way back to the sender or waiting to be handed back; a branch manager sees the ones at or for their branch. */
    List<Shipment> openReturns();

    /** The booking branch hands a returned parcel to its sender: RETURNED, recording who received it (and a photo). */
    Shipment handBackToSender(UUID shipmentId, String receivedBy, String remarks, String photoUrl);

    Shipment create(CreateShipmentCommand command);

    /**
     * Checks and prices a booking with the same code as {@link #create}, saving nothing. Refuses what cannot be
     * priced or booked on this route, but only reports a short wallet and a needed E-Way Bill. The shipment's own field
     * rules (such as invoice value equal to declared value) are checked when it is booked.
     */
    BookingPreview preview(CreateShipmentCommand command);

    /** {@code walletSufficient} and {@code walletAvailable} are null when the wallet does not pay this booking. */
    record BookingPreview(ShipmentCharges charges, java.math.BigDecimal actualWeight,
                          java.math.BigDecimal volumetricWeight, java.math.BigDecimal chargeableWeight,
                          String destinationCityName, String weightSlabLabel, java.math.BigDecimal ratePerKg,
                          boolean ewayBillRequired, Boolean walletSufficient, java.math.BigDecimal walletAvailable) {
    }

    /**
     * Books, recording how the customer pays a Paid booking ({@code counterPayment} null: cash, as before).
     * Razorpay: booked with the payment pending (a QR for the final amount is opened next) and the branch
     * wallet is not debited.
     */
    Shipment create(CreateShipmentCommand command, com.courier.modules.shipment.application.command.CounterPayment counterPayment);

    /**
     * Full replacement of the editable fields, re-pricing the shipment (one booked in the customer portal or imported from
     * the old software keeps its price). Anyone with edit rights while it is {@code BOOKED}, the company admin at any status
     * but cancelled. The branch wallet and the counter payment follow the new amount.
     */
    Shipment update(UUID id, UpdateShipmentCommand command);

    /**
     * The charge columns of a customer invoice line, as they are to be after an edit from the proforma. Null leaves that
     * column as the booking has it. Freight, fuel, FOV and ODA go to the booking's own charges; docket, mathadi, packing
     * and other go to its Other Charges (docket, mathadi and packing are also kept apart for the invoice).
     */
    record InvoiceCharges(BigDecimal freight, BigDecimal docket, BigDecimal mathadi, BigDecimal packing,
                          BigDecimal fuel, BigDecimal fov, BigDecimal oda, BigDecimal other) {
        public boolean any() {
            return freight != null || docket != null || mathadi != null || packing != null || fuel != null || fov != null
                    || oda != null || other != null;
        }
    }

    /**
     * QA IS015: a booking edited from a proforma's line. Null fields stay as booked. {@code weight} is the actual weight
     * (what the invoice prints); {@code reason} is needed when charges change.
     */
    record InvoiceBookingEdit(String consignee, String deliveryPincode, BigDecimal weight, Integer pieces,
                              InvoiceCharges charges, String reason) {
    }

    /**
     * QA IS015 (owner: "edit booking from invoice"): changes the booking itself from a proforma line. Consignee,
     * destination pincode, weight and pieces go through {@link #update} (its validation, re-pricing, wallet and change
     * history, with the charge inputs kept as booked); edited charge columns are then put on the booking's charge row as
     * a typed amount (system amount, reason and user kept, within the company's final-amount limits), GST worked out
     * again. A booking paid at booking cannot have its charges changed here. The Company Admin or
     * {@code CUSTOMER_BILLING_UPDATE}: such staff may edit a booking past BOOKED from its proforma.
     */
    Shipment editFromInvoice(UUID id, String invoiceNumber, InvoiceBookingEdit edit);

    /** What a booking screen needs to open the shipment for editing: which screen, its charges, what is locked and why. */
    com.courier.modules.shipment.api.dto.ShipmentEditFormResponse editForm(UUID id);

    /** One shipment's outcome of {@link #changeBookingDate}: changed, unchanged (already that date) or refused, and why. */
    record BookingDateChange(UUID shipmentId, String shipmentNumber, String outcome, String message) {
        public static final String CHANGED = "CHANGED";
        public static final String UNCHANGED = "UNCHANGED";
        public static final String REFUSED = "REFUSED";
    }

    /**
     * Moves the booking date of several shipments at once, with the same rights as {@link #update}: anyone with edit
     * rights while BOOKED, the company admin at any status short of CANCELLED. Only the booking date and the expected
     * delivery date change; charges, GST and the wallet stay exactly as booked (owner, 2026-12-04). Not a future date.
     * A shipment that may not change is reported, not fatal: the others still move.
     */
    List<BookingDateChange> changeBookingDate(List<UUID> shipmentIds, LocalDate bookingDate);

    /**
     * One credit booking priced again: {@code CHANGES} (preview) / {@code CHANGED} (written), {@code UNCHANGED}, or
     * {@code SKIPPED} with the reason in {@code message}. {@code notes} are warnings for the accountant (no rate found,
     * lower than before, a typed Rate/KG dropped).
     */
    record ChargeRecalculation(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String status,
                               java.math.BigDecimal previousNet, java.math.BigDecimal newNet, String outcome, String message,
                               List<String> notes, List<ChargePart> parts) {
        public static final String CHANGES = "CHANGES";
        public static final String CHANGED = "CHANGED";
        public static final String UNCHANGED = "UNCHANGED";
        public static final String SKIPPED = "SKIPPED";

        public ChargeRecalculation(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String status,
                                   java.math.BigDecimal previousNet, java.math.BigDecimal newNet, String outcome, String message,
                                   List<String> notes) {
            this(shipmentId, shipmentNumber, bookingDate, status, previousNet, newNet, outcome, message, notes, List.of());
        }
    }

    /**
     * One charge of a recalculation, as booked ({@code before}) and as priced again ({@code after}); null = not
     * priced again (a skipped booking). Freight, ODA, FOV, each Charges Master line, typed Other, COD, discount, GST,
     * round off and the net, in that order.
     */
    record ChargePart(String code, String label, java.math.BigDecimal before, java.math.BigDecimal after) {
    }

    /**
     * {@code COMPANY_ADMIN} only: prices a business customer's credit booking again from the customer's rate card and
     * Charges Master as they are now, at its booking date, weight, pincodes and service, the way a fresh booking would:
     * freight, ODA, fuel, FOV and the customer's automatic charges. Typed Other, Door delivery and Appointment charges,
     * other ticked charges and an agreed Rate/KG stay. Written only when {@code apply}; nothing about invoices is
     * checked here (the caller does). Skipped: cancelled, portal / API / imported bookings, non-credit payment modes,
     * a recorded payment and a final amount typed by hand.
     */
    ChargeRecalculation recalculateCreditCharges(UUID shipmentId, boolean apply, String reason);

    /**
     * As {@link #recalculateCreditCharges}, but only for what rounding the weight up to the next full kg changes (owner,
     * 2026-12-29). A booking is changed only when today's rates on its weight before the round-off still give the amount it
     * was booked at, so the whole difference is the round-off. Otherwise something else changed since (the rate card, a
     * charge, GST, a minimum weight) and it is skipped, saying so.
     */
    ChargeRecalculation recalculateForRoundOff(UUID shipmentId, boolean apply, String reason);

    /**
     * As {@link #recalculateCreditCharges}, but only the ODA charge: today's ODA rates on the booking's pincode and weight, with
     * its GST and the net amount rounded again (owner, 2026-12-29). Freight, fuel, FOV and every other charge stay as booked, and
     * so does the weight. No rate card is needed. Skipped, saying so, when no ODA rates apply or the ODA pincode has no distance.
     */
    ChargeRecalculation recalculateForOda(UUID shipmentId, boolean apply, String reason);

    /**
     * Fills the billing weight of a booking saved before V309, without changing any amount: the FIXED slab's upper weight
     * when today's rate card prices the booking's chargeable weight, at its booking date, from a FIXED slab (also when its
     * amount was changed by hand since). Left alone when it has one, a typed Rate/KG, or no such slab.
     *
     * @return the billing weight set, or null when left alone
     */
    java.math.BigDecimal fillBillingWeight(UUID shipmentId);

    /**
     * {@code COMPANY_ADMIN} only: sets the Rate/KG of a still-{@code BOOKED} shipment and
     * recomputes freight, GST, commissions and net amount from it — nothing else about the
     * booking changes. May go below the slab rate (unlike booking, where it can only be raised).
     */
    Shipment updateRatePerKg(UUID id, Long expectedVersion, java.math.BigDecimal ratePerKg);

    /**
     * Adds, changes or clears (blank) the co-loader's number for this AWB (Forwarding No.) from the shipment page.
     * Needs SHIPMENT_UPDATE; refused on a cancelled shipment; at most 60 characters. Recorded in the shipment's activity.
     */
    Shipment setForwarderNumber(UUID id, String forwarderNumber);

    /** Change the package description (every item's name) of a shipment that is not cancelled; returns the items. */
    List<ShipmentItem> setDescription(UUID id, String description);

    /**
     * {@code COMPANY_ADMIN} only: switches a still-{@code BOOKED} shipment between a
     * collect-at-booking mode (PAID) and a collect-at-delivery one (TO_PAY). To PAID debits the
     * booking branch's wallet for the recalculated net amount (refused if the balance is short);
     * to TO_PAY credits back what was debited. Charges are recalculated and the shipment is
     * flagged so Track highlights it.
     */
    Shipment changePaymentMode(UUID id, Long expectedVersion, UUID paymentModeId);

    /** {@code COMPANY_ADMIN} only: the switch targets, their new amounts and the wallet balance. */
    com.courier.modules.shipment.api.dto.PaymentModeChangeResponse paymentModeChangeOptions(UUID id);

    /** Same recalculation as {@link #updateRatePerKg}, nothing saved — the "Calculate" button. */
    ShipmentCharges previewRatePerKg(UUID id, java.math.BigDecimal ratePerKg);

    Shipment getById(UUID id);

    Shipment getByTrackingNumber(String trackingNumber);

    /** Bulk Shipment Tracking report: whatever subset of {@code numbers} matches this
     *  company's shipments (by tracking or shipment number), in a single query — the
     *  caller is responsible for reconciling which of its input numbers came back. */
    List<Shipment> bulkTrack(Collection<String> numbers);

    /** POD/delivery data for a shipment — null once it's never been assigned for delivery,
     *  and unset (delivered fields null) until {@link #deliver} closes it out. */
    DeliveryAssignment getDeliveryAssignment(UUID shipmentId);

    /** Name of the delivery user, co-loader or vendor on the shipment's DRS; null when none is named. Same access as
     *  {@link #getDeliveryAssignment}, so a role that may not list users still sees who has the parcel. */
    String getDeliveryPerson(UUID shipmentId);

    /** Who the shipment's DRS names, each by its own kind; all null when it has none. */
    DeliveryHolders getDeliveryHolders(UUID shipmentId);

    record DeliveryHolders(String deliveryUser, String coLoader, String vendor) {
    }

    Page<Shipment> search(ShipmentCriteria criteria, Pageable pageable);

    /** Unpaged aggregates for the same search — the Booking/Delivery Report summary row. */
    ShipmentSummaryStats summaryStats(ShipmentCriteria criteria);

    /**
     * Commission totals for the same search, grouped by booking branch — the Commission
     * Report's branch-wise summary table. One row per booking branch with at least one
     * matching, charged shipment; a branch with no charge record on any matching shipment
     * is simply absent, not a zero row.
     */
    List<BranchCommissionSummary> commissionSummary(ShipmentCriteria criteria);

    /**
     * Shipment volume and outcome totals for the same search, grouped by booking branch —
     * the Branch Performance Report's per-branch row. One row per booking branch with at
     * least one matching shipment.
     */
    List<BranchPerformanceSummary> branchPerformance(ShipmentCriteria criteria);

    /**
     * Vendor Audit Report: per-branch paid/to-pay volumes and amounts, booking and
     * delivery (DRS) commission, ODA charges, other charges and cancellations for the same
     * search — reconciliation figures for a franchise/vendor branch. See {@link
     * VendorAuditRow} for the booking-vs-delivery grouping split and its one known
     * limitation. One row per company branch appearing as either a booking or a delivery
     * branch in the search.
     */
    List<VendorAuditRow> vendorAudit(ShipmentCriteria criteria);

    /**
     * Net amount per shipment, for the list row — batch-fetched (one query for the whole
     * page, not one per row) since {@code netAmount} lives on the separate
     * {@code shipment_charges} row, not on {@code Shipment} itself. A shipment missing
     * from the returned map has no charge record.
     */
    Map<UUID, BigDecimal> netAmountsFor(Collection<UUID> shipmentIds);

    /**
     * The commission breakdown (V28) per shipment, for the list row and the Booking/Delivery
     * Report exports — batch-fetched the same way as {@link #netAmountsFor}, since it lives
     * on the same {@code shipment_charges} row. A shipment missing from the returned map has
     * no charge record.
     */
    Map<UUID, com.courier.modules.shipment.domain.ShipmentCharge> chargesFor(Collection<UUID> shipmentIds);

    /**
     * Delivered-at per shipment, for the Delivery Report's list row — batch-fetched the
     * same way as {@link #netAmountsFor}, since {@code deliveredAt} lives on the separate
     * {@code DeliveryAssignment} row. A shipment missing from the returned map has not
     * been delivered (or has no assignment at all).
     */
    Map<UUID, java.time.Instant> deliveredAtFor(Collection<UUID> shipmentIds);

    /** Latest IN_SCAN ("received") timestamp per shipment — the Bulk Shipment Tracking
     *  report's Received Date column. Same batch-by-id shape as {@link #deliveredAtFor}. */
    Map<UUID, java.time.Instant> receivedAtFor(Collection<UUID> shipmentIds);

    /**
     * Current E-Way Bill invoice number per shipment, for the THC's own INVOICE NO column —
     * batch-fetched the same way as {@link #netAmountsFor}. A shipment missing from the
     * returned map has no E-Way Bill, or one with no invoice number recorded on it.
     */
    Map<UUID, String> invoiceNumbersFor(Collection<UUID> shipmentIds);

    /**
     * Current E-Way Bill's own provider-issued number per shipment (distinct from
     * {@link #invoiceNumbersFor}) — the THC's own E-WAY BILL NO column and the DRS's
     * own row. A shipment missing from the returned map has no E-Way Bill, or one whose
     * Part-A has not (yet) succeeded.
     */
    Map<UUID, String> ewayBillNumbersFor(Collection<UUID> shipmentIds);

    /** Each shipment's delivery district and state (either may be null); one query for the page. */
    Map<UUID, DeliveryPlace> deliveryPlacesFor(Collection<UUID> shipmentIds);

    record DeliveryPlace(String district, String state) {
    }

    /** Who booked and who delivered each shipment (names; either may be null); one query for the batch. */
    Map<UUID, Handlers> handlersFor(Collection<UUID> shipmentIds);

    record Handlers(String bookedBy, String deliveredBy) {
    }

    /** The packed items per shipment, batch-fetched for a list. A shipment missing from the map has none. */
    Map<UUID, List<ShipmentItem>> itemsFor(Collection<UUID> shipmentIds);

    /**
     * Every POD-kind asset (photo + signature, every historical upload, newest first) per
     * shipment, for the POD Review table's photo-preview column — batch-fetched the same way
     * as {@link #netAmountsFor}. A shipment missing from the returned map has no POD asset at
     * all (never captured, or delivered by a path that predates POD Auto Verification).
     */
    Map<UUID, List<com.courier.modules.shipment.domain.ShipmentAsset>> podAssetsFor(Collection<UUID> shipmentIds);

    /**
     * Every shipment scanned onto any of these manifests, within the caller's company —
     * the THC Report's shipment-count/weight/package-count aggregate, batch-fetched the
     * same "one query, not one per row" way as {@link #netAmountsFor}.
     */
    List<Shipment> findByManifestIds(Collection<UUID> manifestIds);

    /**
     * Cancels a shipment: before it has left the branch
     * ({@link com.courier.modules.shipment.domain.ShipmentStatus#isCancellable()}), or once DELIVERED (owner, 2027-01-01) by
     * the Company Admin or the manager of its branch, unless a final invoice or a cash bill charges it. Wallet entries,
     * commissions and partner earnings of the shipment are reversed after the commit.
     */
    Shipment cancel(UUID id, String remarks);

    /**
     * As {@link #cancel}, for the customer portal cancelling its own booking before pickup. No {@code @PreAuthorize}: the portal has
     * resolved the customer and checked the booking is theirs; a shipment already forwarded to a courier is refused.
     */
    Shipment cancelFromPortal(UUID id, String remarks);

    List<ShipmentItem> getItems(UUID shipmentId);

    ShipmentCharges getCharges(UUID shipmentId);

    List<ShipmentStatusHistory> getHistory(UUID shipmentId);

    List<ShipmentDocument> getDocuments(UUID shipmentId);

    ShipmentDocument addDocument(UUID shipmentId, AddDocumentCommand command);

    /** The shipment's current E-Way Bill, if it has one — see
     *  {@code EwayBillService.findLatestForShipment}. Empty when it never needed or never
     *  received one. */
    java.util.Optional<EwayBillService.EwayBillSnapshot> getEwayBill(UUID shipmentId);

    /** Every uploaded image of this shipment (booking photo, POD photo/signature), newest
     *  first — see {@link ShipmentAsset}. */
    List<ShipmentAsset> getAssets(UUID shipmentId);

    /**
     * Adds one optional, stamped proof photo to the shipment's current delivery attempt (at most 5 per attempt).
     * Never counts as the POD photo. Returns this attempt's proof photos, oldest first.
     */
    List<ShipmentAsset> addProofPhoto(UUID shipmentId, AddProofPhotoCommand command);

    /** Every proof photo of the shipment (all attempts), newest first. */
    List<ShipmentAsset> proofPhotos(UUID shipmentId);

    /** Ids of the proof photos stored after the shipment's current dispatch (the current attempt). */
    java.util.Set<UUID> currentAttemptProofIds(UUID shipmentId);

    /**
     * Stores a shipment photo — taken during booking, before the shipment leaves the
     * branch — in the configured object store and records it as a {@code BOOKING} asset.
     * Unlike {@link #uploadPodFile}, this persists the reference itself rather than
     * handing the URL back for a later call to fold in: a booking image is not part of any
     * state-machine step, so there is nothing else to wait for.
     *
     * @throws com.courier.shared.exception.BusinessRuleException the content type is not
     *         an accepted image, or no storage backend is configured
     */
    String uploadShipmentImage(UUID shipmentId, UploadShipmentImageCommand command);

    record UploadShipmentImageCommand(byte[] content, String filename, String contentType) {
    }

    /**
     * Persists a POD asset (photo or signature) immediately — the seam POD Auto
     * Verification ({@code com.courier.modules.pod}) uses to record the captured document
     * before the delivery decision is made, unlike {@link #deliver}'s own asset recording
     * which only fires once delivery actually commits. Requires no particular shipment
     * status — verification can run against an {@code OUT_FOR_DELIVERY} shipment that has
     * not yet been decided.
     *
     * @param kind {@code PHOTO} or {@code SIGNATURE}
     * @return the persisted asset, whose id is the {@code podDocumentId} the caller stamps
     *         onto its own verification record
     */
    ShipmentAsset attachPodAsset(UUID shipmentId, String kind, String url);

    /**
     * Called by {@code com.courier.modules.pod} whenever a shipment's POD verification
     * reaches {@code PASS} (AI auto-pass, a manual reviewer's approve, or a company-direct
     * upload). Marks the shipment {@code podApproved} and, if it is already {@code
     * DELIVERED} and its commission hasn't credited yet, credits it now — the delivery-time
     * mirror of the check {@code deliver()} itself runs when POD was already approved
     * before delivery. Idempotent: a second call for an already-approved/already-credited
     * shipment is a no-op.
     */
    void markPodApproved(UUID shipmentId);

    /** @param documentType one of the five the brief names, as a string on the wire */
    record AddDocumentCommand(String documentType, String documentName, String documentUrl,
                              String remarks) {
    }

    /** The persisted charge row plus the resolved route/rate codes, for a display-ready
     *  response. {@code applicableChargeLines} is resolved live off the shipment's own
     *  stored booking/delivery branch, chargeable weight and freight — not persisted, the
     *  same "recompute at read time" treatment {@code matchedRouteCode}/{@code
     *  matchedRateCode} already get — so a charge/setting renamed or reconfigured after
     *  booking still shows correctly; {@code charge.applicableCharges} (the persisted sum)
     *  is untouched and remains the source of truth for the actual net amount. */
    record ShipmentCharges(com.courier.modules.shipment.domain.ShipmentCharge charge,
                           String matchedRouteCode, String matchedRateCode,
                           java.util.List<com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator.Line>
                                   applicableChargeLines) {
    }

    // =================================================================== Shipment Movement (V19)
    //
    // Manifest orchestrates both "create a manifest" and "dispatch a manifest" — it is the
    // only module that needs to call the other (manifest -> shipment): a shipment already
    // knows nothing about manifests except its own manifestId, so there is no reverse
    // arrow, and no service-to-service Spring circular dependency between the two modules.

    /** Refuses unless every shipment belongs to {@code flowType} — a manifest only ever
     *  carries shipments of its own flow (STANDARD vs MSRTC never mix). */
    void requireFlowType(Collection<UUID> shipmentIds, FlowType flowType);

    /**
     * Called only by {@code ManifestServiceImpl.create} — attaches a {@code BOOKED}
     * shipment to a newly created manifest and transitions it to {@code MANIFEST_CREATED}.
     * Not exposed on its own REST endpoint.
     *
     * <p>Two ways a shipment can qualify: if it already carries a real next stop
     * ({@code nextLocationId} or, failing that, {@code deliveryBranchId} — a crossing hop,
     * or a legacy row from before Load Sheet deferred branch assignment), it must travel
     * exactly {@code expectedBookingBranchId} -&gt; {@code expectedDeliveryBranchId}, same
     * as ever. Otherwise (the normal case since Load Sheet — booked with no branch
     * resolved yet) it is matched by destination city instead: it must be sitting at
     * {@code expectedBookingBranchId} and its own {@code toCity} must match
     * {@code manifestDestinationCity} — {@code deliveryBranchId}/{@code nextLocationId} are
     * then set to {@code expectedDeliveryBranchId} for the first time.
     *
     * @throws com.courier.shared.exception.BusinessRuleException the shipment is not
     *         {@code BOOKED}/{@code READY_FOR_MANIFEST}, travels a different lane than the
     *         manifest, or (city path) isn't going to {@code manifestDestinationCity}
     */
    Shipment attachToManifest(UUID shipmentId, UUID manifestId, UUID expectedBookingBranchId,
                             UUID expectedDeliveryBranchId, String manifestDestinationCity);

    /** As above; {@code hubTransfer} true means {@code expectedDeliveryBranchId} is a hub
     *  stop only — a freshly BOOKED shipment gets its next stop set but no delivery branch. */
    Shipment attachToManifest(UUID shipmentId, UUID manifestId, UUID expectedBookingBranchId,
                             UUID expectedDeliveryBranchId, String manifestDestinationCity,
                             boolean hubTransfer);

    /**
     * Called only by {@code ManifestServiceImpl.removeShipment} — the inverse of
     * {@link #attachToManifest}. Clears {@code manifestId} and reverts the shipment to
     * {@code BOOKED} so it can be picked up by a future manifest.
     * One already past its booking branch reverts to {@code READY_FOR_MANIFEST}, or, when it had been in-scanned for
     * delivery at the branch it is at, to {@code IN_SCAN} there.
     *
     * @throws com.courier.shared.exception.BusinessRuleException the shipment is not
     *         {@code MANIFEST_CREATED}, or not currently on {@code manifestId}
     */
    Shipment detachFromManifest(UUID shipmentId, UUID manifestId);

    /**
     * A draft manifest is being deleted: every shipment still linked to it is released. One still
     * {@code MANIFEST_CREATED} reverts as {@link #detachFromManifest} does; any other (e.g. its status was overridden)
     * keeps its status and only loses the link, so it is no longer "on a manifest" for DRS or tracking.
     */
    void releaseFromDeletedManifest(UUID manifestId);

    /** Read-only — {@code ManifestServiceImpl.dispatch} uses this to enforce "at least one
     * shipment on the manifest" before it will dispatch. Loading Sheet folded into
     * {@code MANIFEST_CREATED} itself (V20, on direct request) — adding a shipment to a
     * manifest already is the "loading sheet created" milestone, so this simply reads every
     * {@code MANIFEST_CREATED} shipment on the manifest rather than a separate scanned
     * subset. */
    List<Shipment> findManifestCreatedShipments(UUID manifestId);

    /** Load Sheet's own "which city am I creating this for" picker — every distinct
     *  {@code toCity} among this branch's own BOOKED/READY_FOR_MANIFEST shipments that
     *  have no delivery branch resolved yet ({@code attachToManifest}'s city-matching
     *  path). A shipment already carrying a real next stop (crossing hop, or a legacy row)
     *  never appears here — it is attached the old, branch-matching way instead. */
    List<String> findEligibleDestinationCities(UUID currentLocationId);

    /** How many shipments on a manifest are in one of {@code statuses}. A plain count with no caller-role refusal, for
     *  the response of an action the caller has already been allowed to do (dispatch). */
    long countOnManifest(UUID manifestId, java.util.Set<com.courier.modules.shipment.domain.ShipmentStatus> statuses);

    /** Hub Dashboard's "Today's Inbound Shipments" — count of arrivals (final in-scan or
     *  a crossing hop) recorded at {@code branchId} within {@code [from, to)}. */
    long countArrivalsAt(UUID branchId, Instant from, Instant to);

    /**
     * Called only by {@code ManifestServiceImpl.dispatch}, after the manifest itself has
     * already been validated and moved to {@code DISPATCHED} — moves every given shipment
     * (already established to be its manifest's {@code MANIFEST_CREATED} shipments) to
     * {@code DISPATCHED} too, recording the vehicle and branch on each history entry.
     */
    List<Shipment> transitionToDispatched(List<UUID> shipmentIds, UUID manifestId, UUID vehicleId,
                                          UUID bookingBranchId);

    /**
     * Works the expected delivery date out again: first outscan date + delivery time once the shipment has been
     * outscanned, else booking date + delivery time. Bulk Shipment Correction calls it after re-dating a shipment.
     */
    void refreshExpectedDelivery(UUID shipmentId);

    /**
     * Called only by {@code ManifestServiceImpl.dispatch}, immediately after {@link
     * #transitionToDispatched}, and only for a {@code DeliveryMode.DIRECT_COMPANY_DELIVERY}
     * manifest — moves every given (already {@code DISPATCHED}) shipment straight to
     * {@code IN_SCAN}, since no delivery branch exists to receive it and the company
     * vehicle/driver just assigned carries it the rest of the way itself. Publishes no
     * wallet/commission event (unlike a real branch in-scan) — see
     * {@code ShipmentServiceImpl.deliver} for where a Direct Company Delivery shipment's
     * own booking-branch commission is credited instead, and its javadoc for which
     * delivery-branch-attributed money (TO_PAY debit, COD debit, DRS charge, delivery
     * weight commission) is deliberately skipped for these shipments.
     */
    List<Shipment> markPickedUpForDirectDelivery(List<UUID> shipmentIds);

    /**
     * Receives every tracking number at {@code receivingBranchId}. Each must resolve to
     * a {@code DISPATCHED} shipment whose {@code deliveryBranchId} equals
     * {@code receivingBranchId} — the brief's own "Receiving Branch must match Delivery
     * Branch" rule. Per-item result, same "bulk operation reports per-row" shape
     * {@code BranchService.assignUsers} already uses.
     *
     * @param manifestNumber          purely descriptive — only used in a shortage ticket's
     *                                subject/description, never validated or looked up
     * @param missingTrackingNumbers  the operator's own explicit "not physically on this
     *                                THC" checklist answer (In Scan's unchecked rows) —
     *                                when non-empty, auto-raises a Support ticket (category
     *                                "Shipment Issue", HIGH priority) against the company so
     *                                a short receipt is never silently lost. Null/empty
     *                                raises nothing, same behaviour as before this existed.
     * @param remarks                 optional — replaces the default status-history text
     *                                ("In scan"/"In scan at crossing hub…") on every
     *                                shipment this call actually receives.
     * @param photoUrl                optional — from {@link #uploadInScanPhoto}, attached as
     *                                a shared {@code ShipmentAssetType.IN_SCAN} photo to every
     *                                shipment this call actually receives.
     */
    BulkMovementResult inScan(UUID receivingBranchId, List<String> trackingNumbers, String manifestNumber,
                              List<String> missingTrackingNumbers, String remarks, String photoUrl);

    /**
     * Uploads one photo taken while receiving shipments at In Scan — not tied to a single
     * shipment up front (a batch scan may receive several), so it is stored under a
     * {@code companyId/in-scan/…} key rather than {@code companyId/shipmentId/…} the way
     * {@link #uploadShipmentImage} and {@link #uploadPodFile} are. The returned URL is
     * passed into {@link #inScan}'s {@code photoUrl} and attached to every shipment that
     * call actually receives.
     */
    String uploadInScanPhoto(UploadInScanPhotoCommand command);

    record UploadInScanPhotoCommand(byte[] content, String filename, String contentType) {
    }

    /**
     * Assigns a delivery user to every shipment id, each of which must be {@code IN_SCAN}.
     * Creates or replaces that shipment's {@code DeliveryAssignment} row and moves it to
     * {@code OUT_FOR_DELIVERY}. Per-item result, same shape as {@link #inScan}.
     * {@code vehicleId}/{@code fuelCost}/{@code deliveryCharge} are all optional — same
     * "trip expenses, no validation beyond what the controller already did" treatment
     * {@code ManifestService.dispatch} gives its own trip-expense fields — and are
     * stamped on every row this call touches, same as the generated {@code drsNumber}.
     */
    /**
     * A delivery boy's own DRS ("Make my DRS"): assigns {@code shipmentIds} to {@code callerId} on one new DRS number.
     * Only {@link SelfDrsService} calls this, after its own branch and duty checks; the per-shipment status rules of
     * {@link #assignOutForDelivery} still apply. Skips the delivery-user lookup (a rider may not read users).
     */
    BulkMovementResult startOwnDrs(Collection<UUID> shipmentIds, UUID callerId, UUID vehicleId);

    BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                             UUID vehicleId, java.math.BigDecimal fuelCost,
                                             java.math.BigDecimal deliveryCharge);

    /** As above, but delivered by a co-loader ({@code coLoaderId}) instead of a staff user; exactly one of the two. */
    BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                             UUID vehicleId, java.math.BigDecimal fuelCost,
                                             java.math.BigDecimal deliveryCharge, UUID coLoaderId);

    /**
     * As above, "With Forwarder No.": {@code forwarderNumbers} (shipment id → the co-loader's own number, max 60) is
     * checked before anything is assigned, then saved on each shipment that went out for delivery. Null or empty: none.
     */
    BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                             UUID vehicleId, java.math.BigDecimal fuelCost,
                                             java.math.BigDecimal deliveryCharge, UUID coLoaderId,
                                             java.util.Map<UUID, String> forwarderNumbers);

    /**
     * As above, or taken out by a vendor ({@code vendorBranchId}, an active Pickup-Delivery Partner branch); exactly one of
     * delivery user, co-loader and vendor. The vendor is only recorded on the DRS: the delivery branch does not change, so
     * that branch closes the delivery and earns its commission, and no vendor earning accrues.
     */
    BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                             UUID vehicleId, java.math.BigDecimal fuelCost,
                                             java.math.BigDecimal deliveryCharge, UUID coLoaderId, UUID vendorBranchId,
                                             java.util.Map<UUID, String> forwarderNumbers);

    /** Result of a successful delivery-OTP request — mirrors {@code ManifestService
     *  .DispatchOtpIssued}, kept as its own record since {@code modules.shipment} must not
     *  depend on {@code modules.manifest} (see {@code ManifestServiceImpl}'s class doc). */
    record DeliveryOtpIssued(String maskedMobile, int expiresInMinutes) {
    }

    /**
     * Generates a 4-digit OTP, stores its hash against a re-issuable per-company/delivery-user
     * challenge ({@code DeliveryDispatchOtp}), and sends it to that delivery user's mobile over
     * the company's configured SMS channel — same mechanism {@code ManifestService
     * .requestDispatchOtp} uses for the driver dispatch OTP. Refuses an unknown delivery user or
     * one with no mobile number on file.
     */
    DeliveryOtpIssued requestDeliveryDispatchOtp(UUID deliveryUserId);

    /**
     * Verifies {@code otp} against the delivery user's currently-issued code — a wrong code
     * counts against a small attempt limit before the code is invalidated outright and a fresh
     * one must be requested. Verification is currently optional: {@link #assignOutForDelivery}
     * does not require it to have succeeded first, same "optional for now" stance
     * {@code ManifestService.verifyDispatchOtp} takes for THC dispatch.
     */
    void verifyDeliveryDispatchOtp(UUID deliveryUserId, String otp);

    /**
     * Branch staff hand a parcel over themselves before it went through the usual manifest, in-scan and DRS steps: it is
     * received at the caller's own branch (which becomes its delivery branch and carries its To Pay, exactly as an
     * in-scan there would) and goes on a DRS in the caller's name. {@link #deliver} then closes it the normal way, with
     * its POD, Cash / Online collection and commissions. Allowed from BOOKED, READY_FOR_MANIFEST, MANIFEST_CREATED,
     * DISPATCHED and IN_SCAN; OUT_FOR_DELIVERY is returned unchanged. The caller's branch must be on the parcel's way
     * (booking, current, next or delivery branch), and one in-scanned at another branch stays that branch's.
     * A company admin may do it for any branch: the parcel's own delivery branch when theirs is not on its way.
     */
    Shipment takeForDelivery(UUID shipmentId);

    /**
     * Closes a delivery: captures receiver name (required), remarks, and the optional
     * OTP/signature/photo, moves the shipment to {@code DELIVERED}.
     *
     * @throws com.courier.shared.exception.BusinessRuleException the shipment is not
     *         {@code OUT_FOR_DELIVERY}
     */
    Shipment deliver(UUID shipmentId, DeliverCommand command);

    /**
     * Records whether the installation the customer asked for was done (V218): once, on a DELIVERED shipment that needs it, by its
     * delivery person or office staff. Installed: the Charges Master's Installation Charges (the customer's own rate, else the
     * company's) plus GST is added to the shipment's charges, and a portal booking paid from the wallet is debited it.
     */
    Shipment recordInstallation(UUID shipmentId, boolean installed);

    /**
     * For a delivery person, throws {@code ResourceNotFoundException} unless the shipment is assigned to them (its
     * {@code DeliveryAssignment.deliveryUserId} is the caller). Does nothing for any other caller. Used by the POD
     * module before it runs a verification.
     */
    void requireOwnDelivery(UUID shipmentId);

    /**
     * True when the caller is the delivery user who closed this shipment's delivery, and it was delivered less than
     * {@code window} ago. Lets the rider upload a missing or rejected POD after delivery (My Deliveries).
     */
    boolean ownDeliveredWithin(UUID shipmentId, java.time.Duration window);

    /**
     * Opt-in per company ({@code CompanySettings.manualStatusOverrideEnabled}) manual
     * correction: pushes one shipment to {@code command.targetStatus()} by hand, for a
     * {@code COMPANY_ADMIN}/{@code BRANCH_MANAGER}, from any current status — including one
     * a normal screen (THC/DRS/Deliver) would never let this shipment reach next.
     *
     * <p>When the jump <em>is</em> a legal {@link ShipmentStatus#canTransitionTo} edge that a
     * real service method already covers ({@code IN_SCAN->OUT_FOR_DELIVERY} via
     * {@link #assignOutForDelivery}, {@code OUT_FOR_DELIVERY->DELIVERED} via {@link #deliver},
     * {@code ->CANCELLED} via {@link #cancel}) and that method's own precondition is met, this
     * delegates to it — money/wallet/POD side effects fire exactly as they would from that
     * screen. {@code command} carries whichever of that method's own required fields apply
     * (e.g. {@code deliveryUserId} for an OUT_FOR_DELIVERY jump, {@code receiverName} for a
     * DELIVERED jump).
     *
     * <p>Otherwise — an arbitrary jump (e.g. straight from {@code BOOKED} to {@code DELIVERED}),
     * or a legal edge whose real method's precondition isn't met (no {@code DeliveryAssignment}
     * row yet, say) — this falls back to a raw status write with <b>no side effect at all</b>:
     * no commission credit, no wallet debit, no POD gate. {@link OverrideStatusResult#warning()}
     * is non-null exactly when this fallback ran, so the caller can surface it.
     *
     * @throws com.courier.shared.exception.BusinessRuleException the company has not enabled
     *         {@code manualStatusOverrideEnabled}, the shipment is already in a terminal status
     *         (DELIVERED/RETURNED/CANCELLED), or {@code reason} is blank
     */
    OverrideStatusResult overrideStatus(UUID shipmentId, OverrideStatusCommand command);

    /**
     * Company admin only: marks the shipment DELIVERED to {@code receiverName} on {@code deliveredOn} (today when null)
     * from any status short of cancelled or returned, for a POD the admin is adding. An OUT_FOR_DELIVERY shipment goes
     * through the normal delivery; any other is moved straight to DELIVERED with no delivery-side money posted. A shipment
     * already DELIVERED is returned unchanged.
     */
    Shipment markDeliveredForPod(UUID shipmentId, String receiverName, java.time.LocalDate deliveredOn, String remarks);

    /**
     * Company admin only: removes the shipment's POD photo and signature so a new one can be added. The rows are kept,
     * marked removed, for the audit trail; the shipment's status and delivered date stay as they are.
     */
    Shipment removePod(UUID shipmentId, String reason);

    /**
     * Office staff attach a POD or proof file (image or PDF) to the shipment, at any status. It does not change the
     * status, the delivered date or the POD photo/signature; up to {@value #MAX_POD_ATTACHMENTS} per shipment.
     */
    ShipmentAsset addPodAttachment(UUID shipmentId, AddPodAttachmentCommand command);

    /** The shipment's POD and proof files attached by office staff, newest first. */
    List<ShipmentAsset> podAttachments(UUID shipmentId);

    /** Company admin only: hides one attached file; the row is kept, marked removed, for the audit trail. */
    void removePodAttachment(UUID shipmentId, UUID attachmentId, String reason);

    int MAX_POD_ATTACHMENTS = 20;

    /** {@code type} is {@code POD} or {@code PROOF}. */
    record AddPodAttachmentCommand(byte[] content, String filename, String contentType, String type) {
    }

    /**
     * @param targetStatus    required
     * @param reason          required, kept on {@code shipment_status_history.remarks}
     * @param deliveryUserId  used only when {@code targetStatus == OUT_FOR_DELIVERY}
     * @param vehicleId       optional, forwarded to {@link #assignOutForDelivery} only
     * @param fuelCost        optional, forwarded to {@link #assignOutForDelivery} only
     * @param deliveryCharge  optional, forwarded to {@link #assignOutForDelivery} only
     * @param receiverName    used only when {@code targetStatus == DELIVERED}
     * @param otp             optional, forwarded to {@link #deliver} only
     * @param signatureUrl    optional, forwarded to {@link #deliver} only
     * @param photoUrl        optional, forwarded to {@link #deliver} only
     */
    record OverrideStatusCommand(ShipmentStatus targetStatus, String reason, UUID deliveryUserId,
                                 UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge,
                                 String receiverName, String otp, String signatureUrl, String photoUrl) {
    }

    /**
     * @param viaRealMethod true when a real service method ran (side effects applied)
     * @param warning       non-null only for the raw fallback path — explains that no side
     *                      effect fired, for the caller to surface to the user
     */
    record OverrideStatusResult(Shipment shipment, boolean viaRealMethod, String warning) {
    }

    /**
     * Stores one POD file (photo or signature capture) in the configured object store
     * and returns its URL — the caller then passes that URL into {@link #deliver} as
     * {@code signatureUrl}/{@code photoUrl}, the same "URL is what deliver() takes"
     * contract as before, now backed by a real upload instead of a caller-supplied link.
     *
     * @throws com.courier.shared.exception.BusinessRuleException {@code kind} is not
     *         {@code PHOTO}/{@code SIGNATURE}, the content type is not an accepted
     *         image/video/PDF, or no storage backend is configured
     */
    String uploadPodFile(UUID shipmentId, UploadPodFileCommand command);

    /** Oldest first, one step per status the shipment has actually reached — see {@code getHistory}
     * for the raw append-only log this is built from. */
    List<TimelineStep> timeline(UUID shipmentId);

    /**
     * One row per DRS "run" — a delivery user + delivery branch + calendar day, grouped
     * from {@code DeliveryAssignment} rows (there is still no separate DRS/batch table; a
     * run's identity is still this grouping, not the number — see {@code
     * MEMORY/modules/shipment-movement.md}). Since V31, each {@link #assignOutForDelivery}
     * call stamps a unique {@code drsNumber} ({@code "DRS" + 6-digit serial}) on every row
     * it touches; the summary surfaces the most recent one in the group, null for runs made
     * entirely of rows that predate that column. {@code from}/{@code to} default to the
     * trailing 30 days when null. {@code deliveryBranchId} restricts to one branch's runs
     * when given (a {@code BRANCH_MANAGER}'s own branch) — filtered server-side so a caller
     * scoped to one branch never receives another branch's rows over the wire.
     */
    List<DrsSummary> listDrs(java.time.LocalDate from, java.time.LocalDate to, UUID deliveryBranchId);

    /** Scan → DRS → Edit: more parcels on an existing DRS (same number, delivery boy / co-loader, vehicle and day). */
    BulkMovementResult addToDrs(String drsNumber, java.util.Collection<UUID> shipmentIds);

    /** Self DRS "Verify & Print" (V262): who at the branch checked and printed a DRS, and when. */
    record DrsVerification(UUID verifiedBy, String verifiedByName, java.time.Instant verifiedAt) {
    }

    /**
     * Scan → DRS → Verify & Print on a Self DRS: records the caller as the one who checked and printed it. The first
     * verification stays (a reprint returns it unchanged). Only a DRS the delivery boy made himself can be verified.
     */
    DrsVerification verifyDrs(String drsNumber);

    /** Scan → DRS → Edit: an undelivered parcel comes off the DRS and goes back to Pending Delivery (IN_SCAN). */
    void removeFromDrs(String drsNumber, UUID shipmentId);

    /** Every shipment on one DRS run — same grouping key {@link #listDrs} used to build the row. */
    DrsDetail getDrsDetail(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate);

    /** One co-loader's DRS run (deliveryUserId null), or a staff user's when coLoaderId is null. */
    DrsDetail getDrsDetail(UUID deliveryUserId, UUID coLoaderId, UUID deliveryBranchId, java.time.LocalDate runDate);

    /** One DRS by its number (listDrs gives one row per number); null number = the whole day's run, as before. */
    DrsDetail getDrsDetail(UUID deliveryUserId, UUID coLoaderId, UUID deliveryBranchId, java.time.LocalDate runDate, String drsNumber);

    /** One row per DRS number (delivery user + branch + day + number); rows from before DRS numbers existed
     *  (pre-V31, number null) still group by delivery user + delivery branch + calendar day. */
    record DrsSummary(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                      String drsNumber, int shipmentCount, int deliveredCount, int pendingCount, UUID coLoaderId,
                      int failedCount, UUID vendorBranchId,
                      /** The delivery boy made this DRS himself in the app (Make my DRS). */
                      boolean selfMade,
                      /** Self DRS "Verify & Print" (V262): who checked and printed it, and when; null until then. */
                      DrsVerification verification) {
        public DrsSummary(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                          String drsNumber, int shipmentCount, int deliveredCount, int pendingCount, UUID coLoaderId,
                          int failedCount, UUID vendorBranchId, boolean selfMade) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipmentCount, deliveredCount, pendingCount,
                    coLoaderId, failedCount, vendorBranchId, selfMade, null);
        }

        public DrsSummary(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                          String drsNumber, int shipmentCount, int deliveredCount, int pendingCount, UUID coLoaderId,
                          int failedCount, UUID vendorBranchId) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipmentCount, deliveredCount, pendingCount,
                    coLoaderId, failedCount, vendorBranchId, false);
        }

        public DrsSummary(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                          String drsNumber, int shipmentCount, int deliveredCount, int pendingCount, UUID coLoaderId) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipmentCount, deliveredCount, pendingCount,
                    coLoaderId, 0, null, false);
        }

        public DrsSummary(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                          String drsNumber, int shipmentCount, int deliveredCount, int pendingCount) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipmentCount, deliveredCount, pendingCount, null, 0, null, false);
        }
    }

    record DrsShipmentRow(UUID shipmentId, String shipmentNumber, String trackingNumber,
                          String receiverName, String receiverAddress, String receiverContact, UUID paymentModeId,
                          BigDecimal netAmount, com.courier.modules.shipment.domain.ShipmentStatus status,
                          java.time.Instant deliveredAt, String ewayBillNumber,
                          String fromCity, String toCity, BigDecimal codAmount, String deliveryPincode,
                          Integer numberOfPackages, BigDecimal actualWeight,
                          /** The co-loader's own number ("With Forwarder No."), null when none. */
                          String forwarderNumber, java.time.LocalDate bookingDate) {
    }

    record DrsDetail(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                     String drsNumber, List<DrsShipmentRow> shipments, UUID vehicleId,
                     /** The delivery boy made this DRS himself in the app (Make my DRS). */
                     boolean selfMade,
                     /** Self DRS "Verify & Print" (V262): who checked and printed it, and when; null until then. */
                     DrsVerification verification) {
        public DrsDetail(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                         String drsNumber, List<DrsShipmentRow> shipments, UUID vehicleId, boolean selfMade) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipments, vehicleId, selfMade, null);
        }

        public DrsDetail(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                         String drsNumber, List<DrsShipmentRow> shipments, UUID vehicleId) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipments, vehicleId, false);
        }

        public DrsDetail(UUID deliveryUserId, UUID deliveryBranchId, java.time.LocalDate runDate,
                         String drsNumber, List<DrsShipmentRow> shipments) {
            this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipments, null);
        }
    }

    /**
     * {@code receiverRelation}, {@code proof} and {@code deliveredOn} (V178, Delivery Updation) are optional: null
     * {@code deliveredOn} or today means now; a past date is recorded at noon India time on that day.
     * {@code overrideReason}/{@code overrideNote} (V209): office staff closing a delivery person's shipment that has no
     * POD photo must give a reason (OTHER needs a note); a delivery person may never send one.
     */
    record DeliverCommand(String receiverName, String remarks, String otp, String signatureUrl,
                          String photoUrl, String receiverRelation, com.courier.modules.shipment.domain.DeliveryProof proof,
                          java.time.LocalDate deliveredOn,
                          com.courier.modules.shipment.domain.PodOverrideReason overrideReason, String overrideNote,
                          /** Installation done (true) or not (false), for a shipment that needs it; null = not recorded now. */
                          Boolean installed,
                          /** More POD photos besides {@code photoUrl}, each kept as its own photo; null or empty = none. */
                          java.util.List<String> morePhotoUrls,
                          /** How the customer paid a To-Pay / COD amount: CASH or ONLINE; null = cash. */
                          com.courier.modules.shipment.domain.DeliveryCollection.Method collectionMode) {

        public DeliverCommand(String receiverName, String remarks, String otp, String signatureUrl,
                              String photoUrl, String receiverRelation, com.courier.modules.shipment.domain.DeliveryProof proof,
                              java.time.LocalDate deliveredOn,
                              com.courier.modules.shipment.domain.PodOverrideReason overrideReason, String overrideNote,
                              Boolean installed, java.util.List<String> morePhotoUrls) {
            this(receiverName, remarks, otp, signatureUrl, photoUrl, receiverRelation, proof, deliveredOn, overrideReason, overrideNote,
                    installed, morePhotoUrls, null);
        }

        public DeliverCommand(String receiverName, String remarks, String otp, String signatureUrl,
                              String photoUrl, String receiverRelation, com.courier.modules.shipment.domain.DeliveryProof proof,
                              java.time.LocalDate deliveredOn,
                              com.courier.modules.shipment.domain.PodOverrideReason overrideReason, String overrideNote,
                              Boolean installed) {
            this(receiverName, remarks, otp, signatureUrl, photoUrl, receiverRelation, proof, deliveredOn, overrideReason, overrideNote,
                    installed, null);
        }

        public DeliverCommand(String receiverName, String remarks, String otp, String signatureUrl,
                              String photoUrl, String receiverRelation, com.courier.modules.shipment.domain.DeliveryProof proof,
                              java.time.LocalDate deliveredOn,
                              com.courier.modules.shipment.domain.PodOverrideReason overrideReason, String overrideNote) {
            this(receiverName, remarks, otp, signatureUrl, photoUrl, receiverRelation, proof, deliveredOn, overrideReason, overrideNote, null);
        }

        public DeliverCommand(String receiverName, String remarks, String otp, String signatureUrl, String photoUrl) {
            this(receiverName, remarks, otp, signatureUrl, photoUrl, null, null, null);
        }

        public DeliverCommand(String receiverName, String remarks, String otp, String signatureUrl,
                              String photoUrl, String receiverRelation, com.courier.modules.shipment.domain.DeliveryProof proof,
                              java.time.LocalDate deliveredOn) {
            this(receiverName, remarks, otp, signatureUrl, photoUrl, receiverRelation, proof, deliveredOn, null, null);
        }
    }

    /**
     * @param kind {@code PHOTO} or {@code SIGNATURE} — controls only the storage key,
     *             both kinds accept the same content types
     */
    record UploadPodFileCommand(byte[] content, String filename, String contentType, String kind) {
    }

    /** {@code capturedAt} is required; the location fields are ignored (stored null) when {@code locationAvailable} is false. */
    record AddProofPhotoCommand(byte[] content, String filename, String contentType, java.time.Instant capturedAt,
                                java.math.BigDecimal latitude, java.math.BigDecimal longitude, Integer accuracyM,
                                Boolean locationAvailable) {
    }

    /** One outcome per input item — {@code message} is null on success. */
    record MovementOutcome(String reference, boolean success, String message) {
    }

    /** {@code drsNumber} is only ever set by {@link #assignOutForDelivery} — null for
     *  every other bulk movement (e.g. {@link #inScan}). {@code shortageTicketNumber} is
     *  only ever set by {@link #inScan}, and only when it was called with a non-empty
     *  {@code missingTrackingNumbers} — null otherwise. */
    record BulkMovementResult(List<MovementOutcome> results, String drsNumber, String shortageTicketNumber) {
        public BulkMovementResult(List<MovementOutcome> results) {
            this(results, null, null);
        }

        public BulkMovementResult(List<MovementOutcome> results, String drsNumber) {
            this(results, drsNumber, null);
        }

        public long successCount() {
            return results.stream().filter(MovementOutcome::success).count();
        }

        public long failureCount() {
            return results.size() - successCount();
        }
    }

    record TimelineStep(com.courier.modules.shipment.domain.ShipmentStatus status, String label,
                        java.time.Instant changedAt, UUID changedBy, boolean completed) {
    }
}
