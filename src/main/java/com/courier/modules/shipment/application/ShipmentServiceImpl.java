package com.courier.modules.shipment.application;

import com.courier.modules.communication.application.provider.SentMessageContent;
import static com.courier.shared.security.SecurityUtils.denyDeliveryPerson;
import com.courier.modules.communication.application.CommunicationConfigJson;
import com.courier.modules.communication.application.CommunicationSettingService;
import com.courier.modules.communication.application.provider.ProviderSendException;
import com.courier.modules.communication.application.provider.SmsProvider;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.CommunicationSetting;
import com.courier.modules.crossing.application.CrossingService;
import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.application.RouteService;
import com.courier.modules.master.domain.Route;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.application.PricingResult;
import com.courier.modules.pricing.application.command.PricingCommand;
import com.courier.modules.pricing.domain.ChargeableWeightCalculator;
import com.courier.modules.pricing.domain.RoundingRule;
import com.courier.modules.pricing.domain.VolumetricCalculator;
import com.courier.modules.pricing.domain.WeightCalculator;
import com.courier.modules.rate.application.RateService;
import com.courier.modules.rate.domain.Rate;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.command.ShipmentEditForm;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.MonthlyShipmentNumberRepository;
import com.courier.modules.shipment.domain.CompanyDrsSequenceRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryCollection;
import com.courier.modules.shipment.domain.FlowType;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.DeliveryDispatchOtp;
import com.courier.modules.shipment.domain.DeliveryDispatchOtpRepository;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.BranchCommissionSummary;
import com.courier.modules.shipment.domain.BranchPerformanceSummary;
import com.courier.modules.shipment.domain.PackageId;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentDocument;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentType;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentSpecifications;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.InstallationStatus;
import com.courier.modules.shipment.domain.ShipmentFieldChange;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentSummaryStats;
import com.courier.modules.shipment.domain.ShipmentTotals;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.modules.shipment.domain.VendorAuditRow;
import com.courier.modules.support.application.TicketCategoryService;
import com.courier.modules.support.application.TicketService;
import com.courier.modules.support.application.command.CreateTicketCommand;
import com.courier.modules.support.domain.Ticket;
import com.courier.modules.support.domain.TicketCategory;
import com.courier.modules.support.domain.TicketPriority;
import com.courier.shared.activity.application.ActivityContext;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.RateNotFoundException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.CreatedRoles;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.Comparator;
import com.courier.modules.finance.application.command.BookingDebitCommand;
import com.courier.modules.finance.application.command.CodDeliveryDebitCommand;
import com.courier.modules.finance.application.command.ShipmentReversalCommand;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Shipment Booking use cases. Per-method {@code @PreAuthorize} gates by JWT role tier —
 * see {@link ShipmentService} for the audiences. Company isolation is the project's usual
 * two layers: the Hibernate filter, plus {@code findByIdWithinCompany} on every single-row
 * load, so a foreign shipment id 404s.
 *
 * <p>This class orchestrates; it does not re-decide. Sender/receiver are plain text typed
 * at booking time, stored on the shipment row exactly as typed — {@link Shipment} itself
 * still carries no {@code customerId} FK. On {@link #create}, both are separately
 * find-or-created as {@code Customer} master data by exact mobile match
 * ({@link CustomerService#findOrCreateForBooking}), purely so the next booking's
 * name/mobile search surfaces them — that write never affects the shipment's own fields
 * and its failure is not expected (see the method for why it isn't wrapped defensively).
 * Every cross-module id it does still carry
 * (branch, service/package/payment type, route, rate) is validated by the module that owns
 * it — most of that validation happens inside one call to
 * {@link PricingEngine#calculate}, which already runs route, serviceability, rate and
 * weight-slab validation. See the class-level notes on each private helper for exactly
 * which module answers which question.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentServiceImpl implements ShipmentService {

    private static final String ENTITY = "Shipment";

    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "')";
    private static final String READERS = "isAuthenticated()";
    /** Looking a shipment up needs no right (owner, 2026-12-24): any company staff user tracks. A customer keeps to the
     *  portal and a platform operator still needs the right. What each may see stays limited inside the methods. */
    private static final String TRACKERS = "hasAuthority('SHIPMENT_READ') or (isAuthenticated() and !hasAnyRole('"
            + Roles.CUSTOMER + "', '" + Roles.SUPER_ADMIN + "', '" + Roles.PLATFORM_ADMIN + "'))";
    /** {@link #WRITERS} plus the delivery person, for exactly the road actions the app makes: POD upload, deliver and
     *  a failed attempt. A delivery person is further held to their own shipments ({@link #requireOwnDelivery}). */
    private static final String DELIVERY_WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "', '" + Roles.DELIVERY_PERSON + "', '"
            + Roles.DELIVERY_OPERATOR + "')";

    /** Narrower than {@link #WRITERS} on purpose — {@link #overrideStatus} bypasses the
     *  normal per-screen flow entirely, so it stays out of an {@code OPERATOR}'s reach. */
    private static final String OVERRIDE_WRITERS =
            "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.BRANCH_MANAGER + "')";

    private static final int DEFAULT_OTP_EXPIRY_MINUTES = 5;
    private static final SecureRandom OTP_RANDOM = new SecureRandom();

    /** The YYMM prefix of a tracking number — UTC, so the month never depends on the
     *  server's local timezone. */
    private static final DateTimeFormatter YEAR_MONTH =
            DateTimeFormatter.ofPattern("yyMM").withZone(ZoneOffset.UTC);

    /** The YYMM prefix of an auto-generated shipment number: the month in India when it is booked. */
    private static final DateTimeFormatter SHIPMENT_NUMBER_PERIOD =
            DateTimeFormatter.ofPattern("yyMM").withZone(java.time.ZoneId.of("Asia/Kolkata"));
    /** {@code <YYMM><serial>}: four digits, or more once a month passes 9999. */
    private static final java.util.regex.Pattern MONTHLY_SHIPMENT_NUMBER =
            java.util.regex.Pattern.compile("^(\\d{2}(?:0[1-9]|1[0-2]))(\\d{4}|[1-9]\\d{4,5})$");

    private final ShipmentRepository shipmentRepository;
    private final ShipmentItemRepository itemRepository;

    /** Prices of partner carriers for PIN codes we do not serve (V304); optional so hand-built instances (tests) still work. */
    private com.courier.modules.shipment.domain.PartnerCarrierPort partnerCarriers;
    private com.courier.modules.master.application.PincodeDemandLog pincodeDemand;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPartnerCarriers(com.courier.modules.shipment.domain.PartnerCarrierPort partnerCarriers) {
        this.partnerCarriers = partnerCarriers;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPincodeDemand(com.courier.modules.master.application.PincodeDemandLog pincodeDemand) {
        this.pincodeDemand = pincodeDemand;
    }
    /** ODA rates by distance and weight; optional so hand-built instances (tests) still work. */
    private com.courier.modules.oda.application.OdaChargeService odaCharges;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOdaCharges(com.courier.modules.oda.application.OdaChargeService odaCharges) {
        this.odaCharges = odaCharges;
    }

    /** Blanks credit (To Be Billed) amounts for users below company admin; absent in plain unit tests. */
    private CreditAmountPolicy creditAmounts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCreditAmounts(CreditAmountPolicy creditAmounts) {
        this.creditAmounts = creditAmounts;
    }
    /** A business customer's GST %, charged on their bookings; absent in plain unit tests. */
    private com.courier.modules.customerbilling.application.CustomerGst customerGst;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCustomerGst(com.courier.modules.customerbilling.application.CustomerGst customerGst) {
        this.customerGst = customerGst;
    }
    private final ShipmentChargeRepository chargeRepository;
    private static final java.time.ZoneId INDIA = java.time.ZoneId.of("Asia/Kolkata");
    private final ShipmentStatusHistoryRepository historyRepository;
    private final ShipmentDocumentRepository documentRepository;
    private final DeliveryAssignmentRepository deliveryAssignmentRepository;
    private final MonthlyShipmentNumberRepository monthlyShipmentNumberRepository;
    private final CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    private final CompanyDrsSequenceRepository companyDrsSequenceRepository;

    private final ServiceTypeService serviceTypeService;
    private final PackageTypeService packageTypeService;
    private final PaymentModeService paymentModeService;
    private final RateService rateService;
    private final RouteService routeService;
    private final PricingEngine pricingEngine;
    private final PricingProperties pricingProperties;
    private final WalletService walletService;
    private final com.courier.modules.company.application.UserService userService;
    private final com.courier.modules.company.application.BranchService branchService;
    private final com.courier.modules.shipment.domain.BranchLookupPort branchLookup;
    private final com.courier.modules.master.domain.PaymentModeRepository paymentModeRepository;
    private final com.courier.modules.master.domain.ServiceTypeRepository serviceTypeRepository;
    private final com.courier.modules.master.domain.PackageTypeRepository packageTypeRepository;
    private final CustomerService customerService;
    private final CrossingService crossingService;
    private final TicketService ticketService;
    private final TicketCategoryService ticketCategoryService;
    private final EwayBillService ewayBillService;
    private final FreightCalculationService freightCalculationService;
    private final com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;
    private final com.courier.modules.charge.application.BookingChargeService bookingChargeService;

    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final FileStoragePort fileStoragePort;
    private final ShipmentAssetRepository shipmentAssetRepository;

    private final DeliveryDispatchOtpRepository deliveryDispatchOtpRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.courier.modules.company.application.CompanySettingsService companySettingsService;
    private final CommunicationSettingService communicationSettingService;
    private final SmsProvider smsProvider;
    private final ObjectMapper objectMapper;
    private final ShipmentPaymentService shipmentPaymentService;
    private final com.courier.modules.manifest.application.CoLoaderService coLoaderLookup;
    /** Read-only: the latest POD verification gates delivery-person deliveries (same direct read
     *  {@code PublicTrackingServiceImpl} and {@code ShipmentPortalQueries} already make). */
    private final com.courier.modules.pod.domain.PodVerificationRepository podVerificationRepository;
    private final com.courier.modules.shipment.domain.UserLookupPort userLookup;
    /** Records how a To-Pay / COD amount was collected at deliver (cash, or online through a Razorpay QR). */
    private final DeliveryCollectionService deliveryCollectionService;

    // ------------------------------------------------------------------- create

    @Override
    @Transactional
    // Narrower than WRITERS: booking is the one method named in the Menu + Permission
    // Management example (Shipment Booking -> SHIPMENT_CREATE), retrofit onto the
    // permission catalogue rather than the coarser role-tier check every other WRITERS
    // method here still uses.
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')" + OpsMenuAccess.BOOK)
    public Shipment create(CreateShipmentCommand command) {
        return create(command, null);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')" + OpsMenuAccess.BOOK)
    public Shipment create(CreateShipmentCommand command,
                           com.courier.modules.shipment.application.command.CounterPayment counterPayment) {
        UUID companyId = requireCompany();
        // Everything that can refuse or price the booking, shared with preview so that the two cannot differ.
        BookingQuote quote = quote(command, companyId, true);
        com.courier.modules.shipment.domain.PartnerCarrierPort.Carrier carrier = quote.carrier();
        List<ShipmentItem> items = quote.items();
        WeightSummary weight = quote.weight();
        LocalDate bookingDate = quote.bookingDate();
        boolean crossing = quote.crossing();
        UUID firstCrossingBranch = quote.firstCrossingBranch();
        com.courier.modules.company.domain.Branch bookingBranch = quote.bookingBranch();
        FlowType flowType = quote.flowType();
        UUID msrtcDeliveryBranchId = quote.msrtcDeliveryBranchId();
        String manualShipmentNumber = quote.manualShipmentNumber();
        boolean ewayBillRequired = quote.ewayBillRequired();
        FreightCalculationResult freightCalc = quote.freightCalc();
        PricingResult priced = quote.priced();
        ServiceType serviceType = quote.serviceType();
        BigDecimal codAmount = quote.codAmount();
        BigDecimal otherCharges = quote.otherCharges();
        BigDecimal appointmentDeliveryCharge = quote.appointmentDeliveryCharge();
        boolean insuranceApplicable = quote.insuranceApplicable();
        DeliveryType deliveryType = quote.deliveryType();
        BigDecimal doorDeliveryCharge = quote.doorDeliveryCharge();
        BigDecimal toPayCharge = quote.toPayCharge();
        BigDecimal codCharge = quote.codCharge();
        BigDecimal fovAmount = quote.fovAmount();
        List<com.courier.modules.charge.application.BookingChargeService.Line> chargeLines = quote.chargeLines();
        BigDecimal systemNetAmount = quote.systemNetAmount();
        BigDecimal finalAmount = quote.finalAmount();
        BigDecimal netAmount = quote.netAmount();
        boolean paidAtBooking = quote.paidAtBooking();
        // Razorpay: booked with the payment pending; the customer scans a QR for this exact amount into the
        // company's Razorpay account, so the branch wallet is neither checked nor debited. Cash / UPI QR: the
        // wallet pays, as before.
        ShipmentPayment.Method counterMethod = counterPayment == null ? ShipmentPayment.Method.CASH
                : counterPayment.methodOrCash();
        if (!paidAtBooking && counterPayment != null && counterPayment.method() != null) {
            throw new BusinessRuleException("Choose how the customer pays only on a Paid booking.");
        }
        boolean razorpay = paidAtBooking && counterMethod == ShipmentPayment.Method.RAZORPAY;
        if (razorpay) {
            shipmentPaymentService.requireRazorpayReady(companyId);
        }
        // QR/UPI into a company admin's account (V235): the wallet is neither checked nor debited; the booking user owes
        // it until that admin approves the handover entry raised below.
        boolean upiToAdmin = paidAtBooking && counterPayment != null && counterPayment.upiToAdmin();
        if (upiToAdmin) {
            shipmentPaymentService.requireUpiReceiver(counterPayment.receivedBy());
        }
        if (paidAtBooking && !razorpay && !upiToAdmin) {
            requireSufficientBalance(command.bookingBranchId(), netAmount);
        }

        Shipment shipment = Shipment.builder()
                .shipmentNumber(manualShipmentNumber != null && !manualShipmentNumber.isEmpty()
                        ? manualShipmentNumber
                        : nextShipmentNumber(companyId))
                .trackingNumber(nextTrackingNumber(companyId))
                .bookingDate(bookingDate)
                .bookingBranchId(command.bookingBranchId())
                .flowType(flowType)
                .deliveryBranchId(msrtcDeliveryBranchId)
                .fromCity(bookingBranch.getCity())
                .toCity(freightCalc.destinationCityName())
                .currentLocationId(command.bookingBranchId())
                .nextLocationId(flowType == FlowType.MSRTC ? msrtcDeliveryBranchId
                        : (crossing ? firstCrossingBranch : null))
                .pickupPincode(command.pickupPincode())
                .deliveryPincode(command.deliveryPincode())
                .destinationAreaId(command.destinationAreaId())
                .businessCustomerId(command.businessCustomerId())
                .senderName(command.senderName())
                .senderAddress(command.senderAddress())
                .senderContact(command.senderContact())
                .receiverName(command.receiverName())
                .receiverAddress(command.receiverAddress())
                .receiverContact(command.receiverContact())
                .serviceTypeId(command.serviceTypeId())
                .packageTypeId(command.packageTypeId())
                .paymentModeId(command.paymentModeId())
                .shipmentType(command.shipmentType() == null ? ShipmentType.NON_DOCUMENT : command.shipmentType())
                .expectedDeliveryDate(carrier != null
                        ? carrier.etaMaxDays() == null ? null : bookingDate.plusDays(carrier.etaMaxDays())
                        : expectedDeliveryDate(bookingDate, serviceType, command.deliveryPincode(), command.packageTypeId()))
                .actualWeight(weight.actualWeight())
                .volumetricWeight(weight.volumetricWeight())
                .chargeableWeight(weight.chargeableWeight())
                .minWeightApplied(weight.minWeightApplied())
                .declaredValue(command.declaredValue())
                .numberOfPackages(command.numberOfPackages() == null ? 1 : command.numberOfPackages())
                .status(ShipmentStatus.BOOKED)
                .remarks(command.remarks())
                .invoiceValue(command.invoiceValue())
                .codAmount(codAmount)
                .ewayBillRequired(ewayBillRequired)
                .appointmentDelivery(Boolean.TRUE.equals(command.appointmentDelivery()))
                .appointmentDate(command.appointmentDate())
                .appointmentTimeSlot(command.appointmentTimeSlot())
                .insuranceApplicable(insuranceApplicable)
                .deliveryType(deliveryType)
                .bookedVia(command.bookedVia())
                .defaultRate(freightCalc.defaultRate())
                .ratePending(freightCalc.ratePending() && !quote.free())
                .build();
        shipment.setUcode(command.ucode() == null || command.ucode().isBlank() ? null : command.ucode().trim());
        shipment.setReturnPickup(command.returnPickup());
        if (carrier != null) {
            shipment.setCarrierQuoteId(carrier.quoteId());
            shipment.setCarrierProvider(carrier.providerCode());
            shipment.setCarrierServiceCode(carrier.serviceCode());
            shipment.setCarrierServiceName(carrier.serviceName());
        }
        shipment.applyInvariants();
        Shipment saved = shipmentRepository.save(shipment);
        if (carrier != null) {
            partnerCarriers.booked(carrier.quoteId());
            if (pincodeDemand != null) {
                // Still a PIN code we do not serve: it counts towards switching it on.
                pincodeDemand.missed(command.deliveryPincode(), command.destinationAreaId(), null, command.businessCustomerId(),
                        command.bookingBranchId());
            }
        }

        if (ewayBillRequired) {
            ewayBillService.generatePartAForShipment(saved.getId(), command.ewayBill(),
                    ewayBillContext(command.senderName(), command.senderAddress(), command.pickupPincode(),
                            command.receiverName(), command.receiverAddress(), command.deliveryPincode(), items));
        } else if (command.ewayBill() != null) {
            ewayBillService.upsertForShipment(saved.getId(), command.ewayBill());
        }

        // Reuse-or-create master data for next time's search suggestion; not a shipment
        // field, so a bad name/mobile here fails the whole booking same as any other
        // write in this transaction — no separate try/catch carve-out for it.
        customerService.findOrCreateForBooking(command.senderName(), command.senderContact());
        customerService.findOrCreateForBooking(command.receiverName(), command.receiverContact());

        persistItems(saved, companyId, items);
        ShipmentCharge savedCharge = persistCharges(saved, companyId, priced, otherCharges, typedOda(command), bookingBranch, freightCalc,
                command.ratePerKgOverride(), appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, codCharge,
                fovAmount);
        if (quote.free()) {
            freeOfCost(savedCharge);
            chargeRepository.save(savedCharge);
        }
        bookingChargeService.record(saved.getId(), chargeLines);
        if (finalAmount != null) {
            applyFinalAmount(savedCharge, finalAmount, command.finalAmountReason(), bookingBranch, bookingGstPercentage(command.businessCustomerId()));
            chargeRepository.save(savedCharge);
        }
        String booked = command.returnPickup() ? "Reverse shipment booked (return pickup to the business customer)" : "Shipment booked";
        if (carrier != null) {
            booked += " for " + carrier.serviceName() + ": we do not deliver to " + command.deliveryPincode();
        }
        if (freightCalc.ratePending() && !quote.free()) {
            booked += "; rate pending: " + freightCalc.ratePendingReason();
        }
        appendHistory(saved, companyId, null, ShipmentStatus.BOOKED, finalAmount == null ? booked
                : booked + "; final amount changed from %s to %s: %s".formatted(systemNetAmount.stripTrailingZeros().toPlainString(),
                finalAmount.stripTrailingZeros().toPlainString(), command.finalAmountReason().trim()));

        if (crossing) {
            crossingService.createLegs(saved.getId(), command.crossingBranchIds(), command.crossingCharge());
        }

        log.info("Shipment {} ({}) booked in company {} by {}", saved.getShipmentNumber(),
                saved.getId(), companyId, currentActor());
        Map<String, Object> auditValues = new java.util.LinkedHashMap<>(Map.of("shipmentNumber", saved.getShipmentNumber(),
                "trackingNumber", saved.getTrackingNumber(), "netAmount", netAmount.toPlainString()));
        if (command.returnPickup()) {
            auditValues.put("returnPickup", true);
        }
        if (carrier != null) {
            auditValues.put("partnerCarrier", carrier.serviceName());
        }
        if (freightCalc.ratePending() && !quote.free()) {
            auditValues.put("ratePending", freightCalc.ratePendingReason());
        }
        if (finalAmount != null) {
            auditValues.put("systemNetAmount", systemNetAmount.toPlainString());
            auditValues.put("finalAmountReason", command.finalAmountReason().trim());
        }
        auditService.record(AuditAction.SHIPMENT_BOOKED, ENTITY, saved.getId(), auditValues);

        if (paidAtBooking) {
            shipmentPaymentService.recordAtBooking(saved, counterMethod,
                    counterPayment == null ? null : counterPayment.reference(), netAmount,
                    upiToAdmin ? counterPayment.receivedBy() : null);
        }
        if (paidAtBooking && !razorpay && !upiToAdmin) {
            // Commission itself is credited later, when the shipment is in-scanned at its
            // own final delivery branch — see ShipmentEvent.InScanCommissionEarned,
            // published from scanOneIn.
            eventPublisher.publishEvent(new ShipmentEvent.PrepaidBookingConfirmed(
                    saved.getId(), companyId, saved.getBookingBranchId(), saved.getShipmentNumber(),
                    netAmount, Instant.now()));
        }
        eventPublisher.publishEvent(new ShipmentEvent.Booked(saved.getId(), companyId, Instant.now()));

        return saved;
    }


    @Override
    // Not read-only: a branch without a wallet row yet gets one when its balance is read.
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')")
    public BookingPreview preview(CreateShipmentCommand command) {
        UUID companyId = requireCompany();
        BookingQuote quote = quote(command, companyId, false);
        ShipmentCharge charge = toCharge(quote.priced(), quote.otherCharges(), typedOda(command), quote.bookingBranch(),
                quote.freightCalc(), command.ratePerKgOverride(), quote.appointmentDeliveryCharge(),
                quote.insuranceApplicable(), quote.doorDeliveryCharge(), quote.toPayCharge(), quote.codCharge(),
                quote.fovAmount());
        if (quote.free()) {
            freeOfCost(charge);
        }
        if (quote.finalAmount() != null) {
            applyFinalAmount(charge, quote.finalAmount(), command.finalAmountReason(), quote.bookingBranch(),
                    bookingGstPercentage(command.businessCustomerId()));
        }
        ShipmentCharges charges = new ShipmentCharges(charge, resolveRouteCode(charge), resolveRateCode(charge),
                applicableChargesCalculator.resolve(command.serviceTypeId(), quote.weight().chargeableWeight(),
                        quote.weight().actualWeight(), totalQuantity(quote.items()), command.bookingBranchId(), null,
                        charge.getFreight()));
        BigDecimal available = quote.paidAtBooking()
                ? walletService.getForBranch(command.bookingBranchId()).getAvailableBalance() : null;
        return new BookingPreview(charges, quote.weight().actualWeight(), quote.weight().volumetricWeight(),
                quote.weight().chargeableWeight(), quote.freightCalc().destinationCityName(),
                quote.freightCalc().weightSlabLabel(), quote.freightCalc().ratePerKg(), quote.ewayBillRequired(),
                available == null ? null : available.compareTo(quote.netAmount()) >= 0, available);
    }

    /** A checked and priced booking, nothing saved. {@code netAmount} is {@code finalAmount} when the operator typed one. */
    private record BookingQuote(
            List<ShipmentItem> items, WeightSummary weight, LocalDate bookingDate, boolean crossing,
            UUID firstCrossingBranch, com.courier.modules.company.domain.Branch bookingBranch, FlowType flowType,
            UUID msrtcDeliveryBranchId, String manualShipmentNumber, boolean ewayBillRequired,
            FreightCalculationResult freightCalc, PricingResult priced, ServiceType serviceType, BigDecimal codAmount,
            BigDecimal otherCharges, BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
            DeliveryType deliveryType, BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal codCharge,
            BigDecimal fovAmount, List<com.courier.modules.charge.application.BookingChargeService.Line> chargeLines,
            BigDecimal systemNetAmount, BigDecimal finalAmount, BigDecimal netAmount, boolean paidAtBooking,
            com.courier.modules.shipment.domain.PartnerCarrierPort.Carrier carrier, boolean free) {
    }

    /** The partner carrier this booking is for, checked to have priced exactly this; null for our own network. */
    private com.courier.modules.shipment.domain.PartnerCarrierPort.Carrier partnerCarrier(CreateShipmentCommand command,
            List<ShipmentItem> items, WeightSummary weight, FlowType flowType) {
        if (command.carrierQuoteId() == null) {
            return null;
        }
        if (partnerCarriers == null || flowType == FlowType.MSRTC) {
            throw new BusinessRuleException("This booking cannot be made for a partner carrier.");
        }
        if (command.returnPickup()) {
            throw new BusinessRuleException("A reverse shipment (return pickup) cannot be booked for a partner carrier.");
        }
        PaymentMode mode = paymentModeService.getById(command.paymentModeId());
        if (mode.isCollectAtDelivery() && !mode.isCashOnDelivery()) {
            throw new BusinessRuleException("To Pay is not possible with a partner carrier: it cannot collect our freight from the receiver.");
        }
        return partnerCarriers.require(command.carrierQuoteId(), new com.courier.modules.shipment.domain.PartnerCarrierPort.Booking(
                command.bookingBranchId(), command.deliveryPincode(), command.destinationAreaId(), command.businessCustomerId(),
                weight.actualWeight(), volume(items), command.numberOfPackages() == null ? 1 : command.numberOfPackages(),
                codAmountFor(mode, command.businessCustomerId(), command.codAmount())));
    }

    private static BigDecimal volume(List<ShipmentItem> items) {
        return items.stream().filter(i -> i.getLengthCm() != null && i.getWidthCm() != null && i.getHeightCm() != null)
                .map(i -> i.getLengthCm().multiply(i.getWidthCm()).multiply(i.getHeightCm())
                        .multiply(BigDecimal.valueOf(i.getQuantity() == null ? 1 : i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The carrier's quoted freight in the place of our own rate card's. */
    private static FreightCalculationResult carrierFreight(com.courier.modules.shipment.domain.PartnerCarrierPort.Carrier carrier,
            com.courier.modules.company.domain.Branch branch, String deliveryPincode, BigDecimal chargeableWeight) {
        BigDecimal none = BigDecimal.ZERO.setScale(MONEY_SCALE);
        return new FreightCalculationResult(null, branch.getId(), branch.getBranchCode(), branch.getBranchName(), null, null,
                carrier.city(), null, deliveryPincode, carrier.city(), chargeableWeight, carrier.serviceName(),
                carrier.freight().divide(chargeableWeight, 2, java.math.RoundingMode.HALF_UP), carrier.freight(), false, none,
                carrier.freight());
    }

    /** What the carrier priced stays: an edit of a partner carrier booking may correct names and addresses, not the parcels. */
    private static void requireSameForCarrier(Shipment s, UpdateShipmentCommand command, List<ShipmentItem> before,
                                              List<ShipmentItem> items, WeightSummary weight) {
        boolean same = Objects.equals(s.getDeliveryPincode(), command.deliveryPincode())
                && (command.destinationAreaId() == null || Objects.equals(s.getDestinationAreaId(), command.destinationAreaId()))
                && sameAmount(s.getActualWeight(), weight.actualWeight()) && sameAmount(volume(before), volume(items))
                && (command.numberOfPackages() == null || Objects.equals(s.getNumberOfPackages(), command.numberOfPackages()));
        if (!same) {
            throw new BusinessRuleException(("Shipment %s is booked with %s at its price for this PIN code and these parcels. "
                    + "Cancel it and book again to change them.").formatted(s.getShipmentNumber(), s.getCarrierServiceName()));
        }
    }

    /** @param booking false for a preview, which reports a missing E-Way Bill instead of refusing it */
    private BookingQuote quote(CreateShipmentCommand command, UUID companyId, boolean booking) {
        if (command.returnPickup() && command.businessCustomerId() == null) {
            throw new BusinessRuleException("A reverse booking needs the business customer it goes back to.");
        }

        List<ShipmentItem> items = buildItems(command.items(), command.actualWeight(),
                command.length(), command.width(), command.height());
        WeightSummary weight = summariseWeight(items, command.serviceTypeId(), command.packageTypeId(), companyId, command.businessCustomerId(),
                isDocument(command.packageTypeId(), command.shipmentType()));
        if (command.carrierQuoteId() == null) {   // a partner carrier's quote is for the parcel's own weight
            weight = withMinimum(weight, command.businessCustomerId(), command.serviceTypeId(), command.packageTypeId(),
                    isDocument(command.packageTypeId(), command.shipmentType()));
        }
        requireWithinPackageTypeCeiling(command.packageTypeId(), weight.actualWeight());

        LocalDate bookingDate = command.bookingDate() == null ? LocalDate.now(INDIA) : command.bookingDate();

        boolean crossing = Boolean.TRUE.equals(command.crossing());
        if (crossing && (command.crossingBranchIds() == null || command.crossingBranchIds().isEmpty())) {
            throw new BusinessRuleException(
                    "Pick at least one branch this shipment is crossing through, or turn Crossing off.");
        }
        UUID firstCrossingBranch = crossing ? command.crossingBranchIds().get(0) : null;

        com.courier.modules.company.domain.Branch bookingBranch = branchService.getById(command.bookingBranchId());

        // MSRTC books straight to a delivery branch picked (or resolved from the pincode) at
        // the counter, so it is the one flow that writes deliveryBranchId at booking. STANDARD
        // is untouched: its delivery branch is still assigned later, by Load Sheet.
        FlowType flowType = command.flowType() == null ? FlowType.STANDARD : command.flowType();
        UUID msrtcDeliveryBranchId = null;
        if (flowType == FlowType.MSRTC) {
            msrtcDeliveryBranchId = requireMsrtcDeliveryBranch(companyId, command.bookingBranchId(),
                    command.deliveryBranchId(), crossing);
        }

        String manualShipmentNumber = command.manualShipmentNumber() == null
                ? null : command.manualShipmentNumber().trim();
        if (manualShipmentNumber != null && !manualShipmentNumber.isEmpty()
                && shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, manualShipmentNumber)) {
            throw new BusinessRuleException(
                    "Shipment number '%s' is already in use.".formatted(manualShipmentNumber));
        }

        // E-Way Bill gate, ahead of pricing and AWB generation, exactly where the brief's
        // own booking flow places it: no-op when invoiceValue does not exceed the
        // company's threshold, otherwise requires command.ewayBill() to carry at least an
        // invoice number/date — the minimum a Part-A request needs. Only missing *data*
        // blocks the booking; the actual provider call (below, after the shipment has an
        // id) never does — its failure is caught and persisted as FAILED, retryable later.
        boolean ewayBillRequired = ewayBillService.isRequired(command.invoiceValue());
        if (booking) {
            ewayBillService.requireBookingData(command.invoiceValue(), command.ewayBill());
        }

        // Freight is District Level Freight's own job now, not the Pricing Engine's —
        // authoritative, mandatory, never trusted from the frontend. Computed ahead of
        // `priceIt` (which still supplies fuel/handling/insurance/discount/round-off/GST%,
        // untouched) so a missing configuration blocks the booking before anything else
        // is validated. See `FreightCalculationServiceImpl` for the full sequence.
        com.courier.modules.shipment.domain.PartnerCarrierPort.Carrier carrier = partnerCarrier(command, items, weight, flowType);
        FreightCalculationResult freightCalc = carrier != null
                ? carrierFreight(carrier, bookingBranch, command.deliveryPincode(), weight.chargeableWeight())
                : freightCalculationService.calculate(
                command.bookingBranchId(), command.deliveryPincode(), command.destinationAreaId(),
                weight.chargeableWeight(), command.businessCustomerId(), command.declaredValue(),
                new FreightCalculationService.TariffInput(command.serviceTypeId(), command.packageTypeId(),
                        totalQuantity(items), bookingDate, command.pickupPincode(), command.returnPickup()));
        PaymentMode paymentMode = paymentModeService.getById(command.paymentModeId());
        // Free of cost: nothing is charged, so neither a rate nor the amounts typed on the screen matter.
        boolean free = paymentMode.isFreeOfCost();
        if (!free) {
            requireRateNotDecreased(command.ratePerKgOverride(), freightCalc);
            requireCustomerExtraCharges(command.otherCharges(), freightCalc);
        }

        // Delivery Branch is no longer picked, decided, or even resolved at booking —
        // Load Sheet is the only place a shipment's deliveryBranchId gets written, by
        // destination city (see ShipmentServiceImpl.attachToManifest), or never at all
        // for Direct Company Delivery. Pricing (Route/Rate's old branch-pair matching)
        // runs with no delivery branch every time now; District Level Freight (the
        // authoritative freight figure) never needed one — it keys off district, not
        // branch.
        PricingResult priced = priceIt(command.businessCustomerId(), command.bookingBranchId(), null,
                command.pickupPincode(), command.deliveryPincode(), command.serviceTypeId(),
                command.packageTypeId(), command.paymentModeId(), weight.chargeableWeight(),
                command.declaredValue(), bookingDate, command.freightFactorOverride(),
                weight.actualWeight(), totalQuantity(items));

        ServiceType serviceType = serviceTypeService.getById(command.serviceTypeId());
        requireMayStayUnpriced(freightCalc, paymentMode, command.bookedVia(), command.ratePerKgOverride(), command.finalAmount());

        // Charges Master (V192): the charges the clerk ticked (COD from the master), the rest riding as Other Charges.
        BigDecimal codAmount = codAmountFor(paymentMode, command.businessCustomerId(), command.codAmount());
        com.courier.modules.shipment.domain.CollectionAmount.requireReasonable(codAmount, command.receiverContact(), command.senderContact());
        BigDecimal appointmentDeliveryCharge = command.appointmentDeliveryCharge() == null
                ? BigDecimal.ZERO : command.appointmentDeliveryCharge();
        boolean credit = customerBooking(command.businessCustomerId());
        // A typed FOV amount above zero turns FOV on (Cash / Credit Booking, owner 2026-12-19).
        // A document has none, ticked, typed or not (owner, 2026-12-31).
        boolean document = isDocument(command.packageTypeId(), command.shipmentType());
        boolean insuranceApplicable = !document && (Boolean.TRUE.equals(command.insuranceApplicable())
                || command.fovCharge() != null && command.fovCharge().signum() > 0
                || credit && bookingChargeService.hasCustomerFov(command.businessCustomerId(), command.serviceTypeId(), command.packageTypeId()));
        DeliveryType deliveryType = command.deliveryType() == null ? DeliveryType.DOOR : command.deliveryType();
        BigDecimal doorDeliveryCharge = deliveryType == DeliveryType.DOOR && command.doorDeliveryCharge() != null
                ? command.doorDeliveryCharge() : BigDecimal.ZERO;
        BigDecimal toPayCharge = toPayChargeFor(paymentMode);
        Extras extras = extras(command.businessCustomerId(), command.serviceTypeId(), command.packageTypeId(), command.otherCharges(),
                credit ? bookingChargeService.withCustomerCharges(command.businessCustomerId(), command.serviceTypeId(), command.packageTypeId(),
                        command.additionalCharges(), codAmount, command.returnPickup()) : command.additionalCharges(), List.of(), freightCalc, command.ratePerKgOverride(), typedOda(command),
                weight.chargeableWeight(), totalQuantity(items), codAmount, insuranceApplicable,
                fovValue(command.invoiceValue(), command.declaredValue()), document ? BigDecimal.ZERO : command.fovCharge(), command.fuelCharge());
        BigDecimal otherCharges = extras.otherCharges();
        BigDecimal codCharge = free ? BigDecimal.ZERO : extras.codCharge();
        BigDecimal fovAmount = extras.fovAmount();
        List<com.courier.modules.charge.application.BookingChargeService.Line> chargeLines = free ? List.of() : extras.lines();
        BigDecimal netAmount = free ? BigDecimal.ZERO.setScale(MONEY_SCALE) : netAmountWithOtherCharges(priced, otherCharges, typedOda(command), bookingBranch,
                freightCalc, command.ratePerKgOverride(), appointmentDeliveryCharge, insuranceApplicable,
                doorDeliveryCharge, toPayCharge, codCharge, fovAmount);
        // The operator may type the final amount instead (within the company's limits, with a reason): everything
        // from here on (wallet check, payment, audit) uses it; the charge is adjusted to it after it is saved.
        BigDecimal systemNetAmount = netAmount;
        BigDecimal finalAmount = free ? null
                : requireFinalAmountAllowed(command.finalAmount(), command.finalAmountReason(), netAmount);
        if (finalAmount != null) {
            netAmount = finalAmount;
        }

        if (paymentMode.isCashOnDelivery() && codAmount == null) {
            throw new BusinessRuleException("Enter the COD collection amount: what the rider collects from the consignee.");
        }
        // Counter COD: the shipper pays freight + COD charge now (the rider collects only the COD amount). Credit COD: billed.
        boolean paidAtBooking = !free && paymentMode.isCollectAtBooking()
                || (codCharge.signum() > 0 && command.businessCustomerId() == null);
        return new BookingQuote(
                items, weight, bookingDate, crossing, firstCrossingBranch, bookingBranch, flowType,
                msrtcDeliveryBranchId, manualShipmentNumber, ewayBillRequired, freightCalc, priced, serviceType,
                codAmount, otherCharges, appointmentDeliveryCharge, insuranceApplicable, deliveryType,
                doorDeliveryCharge, toPayCharge, codCharge, fovAmount, chargeLines, systemNetAmount, finalAmount,
                netAmount, paidAtBooking, carrier, free);
    }

    // ------------------------------------------------------------------- forwarding to a courier partner

    @Override
    @Transactional
    public Shipment beginForward(UUID id, String providerCode, String serviceName) {
        UUID companyId = requireCompany();
        Shipment s = shipmentRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        String blocker = s.forwardBlocker();
        if (blocker != null) {
            throw new BusinessRuleException(blocker);
        }
        s.setForwardProvider(providerCode);
        s.setForwardService(serviceName);
        s.setForwardState("SUBMITTING");
        s.setForwardNote(null);
        return shipmentRepository.save(s);
    }

    @Override
    @Transactional
    public Shipment completeForward(UUID id, com.courier.modules.shipment.application.command.ForwardRecord r) {
        UUID companyId = requireCompany();
        Shipment s = shipmentRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        if (!"SUBMITTING".equals(s.getForwardState()) && !"UNKNOWN".equals(s.getForwardState())) {
            throw new BusinessRuleException("This shipment is not being forwarded.");
        }
        ShipmentStatus previous = s.getStatus();
        if (!previous.canTransitionTo(ShipmentStatus.FORWARDED)) {
            throw new BusinessRuleException("A shipment that is " + previous.name().toLowerCase(java.util.Locale.ROOT) + " cannot be forwarded.");
        }
        s.setForwardProvider(r.providerCode());
        s.setForwardService(r.serviceName());
        s.setForwardState("BOOKED");
        s.setForwardAwb(r.awb());
        s.setForwardOrderRef(r.orderRef());
        s.setForwardLabelUrl(r.labelUrl());
        s.setForwardCost(r.cost());
        s.setForwardNote(null);
        s.setForwardedAt(Instant.now());
        s.setForwardedBy(SecurityUtils.getCurrentUserId().orElse(null));
        s.setStatus(ShipmentStatus.FORWARDED);
        Shipment saved = shipmentRepository.save(s);
        appendHistory(saved, companyId, previous, ShipmentStatus.FORWARDED,
                "Forwarded to " + r.providerCode() + (r.awb() == null ? "" : ", AWB " + r.awb()));
        auditService.record(AuditAction.SHIPMENT_FORWARDED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "provider", r.providerCode(),
                        "awb", String.valueOf(r.awb()), "cost", String.valueOf(r.cost())));
        log.info("Shipment {} forwarded to {} (AWB {}) by {}", saved.getShipmentNumber(), r.providerCode(), r.awb(), currentActor());
        return saved;
    }

    @Override
    @Transactional
    public Shipment abandonForward(UUID id, boolean unknown, String note, String orderRef) {
        UUID companyId = requireCompany();
        Shipment s = shipmentRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        String provider = s.getForwardProvider();
        if (unknown) {
            s.setForwardState("UNKNOWN");
            if (orderRef != null && !orderRef.isBlank()) {
                s.setForwardOrderRef(orderRef.trim());
            }
            s.setForwardNote(note == null ? null : note.substring(0, Math.min(note.length(), 255)));
        } else {
            s.setForwardProvider(null);
            s.setForwardService(null);
            s.setForwardState(null);
            s.setForwardNote(null);
        }
        Shipment saved = shipmentRepository.save(s);
        auditService.record(AuditAction.SHIPMENT_FORWARD_FAILED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "provider", String.valueOf(provider),
                        "outcome", unknown ? "UNKNOWN" : "REFUSED", "reason", String.valueOf(note)));
        return saved;
    }

    @Override
    @Transactional
    public Shipment clearUnconfirmedForward(UUID id, String reason) {
        UUID companyId = requireCompany();
        Shipment s = shipmentRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        if (!"UNKNOWN".equals(s.getForwardState())) {
            throw new BusinessRuleException("This shipment has no unconfirmed forward to clear.");
        }
        String provider = s.getForwardProvider();
        s.setForwardProvider(null);
        s.setForwardService(null);
        s.setForwardState(null);
        s.setForwardOrderRef(null);
        s.setForwardNote(null);
        Shipment saved = shipmentRepository.save(s);
        auditService.record(AuditAction.SHIPMENT_FORWARD_FAILED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "provider", String.valueOf(provider),
                        "outcome", "CLEARED", "reason", String.valueOf(reason)));
        return saved;
    }

    // ------------------------------------------------------------------- portal booking

    /** The counter behind a business customer's own shipment-number series (V224); optional so older wiring keeps working. */
    private com.courier.modules.shipment.domain.CustomerShipmentSequenceRepository customerShipmentSequences;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCustomerShipmentSequences(com.courier.modules.shipment.domain.CustomerShipmentSequenceRepository repository) {
        this.customerShipmentSequences = repository;
    }

    @Override
    @Transactional
    public String nextCustomerShipmentNumber(UUID companyId, UUID customerId, String customerCode) {
        if (customerShipmentSequences == null || customerId == null || customerCode == null || customerCode.isBlank()) {
            return null;
        }
        String code = customerCode.trim().toUpperCase(java.util.Locale.ROOT);
        if (code.length() + 1 > SHIPMENT_NUMBER_MAX) {
            log.warn("Customer code {} is too long for its own shipment-number series; the monthly number is used", code);
            return null;
        }
        byte[] id = TimeOrderedUuid.toBytes(customerId);
        // A number typed earlier by hand can collide with the series: skip it, as many times as needed (bounded).
        for (int i = 0; i < 1000; i++) {
            customerShipmentSequences.advance(id);
            String candidate = code + customerShipmentSequences.nextValue();
            if (candidate.length() > SHIPMENT_NUMBER_MAX) {
                throw new BusinessRuleException("The shipment-number series of customer " + code + " has grown past "
                        + SHIPMENT_NUMBER_MAX + " characters.");
            }
            if (!shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, candidate)) {
                return candidate;
            }
        }
        throw new BusinessRuleException("No free shipment number is left in the series of customer " + code + ".");
    }

    // A customer's own shipment number is the customer code followed by a plain counter, no padding (owner, 2026-12-08):
    // OCCPL0013 -> OCCPL00131, OCCPL00132, OCCPL00133 ... OCCPL001310. Numbers issued before as code + 4 digits (OCCPL00130001)
    // keep their number; the counter carries on.
    /** The shipments.shipment_number column. */
    private static final int SHIPMENT_NUMBER_MAX = 30;

    @Override
    @Transactional(readOnly = true)
    public boolean isShipmentNumberInUse(UUID companyId, String shipmentNumber) {
        return shipmentNumber != null && !shipmentNumber.isBlank()
                && shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, shipmentNumber.trim());
    }

    @Override
    @Transactional(readOnly = true)
    public UUID portalPackageTypeId(UUID companyId, boolean document) {
        return portalPackageType(companyId, document).map(PackageType::getId).orElse(null);
    }

    private java.util.Optional<PackageType> portalPackageType(UUID companyId, boolean document) {
        return bookingPackageType(packageTypeRepository.findAll().stream()
                .filter(p -> companyId.equals(p.getCompanyId()) && p.isActive()).toList(), document);
    }

    @Override
    @Transactional
    public Shipment createFromPortalBooking(com.courier.modules.shipment.application.command.PortalShipmentCommand c) {
        UUID companyId = requireCompany();
        var branch = branchLookup.findBranch(c.bookingBranchId(), companyId).filter(b -> b.active())
                .orElseThrow(() -> new BusinessRuleException("The booking branch is not available."));
        PaymentMode paymentMode = portalPaymentMode(companyId, c.paymentKind());
        ServiceType serviceType = portalServiceType(companyId, c.serviceCode());
        com.courier.modules.master.domain.PackageType packageType = portalPackageType(companyId, c.document())
                .orElseThrow(() -> new BusinessRuleException("No active package type is set up."));

        // One item row as a staff booking makes it: the customer's Package Description (the bulk sheet's column, or the booking's
        // contents) as its name, every package as its quantity, the parcel's total weight and per-package size.
        String description = c.contents() == null || c.contents().isBlank() ? "Package" : c.contents().trim();
        List<ShipmentItem> items = buildItems(List.of(new ShipmentItemCommand(
                        description.length() > 150 ? description.substring(0, 150) : description, Math.max(1, c.numberOfPackages()),
                        c.actualWeight(), c.length(), c.breadth(), c.height(), c.declaredValue(), false, false)),
                c.actualWeight(), c.length(), c.breadth(), c.height());
        WeightSummary weight = withMinimum(summariseWeight(items, serviceType.getVolumetricDivisor(), c.document()),
                c.businessCustomerId(), serviceType.getId(), packageType.getId(), c.document());
        LocalDate bookingDate = LocalDate.now(INDIA);

        String ownNumber = c.shipmentNumber() == null || c.shipmentNumber().isBlank() ? null : c.shipmentNumber().trim();
        if (ownNumber != null && shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, ownNumber)) {
            throw new BusinessRuleException("Shipment number '%s' is already in use.".formatted(ownNumber));
        }
        Shipment shipment = Shipment.builder()
                .shipmentNumber(ownNumber != null ? ownNumber : nextShipmentNumber(companyId))
                .trackingNumber(nextTrackingNumber(companyId))
                .bookingDate(bookingDate)
                .bookingBranchId(c.bookingBranchId())
                .flowType(FlowType.STANDARD)
                .fromCity(c.fromCity())
                .toCity(c.toCity())
                .currentLocationId(c.bookingBranchId())
                .pickupPincode(c.pickupPincode())
                .deliveryPincode(c.deliveryPincode())
                .businessCustomerId(c.businessCustomerId())
                .senderName(c.senderName()).senderAddress(c.senderAddress()).senderContact(c.senderContact())
                .receiverName(c.receiverName()).receiverAddress(c.receiverAddress()).receiverContact(c.receiverContact())
                .serviceTypeId(serviceType.getId())
                .packageTypeId(packageType.getId())
                .paymentModeId(paymentMode.getId())
                .shipmentType(c.document() ? ShipmentType.DOCUMENT : ShipmentType.NON_DOCUMENT)
                .expectedDeliveryDate(expectedDeliveryDate(bookingDate, serviceType, c.deliveryPincode(),
                        packageType.getId()))
                .actualWeight(weight.actualWeight())
                .volumetricWeight(weight.volumetricWeight())
                .chargeableWeight(c.chargeableWeight() == null ? weight.chargeableWeight() : c.chargeableWeight())
                // The agreed quote already has the customer's minimum in it; kept only when that is what was charged.
                .minWeightApplied(c.chargeableWeight() == null || c.chargeableWeight().compareTo(weight.chargeableWeight()) == 0
                        ? weight.minWeightApplied() : null)
                .declaredValue(c.declaredValue())
                .codAmount(c.codAmount() != null && c.codAmount().signum() > 0 ? c.codAmount() : null)
                .returnPickup(c.returnPickup())
                .ucode(c.ucode() == null || c.ucode().isBlank() ? null : c.ucode().trim())
                .installationRequired(c.installationRequired())
                .numberOfPackages(Math.max(1, c.numberOfPackages()))
                .status(ShipmentStatus.BOOKED)
                .remarks(("Customer portal booking " + c.reference() + (c.contents() == null ? "" : ". Contents: " + c.contents())))
                .deliveryType(DeliveryType.DOOR)
                .bookedVia(com.courier.modules.shipment.domain.BookedVia.PORTAL)
                .build();
        // Another courier may quote on grams: a parcel is kept at the next full kg, as every booking is.
        shipment.setChargeableWeight(ChargeableWeightCalculator.charged(shipment.getChargeableWeight(), c.document()));
        shipment.applyInvariants();
        Shipment saved = shipmentRepository.save(shipment);
        persistItems(saved, companyId, items);

        BigDecimal zero = BigDecimal.ZERO;
        BigDecimal known = nz(c.freight()).add(nz(c.fuel())).add(nz(c.handling())).add(nz(c.oda())).add(nz(c.insurance()))
                .add(nz(c.gst())).add(nz(c.other()));
        ShipmentCharge charge = ShipmentCharge.builder().build();
        charge.setCompanyId(companyId);
        charge.setShipmentId(saved.getId());
        charge.setFreight(nz(c.freight()));
        charge.setFuelCharge(nz(c.fuel()));
        charge.setHandlingCharge(nz(c.handling()));
        charge.setOdaCharge(nz(c.oda()));
        charge.setInsuranceCharge(nz(c.insurance()));
        charge.setGstAmount(nz(c.gst()));
        charge.setOtherCharges(nz(c.other()));
        charge.setRoundOff(c.total().subtract(known));
        charge.setNetAmount(c.total());
        // The booking branch earns the same commission as on a counter booking (its own percentages), credited at the same
        // moment (in-scan at destination, or delivery for COD / To Pay) and only when the branch has instant commission on.
        applyPortalCommission(charge, branchLookup.findCommissionRates(branch.branchId(), companyId).orElse(null));
        chargeRepository.save(charge);

        appendHistory(saved, companyId, null, ShipmentStatus.BOOKED, c.returnPickup()
                ? "Return pickup booked from the customer portal; collect from the buyer" : "Booked from the customer portal; awaiting pickup");
        auditService.record(AuditAction.SHIPMENT_BOOKED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "trackingNumber", saved.getTrackingNumber(),
                        "netAmount", c.total().toPlainString(), "source", "CUSTOMER_PORTAL"));
        log.info("Shipment {} issued for portal booking {} at branch {}", saved.getShipmentNumber(), c.reference(), branch.branchCode());
        // Booked only: the branch wallet is not debited (the customer paid the quote), so no PrepaidBookingConfirmed.
        eventPublisher.publishEvent(new ShipmentEvent.Booked(saved.getId(), companyId, Instant.now()));
        return saved;
    }

    private static final java.util.regex.Pattern GENERAL_PARCEL =
            java.util.regex.Pattern.compile("non[\\s_-]?doc|parcel", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern DOCUMENT =
            java.util.regex.Pattern.compile("^\\s*doc", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * The package type a booking made without one (customer portal, international) is filed under: for a parcel the general
     * "Non Document" / "Parcel" type (by code or name, as the counter booking picks it), not the first non-document type by code —
     * that was "LAPTOP" for ordinary parcels (QA IS009); for documents the "Document" type. When nothing matches, the old order:
     * non-document types first (document types first for documents), then by code.
     */
    static java.util.Optional<PackageType> bookingPackageType(List<PackageType> active, boolean document) {
        java.util.Comparator<PackageType> byCode = java.util.Comparator.comparing(p -> p.getCode() == null ? "" : p.getCode());
        java.util.function.Predicate<PackageType> named = document
                ? p -> p.isDocumentType() && (matches(DOCUMENT, p.getCode()) || matches(DOCUMENT, p.getName()))
                        && !matches(GENERAL_PARCEL, p.getCode()) && !matches(GENERAL_PARCEL, p.getName())
                : p -> !p.isDocumentType() && (matches(GENERAL_PARCEL, p.getCode()) || matches(GENERAL_PARCEL, p.getName()));
        java.util.Optional<PackageType> match = active.stream().filter(named).min(byCode);
        if (match.isPresent()) {
            return match;
        }
        java.util.Comparator<PackageType> kindFirst = java.util.Comparator.comparing(p -> p.isDocumentType() != document);
        return active.stream().min(kindFirst.thenComparing(byCode));
    }

    private static boolean matches(java.util.regex.Pattern pattern, String text) {
        return text != null && pattern.matcher(text).find();
    }

    @Override
    @Transactional
    public Shipment createInternational(Shipment shipment, ShipmentCharge charge, List<ShipmentItem> items, boolean credit,
                                        String historyRemarks) {
        UUID companyId = requireCompany();
        String number = shipment.getShipmentNumber();
        if (shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, number)
                || shipmentRepository.existsByCompanyIdAndTrackingNumber(companyId, number)) {
            throw new com.courier.shared.exception.DuplicateResourceException(
                    "Airway number " + number + " is already used by another shipment.");
        }
        PaymentMode paymentMode = portalPaymentMode(companyId, credit ? "CREDIT" : "PAID");
        ServiceType serviceType = portalServiceType(companyId, null);
        shipment.setTrackingNumber(number);
        shipment.setServiceTypeId(serviceType.getId());
        shipment.setPaymentModeId(paymentMode.getId());
        shipment.setPackageTypeId(bookingPackageType(packageTypeRepository.findAll().stream()
                .filter(p -> companyId.equals(p.getCompanyId()) && p.isActive()).toList(),
                shipment.getShipmentType() == ShipmentType.DOCUMENT)
                .map(com.courier.modules.master.domain.PackageType::getId).orElse(null));
        shipment.setCurrentLocationId(shipment.getBookingBranchId());
        shipment.setFlowType(FlowType.STANDARD);
        shipment.setDeliveryType(DeliveryType.DOOR);
        shipment.setBookedVia(com.courier.modules.shipment.domain.BookedVia.INTERNATIONAL);
        shipment.setStatus(ShipmentStatus.BOOKED);
        shipment.applyInvariants();
        Shipment saved = shipmentRepository.save(shipment);
        persistItems(saved, companyId, items);
        charge.setCompanyId(companyId);
        charge.setShipmentId(saved.getId());
        chargeRepository.save(charge);

        appendHistory(saved, companyId, null, ShipmentStatus.BOOKED, historyRemarks);
        auditService.record(AuditAction.SHIPMENT_BOOKED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "trackingNumber", saved.getTrackingNumber(),
                        "netAmount", charge.getNetAmount().toPlainString(), "source", "INTERNATIONAL"));
        log.info("International shipment {} booked at branch {}", saved.getShipmentNumber(), saved.getBookingBranchId());
        eventPublisher.publishEvent(new ShipmentEvent.Booked(saved.getId(), companyId, Instant.now()));
        return saved;
    }

    @Override
    @Transactional
    public Shipment updateInternational(UUID id, Long expectedVersion, Shipment next, ShipmentCharge charge,
                                        List<ShipmentItem> items, boolean credit) {
        UUID companyId = requireCompany();
        Shipment s = loadOrThrow(id, companyId);
        requireOwnBranchIfCreatedRole(s);
        if (!s.isInternational()) {
            throw new ResourceNotFoundException("International shipment", id);
        }
        requireCurrentVersion(s, expectedVersion);
        if (!s.isEditable()) {
            throw new BusinessRuleException("Shipment %s can only be edited while BOOKED.".formatted(s.getShipmentNumber()));
        }
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        BigDecimal previousNet = stored == null ? null : stored.getNetAmount();
        boolean amountChanged = !sameAmount(previousNet, charge.getNetAmount());
        boolean billChanged = !Objects.equals(s.getIntlBillType(), next.getIntlBillType());
        boolean customerChanged = !Objects.equals(s.getBusinessCustomerId(), next.getBusinessCustomerId());
        String invoice = editLookup == null ? null : editLookup.invoiceNumber(companyId, id);
        if (invoice != null && (amountChanged || billChanged || customerChanged)
                && !SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)) {
            throw new BusinessRuleException("On invoice %s: only the company admin can change the customer, the bill type or the amount."
                    .formatted(invoice));
        }
        // An international bill has no payment row of its own (its pay-by says how it was paid). One made by a payment mode
        // change on the Track page holds an amount that this edit would leave behind.
        if ((amountChanged || billChanged || !Objects.equals(s.getIntlPayBy(), next.getIntlPayBy()))
                && shipmentPaymentService.findForEdit(id, companyId).isPresent()) {
            throw new BusinessRuleException("The payment of shipment %s was changed on its Track page, so its amount and payment cannot be changed here."
                    .formatted(s.getShipmentNumber()));
        }

        Map<String, String> before = internationalSnapshot(s, stored);
        List<ShipmentItem> previousItems = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
        before.put("Boxes", internationalBoxes(previousItems));

        if (billChanged) {
            PaymentMode mode = portalPaymentMode(companyId, credit ? "CREDIT" : "PAID");
            if (!mode.getId().equals(s.getPaymentModeId())) {
                s.setPaymentModeChangedFromId(s.getPaymentModeId());
                s.setPaymentModeChangedAt(Instant.now());
                s.setPaymentModeChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
                s.setPaymentModeId(mode.getId());
            }
        }
        if (s.getShipmentType() != next.getShipmentType()) {
            s.setPackageTypeId(bookingPackageType(packageTypeRepository.findAll().stream()
                    .filter(p -> companyId.equals(p.getCompanyId()) && p.isActive()).toList(),
                    next.getShipmentType() == ShipmentType.DOCUMENT)
                    .map(com.courier.modules.master.domain.PackageType::getId).orElse(null));
        }
        s.setBookingDate(next.getBookingDate());
        s.setIntlDirection(next.getIntlDirection());
        s.setIntlBillType(next.getIntlBillType());
        s.setShipmentType(next.getShipmentType());
        s.setIntlCourierId(next.getIntlCourierId());
        s.setIntlCourierName(next.getIntlCourierName());
        s.setIntlForwarder(next.getIntlForwarder());
        s.setForwarderNumber(next.getForwarderNumber());
        s.setRemarks(next.getRemarks());
        s.setBusinessCustomerId(next.getBusinessCustomerId());
        s.setSenderName(next.getSenderName());
        s.setSenderContact(next.getSenderContact());
        s.setSenderAddress(next.getSenderAddress());
        s.setPickupPincode(next.getPickupPincode());
        s.setSenderState(next.getSenderState());
        s.setFromCity(next.getFromCity());
        s.setKycType(next.getKycType());
        s.setKycNumber(next.getKycNumber());
        s.setReceiverName(next.getReceiverName());
        s.setReceiverCompany(next.getReceiverCompany());
        s.setReceiverAddress(next.getReceiverAddress());
        s.setReceiverZipcode(next.getReceiverZipcode());
        s.setDestinationCountryCode(next.getDestinationCountryCode());
        s.setDestinationCountryName(next.getDestinationCountryName());
        s.setToCity(next.getToCity());
        s.setDeliveryPincode(next.getDeliveryPincode());
        s.setReceiverContact(next.getReceiverContact());
        s.setReceiverEmail(next.getReceiverEmail());
        s.setNumberOfPackages(next.getNumberOfPackages());
        s.setActualWeight(next.getActualWeight());
        s.setVolumetricWeight(next.getVolumetricWeight());
        s.setChargeableWeight(next.getChargeableWeight());
        s.setDeclaredValue(next.getDeclaredValue());
        s.setIntlPayBy(next.getIntlPayBy());
        s.setIntlRefNo(next.getIntlRefNo());
        // Always a new version, also when only its charges or boxes change: a second editor must be told their copy is old.
        s.setUpdatedAt(Instant.now());
        s.applyInvariants();
        Shipment saved = shipmentRepository.save(s);

        itemRepository.deleteAllByShipmentIdAndCompanyId(id, companyId);
        persistItems(saved, companyId, items);

        ShipmentCharge target = stored == null ? charge : stored;
        if (stored == null) {
            charge.setCompanyId(companyId);
            charge.setShipmentId(id);
        } else {
            stored.setFreight(charge.getFreight());
            stored.setFuelCharge(charge.getFuelCharge());
            stored.setOtherCharges(charge.getOtherCharges());
            stored.setGstAmount(charge.getGstAmount());
            stored.setNetAmount(charge.getNetAmount());
            stored.setIntlDestinationCharge(charge.getIntlDestinationCharge());
            stored.setIntlEssCharge(charge.getIntlEssCharge());
            stored.setIntlTransportCharge(charge.getIntlTransportCharge());
            stored.setIntlClearanceCharge(charge.getIntlClearanceCharge());
            stored.setIntlOtherCharge(charge.getIntlOtherCharge());
            stored.setIntlFuelPercent(charge.getIntlFuelPercent());
            stored.setIntlCgstAmount(charge.getIntlCgstAmount());
            stored.setIntlSgstAmount(charge.getIntlSgstAmount());
            stored.setIntlIgstAmount(charge.getIntlIgstAmount());
        }
        chargeRepository.save(target);

        Map<String, String> after = internationalSnapshot(saved, target);
        after.put("Boxes", internationalBoxes(items));
        logChanges(companyId, id, before, after, "INTERNATIONAL");
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", saved.getShipmentNumber());
        details.put("changes", editChanges(before, after));
        details.put("source", "INTERNATIONAL");
        details.put("netAmount", target.getNetAmount().toPlainString());
        if (previousNet != null && amountChanged) {
            details.put("previousNetAmount", previousNet.toPlainString());
        }
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id, details);
        log.info("International shipment {} updated in company {} by {}", saved.getShipmentNumber(), companyId, currentActor());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public String internationalInvoiceNumber(UUID id) {
        return editLookup == null ? null : editLookup.invoiceNumber(requireCompany(), id);
    }

    /** {@link #changeSnapshot} with an international booking's own fields; the KYC number only by its last four characters. */
    private static Map<String, String> internationalSnapshot(Shipment s, ShipmentCharge c) {
        Map<String, String> m = changeSnapshot(s, c == null ? null : c.getNetAmount());
        m.put("Export / import", s.getIntlDirection());
        m.put("Bill type", s.getIntlBillType());
        m.put("International courier", s.getIntlCourierName());
        m.put("Forward number", s.getForwarderNumber());
        m.put("Sender city", s.getFromCity());
        m.put("Sender state", s.getSenderState());
        m.put("KYC type", s.getKycType());
        String kyc = s.getKycNumber();
        m.put("KYC number", kyc == null ? null : "…" + kyc.substring(Math.max(0, kyc.length() - 4)));
        m.put("Receiver company", s.getReceiverCompany());
        m.put("Receiver city", s.getToCity());
        m.put("Receiver zip code", s.getReceiverZipcode());
        m.put("Receiver email", s.getReceiverEmail());
        m.put("Paid by", s.getIntlPayBy());
        m.put("Reference number", s.getIntlRefNo());
        if (c != null) {
            m.put("Freight", plain(c.getFreight()));
            m.put("Destination charge", plain(c.getIntlDestinationCharge()));
            m.put("ESS", plain(c.getIntlEssCharge()));
            m.put("Transport charge", plain(c.getIntlTransportCharge()));
            m.put("Clearance charge", plain(c.getIntlClearanceCharge()));
            m.put("Other charge", plain(c.getIntlOtherCharge()));
            m.put("Fuel charge", plain(c.getFuelCharge()));
            m.put("CGST", plain(c.getIntlCgstAmount()));
            m.put("SGST", plain(c.getIntlSgstAmount()));
            m.put("IGST", plain(c.getIntlIgstAmount()));
        }
        return m;
    }

    /** The box rows in words, e.g. {@code 2 box 7 kg; 1 box 1 kg 40x30x20}. */
    private static String internationalBoxes(List<ShipmentItem> items) {
        return items.stream().map(i -> i.getQuantity() + " box " + plain(i.getWeight()) + " kg"
                + (i.getLengthCm() == null ? "" : " " + plain(i.getLengthCm()) + "x" + plain(i.getWidthCm()) + "x" + plain(i.getHeightCm())))
                .collect(java.util.stream.Collectors.joining("; "));
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<String> portalBookingSetupProblem(String paymentKind, String serviceCode) {
        UUID companyId = requireCompany();
        try {
            portalPaymentMode(companyId, paymentKind);
            portalServiceType(companyId, serviceCode);
            boolean packageType = packageTypeRepository.findAll().stream()
                    .anyMatch(p -> companyId.equals(p.getCompanyId()) && p.isActive());
            return packageType ? java.util.Optional.empty() : java.util.Optional.of("No active package type is set up.");
        } catch (BusinessRuleException e) {
            return java.util.Optional.of(e.getMessage());
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** The company's payment mode for a portal booking, found by what it does (not by its code, which the company chose). */
    private PaymentMode portalPaymentMode(UUID companyId, String kind) {
        java.util.function.Predicate<PaymentMode> match = switch (kind == null ? "PAID" : kind) {
            case "TOPAY" -> m -> m.isCollectAtDelivery() && !m.isCashOnDelivery();
            case "COD" -> PaymentMode::isCashOnDelivery;
            case "CREDIT" -> PaymentMode::isRequiresCreditAccount;
            default -> m -> m.isCollectAtBooking() && !m.isCollectAtDelivery() && !m.isCashOnDelivery() && !m.isRequiresCreditAccount();
        };
        return paymentModeRepository.findAll().stream()
                .filter(m -> companyId.equals(m.getCompanyId()) && m.isActive() && match.test(m))
                .min(java.util.Comparator.comparing(m -> m.getCode() == null ? "" : m.getCode()))
                .orElseThrow(() -> new BusinessRuleException("No " + kind + " payment mode is set up for this company."));
    }

    /** The quoted service's type when its code matches ("OCCPL_SURFACE" -> SURFACE), else the company's first active one. */
    private ServiceType portalServiceType(UUID companyId, String serviceCode) {
        List<ServiceType> active = serviceTypeRepository.findAll().stream()
                .filter(t -> companyId.equals(t.getCompanyId()) && t.isActive()).toList();
        String wanted = serviceCode == null ? "" : serviceCode.replaceFirst("^OCCPL_", "");
        return active.stream().filter(t -> t.getCode() != null && t.getCode().equalsIgnoreCase(wanted)).findFirst()
                .or(() -> active.stream().min(java.util.Comparator.comparing(ServiceType::isExpress)
                        .thenComparing(t -> t.getPriority() == null ? 0 : t.getPriority())))
                .orElseThrow(() -> new BusinessRuleException("No active service type is set up."));
    }

    // ------------------------------------------------------------------- update

    @Override
    @Transactional
    @PreAuthorize(WRITERS + BookingDeskAccess.OR_DESK_EDIT)
    public Shipment update(UUID id, UpdateShipmentCommand command) {
        requireDeskOwnBranch(loadOrThrow(id, requireCompany()));
        return update(id, command, false, ShipmentFieldChange.EDIT);
    }

    /**
     * {@code billingEdit}: an edit from a proforma (IS015) by the Company Admin or billing staff, who may then change a
     * booking past BOOKED and on an invoice like the admin (the proforma is worked out again right after).
     */
    private Shipment update(UUID id, UpdateShipmentCommand command, boolean billingEdit, String source) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireCurrentVersion(shipment, command.expectedVersion());
        if (shipment.isInternational()) {
            throw new BusinessRuleException("Shipment %s is an international booking: edit it in OCCPL Operation, International Shipments."
                    .formatted(shipment.getShipmentNumber()));
        }

        boolean admin = billingEdit || SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN);
        // Anyone with edit rights edits a BOOKED shipment; the company admin may correct one at any
        // status short of cancelled (wrong weight, pincode or consignee found after dispatch or delivery).
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("Shipment %s is cancelled and cannot be edited."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (!shipment.isEditable() && !admin) {
            throw new BusinessRuleException("Shipment %s can only be edited while BOOKED."
                    .formatted(shipment.getShipmentNumber()));
        }
        // After booking, the money already moved on the delivery side (TO_PAY, COD) follows the booked
        // payment mode, so only a BOOKED shipment may switch it here.
        if (!shipment.isEditable() && !Objects.equals(command.paymentModeId(), shipment.getPaymentModeId())) {
            throw new BusinessRuleException("The payment mode of shipment %s can only be changed here while it is BOOKED; after that use Change payment mode on its Track page."
                    .formatted(shipment.getShipmentNumber()));
        }

        // Sent by a booking screen opened for editing; null from the edit table and older clients.
        ShipmentEditForm form = command.form();
        ShipmentPayment payment = shipmentPaymentService.findForEdit(id, companyId).orElse(null);
        EwayBillService.EwayBillDetails bill = ewayBillService.detailsForShipment(id).orElse(null);
        ShipmentEditRules.Facts facts = editFacts(shipment, companyId, admin, payment, bill);
        Map<String, String> locks = ShipmentEditRules.locks(shipment, facts);

        String previousNumber = shipment.getShipmentNumber();
        UUID previousBranchId = shipment.getBookingBranchId();
        String number = form == null || blankToNull(form.shipmentNumber()) == null ? previousNumber : form.shipmentNumber().trim();
        UUID branchId = form == null || form.bookingBranchId() == null ? previousBranchId : form.bookingBranchId();
        UUID customerId = form == null ? shipment.getBusinessCustomerId() : form.businessCustomerId();
        boolean numberChanged = !number.equals(previousNumber);
        boolean branchChanged = !branchId.equals(previousBranchId);
        boolean customerChanged = !Objects.equals(customerId, shipment.getBusinessCustomerId());
        requireUnlocked(locks, ShipmentEditRules.NUMBER, "shipment number", numberChanged);
        requireUnlocked(locks, ShipmentEditRules.BRANCH, "booking branch", branchChanged);
        requireUnlocked(locks, ShipmentEditRules.CLIENT, "credit client", customerChanged);
        requireUnlocked(locks, ShipmentEditRules.PAYMENT_MODE, "payment mode",
                !Objects.equals(command.paymentModeId(), shipment.getPaymentModeId()));
        if (numberChanged && shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, number)) {
            throw new BusinessRuleException("Shipment number '%s' is already in use.".formatted(number));
        }
        if (customerChanged && customerId != null) {
            customerService.getById(customerId);   // of this company, and one this user may book for
        }
        if (form != null && form.returnPickup() && customerId == null) {
            throw new BusinessRuleException("A reverse booking needs the business customer it goes back to.");
        }

        ShipmentCharge storedCharge = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        BigDecimal previousNet = storedCharge == null ? null : storedCharge.getNetAmount();
        boolean priceKept = shipment.keepsPrice() && storedCharge != null;
        // Outside a booking screen, charges are an admin-only edit after booking: anyone else's edit keeps every
        // charge input exactly as booked (and the admin's Rate/KG, if any) and only re-derives from
        // the changed weight/route. The admin changes Rate/KG through updateRatePerKg.
        boolean chargesPinned = form == null && !admin;
        if (chargesPinned && storedCharge != null) {
            command = pinCharges(command, storedCharge);
        }

        List<ShipmentItem> previousItems = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
        List<ShipmentItem> items = buildItems(command.items(), command.actualWeight(),
                command.length(), command.width(), command.height());
        WeightSummary weight = summariseWeight(items, command.serviceTypeId(), command.packageTypeId(), companyId, customerId,
                isDocument(command.packageTypeId(), command.shipmentType()));
        if (priceKept && sameParcels(previousItems, items, shipment.getActualWeight(), weight.actualWeight())) {
            weight = new WeightSummary(shipment.getActualWeight(), shipment.getVolumetricWeight(), shipment.getChargeableWeight(),
                    shipment.getMinWeightApplied());
        } else if (!shipment.isForPartnerCarrier()) {
            weight = withMinimum(weight, customerId, command.serviceTypeId(), command.packageTypeId(),
                    isDocument(command.packageTypeId(), command.shipmentType()));
        }
        // An old-software import has its charged weight from the old file, often without box sizes to check it by: what the
        // edit page shows is what is saved, never below the parcels' own weight.
        if (priceKept && shipment.getLegacyOrderId() != null && form != null && form.chargeableWeight() != null
                && !sameAmount(form.chargeableWeight(), weight.chargeableWeight())) {
            boolean document = isDocument(command.packageTypeId(), command.shipmentType());
            BigDecimal own = ChargeableWeightCalculator.calculate(weight.actualWeight(), weight.volumetricWeight());
            weight = new WeightSummary(weight.actualWeight(), weight.volumetricWeight(), ChargeableWeightCalculator.charged(
                    com.courier.modules.pricing.domain.WeightCalculator.normalise(form.chargeableWeight()).max(own), document), null);
        }
        requireWithinPackageTypeCeiling(command.packageTypeId(), weight.actualWeight());
        if (shipment.isForPartnerCarrier()) {
            requireSameForCarrier(shipment, command, previousItems, items, weight);
        }

        LocalDate bookingDate = command.bookingDate() == null ? shipment.getBookingDate() : command.bookingDate();

        // Same gate as create() — an edit that raises invoiceValue past the threshold
        // must not leave the shipment BOOKED without at least the data to attempt one. An
        // unchanged value keeps what was decided at booking, and a bill on file is enough.
        EwayBillDataCommand ewayBillData = form != null && facts.ewayBillIssued() ? null : command.ewayBill();
        boolean invoiceChanged = !sameAmount(command.invoiceValue(), shipment.getInvoiceValue());
        boolean ewayBillRequired = invoiceChanged ? ewayBillService.isRequired(command.invoiceValue()) : shipment.isEwayBillRequired();
        if (ewayBillData != null || invoiceChanged && bill == null) {
            ewayBillService.requireBookingData(command.invoiceValue(), ewayBillData);
        }

        PaymentMode updatedMode = paymentModeService.getById(command.paymentModeId());
        boolean modeChanged = !Objects.equals(command.paymentModeId(), shipment.getPaymentModeId());
        PaymentMode previousMode = modeChanged ? paymentModeService.getById(shipment.getPaymentModeId()) : updatedMode;
        BigDecimal codAmount = codAmountFor(updatedMode, customerId, form == null ? shipment.getCodAmount() : form.codAmount());
        requireUnlocked(locks, ShipmentEditRules.COD_AMOUNT, "COD amount",
                form != null && !sameAmount(codAmount, codAmountFor(previousMode, shipment.getBusinessCustomerId(), shipment.getCodAmount())));
        // Only a changed amount, so that an old slip does not block correcting the rest of the shipment.
        if (!sameAmount(codAmount, shipment.getCodAmount())) {
            com.courier.modules.shipment.domain.CollectionAmount.requireReasonable(codAmount, command.receiverContact(), command.senderContact());
        }
        if (form != null && !priceKept && updatedMode.isCashOnDelivery() && codAmount == null) {
            throw new BusinessRuleException("Enter the COD collection amount: what the rider collects from the consignee.");
        }
        // Free of cost: 0 whatever is typed. One that is already billed with an amount keeps it, so its address can still be corrected.
        boolean free = updatedMode.isFreeOfCost()
                && (modeChanged || !locks.containsKey(ShipmentEditRules.AMOUNT) || nz(previousNet).signum() == 0);
        boolean credit = customerBooking(customerId);
        // Priced again as a document: without FOV and ODA, whatever it was booked with. A kept price keeps them.
        boolean document = !priceKept && isDocument(command.packageTypeId(), command.shipmentType());
        BigDecimal odaTyped = document ? BigDecimal.ZERO : command.odaCharge();
        boolean insuranceApplicable = !document && (Boolean.TRUE.equals(command.insuranceApplicable())
                || credit && !priceKept && bookingChargeService.hasCustomerFov(customerId, command.serviceTypeId(), command.packageTypeId()));
        DeliveryType deliveryType = command.deliveryType() == null ? DeliveryType.DOOR : command.deliveryType();
        com.courier.modules.company.domain.Branch bookingBranch = branchService.getById(branchId);

        List<com.courier.modules.crossing.domain.CrossingDetail> previousRoute = form == null ? List.of() : crossingService.routeOf(id);
        List<UUID> crossingBranchIds = form == null || form.crossing() == null ? null
                : !form.crossing() ? List.of() : form.crossingBranchIds() == null ? List.of() : form.crossingBranchIds();
        if (form != null && Boolean.TRUE.equals(form.crossing()) && crossingBranchIds.isEmpty()) {
            throw new BusinessRuleException(
                    "Pick at least one branch this shipment is crossing through, or turn Crossing off.");
        }
        boolean routeChanged = crossingBranchIds != null && !(crossingBranchIds.equals(previousRoute.stream()
                .map(com.courier.modules.crossing.domain.CrossingDetail::getBranchId).toList())
                && (crossingBranchIds.isEmpty() || sameAmount(form.crossingCharge(), previousRoute.get(0).getCharge())));
        requireUnlocked(locks, ShipmentEditRules.CROSSING, "crossing route", routeChanged);
        List<UUID> routeAfter = crossingBranchIds != null ? crossingBranchIds
                : previousRoute.stream().map(com.courier.modules.crossing.domain.CrossingDetail::getBranchId).toList();
        if ((routeChanged || branchChanged) && routeAfter.contains(branchId)) {
            throw new BusinessRuleException("A shipment cannot cross through its own booking branch. Pick another crossing branch.");
        }

        boolean msrtc = shipment.getFlowType() == FlowType.MSRTC;
        UUID deliveryBranchId = msrtc && form != null && form.deliveryBranchId() != null
                ? form.deliveryBranchId() : shipment.getDeliveryBranchId();
        boolean deliveryBranchChanged = !Objects.equals(deliveryBranchId, shipment.getDeliveryBranchId());
        requireUnlocked(locks, ShipmentEditRules.DELIVERY_BRANCH, "delivery branch", deliveryBranchChanged);
        if (msrtc && (deliveryBranchChanged || branchChanged || routeChanged)) {
            requireMsrtcDeliveryBranch(companyId, branchId, deliveryBranchId, crossingBranchIds != null && !crossingBranchIds.isEmpty());
        }

        // ---- the price, as at booking; none when the shipment keeps the price it was booked at
        List<com.courier.modules.charge.application.BookingChargeService.Line> previousLines = bookingChargeService.linesFor(id);
        Map<String, String> beforeMoney = moneySnapshot(storedCharge, previousLines, payment, previousRoute, previousItems);
        beforeMoney.put("E-Way Bill details", ewayBillText(bill == null ? null : bill.data()));
        FreightCalculationResult freightCalc = null;
        PricingResult priced = null;
        Extras extras = null;
        boolean ratePending = false;
        if (!priceKept) {
            freightCalc = freightCalculationService.calculate(
                    branchId, command.deliveryPincode(), command.destinationAreaId(),
                    weight.chargeableWeight(), customerId, command.declaredValue(),
                    new FreightCalculationService.TariffInput(command.serviceTypeId(), command.packageTypeId(),
                            totalQuantity(items), bookingDate, command.pickupPincode(),
                            form == null ? shipment.isReturnPickup() : form.returnPickup()));
            if (freightCalc.ratePending() && !free) {
                // No rate: a Rate/KG an admin already set on it stays its price; otherwise only a booking that is itself
                // still waiting for its rate may be saved. A priced booking never loses its price.
                ratePending = storedCharge == null || command.ratePerKgOverride() == null
                        || !sameAmount(command.ratePerKgOverride(), storedCharge.getRatePerKgOverride());
                if (ratePending && !shipment.isRatePending()) {
                    throw new RateNotFoundException(freightCalc.ratePendingReason());
                }
                if (ratePending) {
                    requireMayStayUnpriced(freightCalc, updatedMode, shipment.getBookedVia(), command.ratePerKgOverride(),
                            form == null || storedCharge != null && sameAmount(form.finalAmount(), storedCharge.getNetAmount())
                                    ? null : form.finalAmount());
                }
            }
            if (!chargesPinned && !free) {
                // A rate already agreed on this shipment may stay although the rate card has gone up since.
                if (storedCharge == null || !sameAmount(command.ratePerKgOverride(), storedCharge.getRatePerKgOverride())) {
                    requireRateNotDecreased(command.ratePerKgOverride(), freightCalc);
                }
                requireCustomerExtraCharges(command.otherCharges(), freightCalc);
            }

            // No delivery branch to resolve any more — pricing runs with none, same as
            // create(). The shipment's deliveryBranchId stays whatever it already was.
            priced = priceIt(customerId, branchId, null,
                    command.pickupPincode(), command.deliveryPincode(), command.serviceTypeId(),
                    command.packageTypeId(), command.paymentModeId(), weight.chargeableWeight(),
                    command.declaredValue(), bookingDate, command.freightFactorOverride(),
                    weight.actualWeight(), totalQuantity(items));

            BigDecimal value = fovValue(command.invoiceValue(), command.declaredValue());
            extras = form != null
                    ? extras(customerId, command.serviceTypeId(), command.packageTypeId(), command.otherCharges(), credit
                                    ? bookingChargeService.withCustomerCharges(customerId, command.serviceTypeId(), command.packageTypeId(),
                                            pickedOnEdit(form, previousLines, codAmount), codAmount, form.returnPickup())
                                    : pickedOnEdit(form, previousLines, codAmount),
                            previousLines, freightCalc, command.ratePerKgOverride(), odaTyped, weight.chargeableWeight(),
                            totalQuantity(items), codAmount, insuranceApplicable, value, document ? BigDecimal.ZERO : null, null)
                    // Without the form, the Charges Master lines and the fuel ride unchanged inside Other Charges.
                    : new Extras(nz(command.otherCharges()), codChargeOnEdit(id, customerId, codAmount),
                            document ? BigDecimal.ZERO : fovFor(customerId, command.serviceTypeId(), command.packageTypeId(), value), null);
        }

        ServiceType serviceType = serviceTypeService.getById(command.serviceTypeId());
        // Before any setter below: the delivery-time lookup reads the platform's pincode master under the
        // platform company, and a query there would first flush this (by then changed) shipment under that
        // company — which the company-isolation listener refuses ("Cross-company update blocked for Shipment").
        LocalDate outscan = outscanDate(id, companyId);
        LocalDate expectedDelivery = shipment.isForPartnerCarrier() ? shipment.getExpectedDeliveryDate()
                : expectedDeliveryDate(outscan != null ? outscan : bookingDate, serviceType,
                command.deliveryPincode(), command.packageTypeId());
        String toCity = priceKept ? cityOnKeptPrice(shipment, command) : freightCalc.destinationCityName();
        boolean wasPaid = previousMode.isCollectAtBooking() || counterCod(shipment, storedCharge);
        Map<String, String> before = editSnapshot(shipment);
        Map<String, String> beforeAll = changeSnapshot(shipment, previousNet);
        beforeAll.putAll(beforeMoney);

        shipment.setToCity(toCity);
        shipment.setPickupPincode(command.pickupPincode());
        shipment.setDeliveryPincode(command.deliveryPincode());
        shipment.setDestinationAreaId(command.destinationAreaId());
        shipment.setBusinessCustomerId(customerId);
        shipment.setSenderName(command.senderName());
        shipment.setSenderAddress(command.senderAddress());
        shipment.setSenderContact(command.senderContact());
        shipment.setReceiverName(command.receiverName());
        shipment.setReceiverAddress(command.receiverAddress());
        shipment.setReceiverContact(command.receiverContact());
        shipment.setServiceTypeId(command.serviceTypeId());
        shipment.setPackageTypeId(command.packageTypeId());
        shipment.setPaymentModeId(command.paymentModeId());
        shipment.setShipmentType(command.shipmentType());
        shipment.setBookingDate(bookingDate);
        shipment.setExpectedDeliveryDate(expectedDelivery);
        shipment.setActualWeight(weight.actualWeight());
        shipment.setVolumetricWeight(weight.volumetricWeight());
        shipment.setChargeableWeight(weight.chargeableWeight());
        shipment.setMinWeightApplied(weight.minWeightApplied());
        shipment.setDeclaredValue(command.declaredValue());
        shipment.setNumberOfPackages(command.numberOfPackages() == null ? 1 : command.numberOfPackages());
        shipment.setRemarks(command.remarks());
        shipment.setInvoiceValue(command.invoiceValue());
        shipment.setEwayBillRequired(ewayBillRequired);
        shipment.setAppointmentDelivery(Boolean.TRUE.equals(command.appointmentDelivery()));
        shipment.setAppointmentDate(command.appointmentDate());
        shipment.setAppointmentTimeSlot(command.appointmentTimeSlot());
        shipment.setInsuranceApplicable(insuranceApplicable);
        shipment.setDeliveryType(deliveryType);
        if (!priceKept) {
            // Priced again: marked by what priced it now. A kept price keeps its mark.
            shipment.setDefaultRate(freightCalc.defaultRate());
            shipment.setRatePending(ratePending);
        }
        if (form != null) {
            shipment.setUcode(blankToNull(form.ucode()));
            shipment.setReturnPickup(form.returnPickup());
        }
        if (form != null || modeChanged) {
            shipment.setCodAmount(codAmount);
        }
        if (modeChanged) {
            shipment.setPaymentModeChangedFromId(previousMode.getId());
            shipment.setPaymentModeChangedAt(Instant.now());
            shipment.setPaymentModeChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
        }
        if (branchChanged) {
            shipment.setFromCity(bookingBranch.getCity());
            shipment.setCurrentLocationId(branchId);
        }
        if (deliveryBranchChanged) {
            shipment.setDeliveryBranchId(deliveryBranchId);
            shipment.setNextLocationId(deliveryBranchId);
        }
        if (routeChanged && !msrtc) {
            shipment.setNextLocationId(crossingBranchIds.isEmpty() ? null : crossingBranchIds.get(0));
        }
        // Always a new version, also when only its charges, parcels or number change: those are in other rows (or
        // columns Hibernate does not update), and a second editor must still be told their copy is old.
        shipment.setUpdatedAt(Instant.now());
        shipment.applyInvariants();
        Shipment saved = shipmentRepository.save(shipment);
        if (numberChanged || branchChanged) {
            byte[] key = TimeOrderedUuid.toBytes(saved.getId());
            shipmentRepository.correctNumberAndBranch(key, number, TimeOrderedUuid.toBytes(branchId));
            if (numberChanged) {
                shipmentRepository.renameOnPickupRequests(key, number);
            }
            saved.setShipmentNumber(number);
            saved.setBookingBranchId(branchId);
        }
        if (routeChanged) {
            crossingService.replaceLegs(saved.getId(), crossingBranchIds, form.crossingCharge());
        }

        if (ewayBillRequired && ewayBillData != null) {   // nothing to raise without its data (an edit from a proforma)
            ewayBillService.generatePartAForShipment(saved.getId(), ewayBillData,
                    ewayBillContext(command.senderName(), command.senderAddress(), command.pickupPincode(),
                            command.receiverName(), command.receiverAddress(), command.deliveryPincode(), items));
        } else if (ewayBillData != null) {
            ewayBillService.upsertForShipment(saved.getId(), ewayBillData);
        }

        itemRepository.deleteAllByShipmentIdAndCompanyId(saved.getId(), companyId);
        persistItems(saved, companyId, items);

        ShipmentCharge newCharge;
        List<com.courier.modules.charge.application.BookingChargeService.Line> newLines = previousLines;
        if (priceKept) {
            newCharge = storedCharge;
            if (free) {
                freeOfCost(storedCharge);
                chargeRepository.save(storedCharge);
                newLines = List.of();
                bookingChargeService.replace(saved.getId(), newLines);
            } else {
                changeKeptPrice(storedCharge, form, locks, shipment.getBusinessCustomerId());
            }
        } else {
            TypedAmount typed = TypedAmount.of(storedCharge);
            requireUnlocked(locks, ShipmentEditRules.AMOUNT, "freight", !free && form != null && form.freightAmount() != null
                    && storedCharge != null && !sameAmount(form.freightAmount(), storedCharge.getFreight()));
            BigDecimal appointmentDeliveryCharge = command.appointmentDeliveryCharge() == null
                    ? BigDecimal.ZERO : command.appointmentDeliveryCharge();
            BigDecimal doorDeliveryCharge = deliveryType == DeliveryType.DOOR && command.doorDeliveryCharge() != null
                    ? command.doorDeliveryCharge() : BigDecimal.ZERO;
            newCharge = replaceCharges(saved, companyId, priced, extras.otherCharges(), odaTyped, bookingBranch,
                    freightCalc, command.ratePerKgOverride(), appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge,
                    toPayChargeFor(updatedMode), extras.codCharge(), extras.fovAmount());
            if (free) {
                freeOfCost(newCharge);   // on the managed row: written with the transaction
            } else {
                applyTypedAmount(newCharge, typed, form, bookingBranch, bookingGstPercentage(customerId));   // on the managed row too
            }
            if (free || extras.lines() != null) {
                newLines = free ? List.of() : extras.lines();
                bookingChargeService.replace(saved.getId(), newLines);
            }
        }
        BigDecimal newNet = newCharge.getNetAmount();
        requireUnlocked(locks, ShipmentEditRules.AMOUNT, "amount", !sameAmount(previousNet, newNet));

        // ---- the money that moved at booking. A kept price was never settled here (portal, old software).
        String wallet = null;
        ShipmentPayment.Method method = payment == null ? null : payment.getMethod();
        if (!priceKept) {
            boolean paid = updatedMode.isCollectAtBooking() || counterCod(saved, newCharge);
            ShipmentPayment.Method previousMethod = !wasPaid ? null : payment == null ? ShipmentPayment.Method.CASH : payment.getMethod();
            method = !paid ? null : form != null && form.paymentMethod() != null ? form.paymentMethod()
                    : previousMethod == null ? ShipmentPayment.Method.CASH : previousMethod;
            requireUnlocked(locks, ShipmentEditRules.PAYMENT_METHOD, "way it was paid", payment != null && paid && method != previousMethod);
            if (!paid && facts.razorpayPaid()) {
                throw new BusinessRuleException("Shipment %s is already paid by Razorpay, so it cannot be billed another way."
                        .formatted(number));
            }
            if (method == ShipmentPayment.Method.RAZORPAY && previousMethod != method) {
                shipmentPaymentService.requireRazorpayReady(companyId);
            }
            // QR/UPI paid into a company admin's account (V235) never touched the wallet, like Razorpay.
            boolean adminUpi = payment != null && payment.getReceivedByUserId() != null;
            wallet = settleEditOnWallet(number,
                    new WalletCharge(wasPaid && previousMethod != ShipmentPayment.Method.RAZORPAY && !adminUpi,
                            previousNet, previousNumber, previousBranchId),
                    new WalletCharge(paid && method != ShipmentPayment.Method.RAZORPAY
                            && !(adminUpi && method == ShipmentPayment.Method.UPI_QR), newNet, number, branchId));
            String reference = form != null ? form.paymentReference() : payment == null ? null : payment.getReference();
            if (payment != null) {
                shipmentPaymentService.applyEdit(saved, payment, method, reference, newNet);
            } else if (paid && (!wasPaid || method != previousMethod)) {
                shipmentPaymentService.recordAtBooking(saved, method, reference, newNet);
            }
        }

        log.info("Shipment {} ({}) updated in company {} by {}", saved.getShipmentNumber(),
                saved.getId(), companyId, currentActor());
        String changes = editChanges(before, editSnapshot(saved));
        Map<String, String> afterAll = changeSnapshot(saved, newNet);
        afterAll.putAll(moneySnapshot(newCharge, newLines, method,
                routeAfter, routeChanged ? form.crossingCharge() : previousRoute.isEmpty() ? null : previousRoute.get(0).getCharge(), items));
        afterAll.put("E-Way Bill details", ewayBillText(ewayBillData != null ? ewayBillData : bill == null ? null : bill.data()));
        logChanges(companyId, saved.getId(), beforeAll, afterAll, source);
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", saved.getShipmentNumber());
        details.put("changes", changes);
        if (billingEdit) {
            details.put("source", "proforma");
        }
        details.put("netAmount", String.valueOf(newNet == null ? null : newNet.toPlainString()));
        if (previousNet != null && !sameAmount(previousNet, newNet)) {
            details.put("previousNetAmount", previousNet.toPlainString());
        }
        if (newCharge.getFinalAmountReason() != null) {
            details.put("finalAmountReason", newCharge.getFinalAmountReason());
        }
        if (wallet != null) {
            details.put("wallet", wallet);
        }
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, saved.getId(), details);

        return saved;
    }

    // ------------------------------------------------------------- edit from a proforma (QA IS015)

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "') or hasAuthority('CUSTOMER_BILLING_UPDATE')")
    public Shipment editFromInvoice(UUID id, String invoiceNumber, InvoiceBookingEdit edit) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        if (edit == null) {
            throw new BusinessRuleException("Nothing to change.");
        }
        String number = shipment.getShipmentNumber();
        String consignee = blankToNull(edit.consignee());
        if (consignee != null && consignee.length() > 255) {
            throw new BusinessRuleException("The consignee name can be at most 255 characters.");
        }
        String pincode = blankToNull(edit.deliveryPincode());
        if (pincode != null && !pincode.matches("\\d{6}")) {
            throw new BusinessRuleException("The destination pincode must be 6 digits.");
        }
        if (edit.weight() != null && edit.weight().signum() <= 0) {
            throw new BusinessRuleException("The weight must be above 0.");
        }
        if (edit.pieces() != null && edit.pieces() < 1) {
            throw new BusinessRuleException("The number of pieces must be at least 1.");
        }
        boolean nameChanged = consignee != null && !consignee.equals(shipment.getReceiverName());
        boolean pincodeChanged = pincode != null && !pincode.equals(shipment.getDeliveryPincode());
        boolean weightChanged = edit.weight() != null && !sameAmount(edit.weight(), shipment.getActualWeight());
        boolean piecesChanged = edit.pieces() != null && !edit.pieces().equals(shipment.getNumberOfPackages());

        if (nameChanged || pincodeChanged || weightChanged || piecesChanged) {
            ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
            List<ShipmentItem> parcels = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
            if (weightChanged && parcels.size() > 1) {
                throw new BusinessRuleException(("Shipment %s has %d parcels, each with its own weight: change the weight "
                        + "on the booking's edit screen.").formatted(number, parcels.size()));
            }
            BigDecimal weight = weightChanged ? edit.weight().setScale(3, java.math.RoundingMode.HALF_UP) : shipment.getActualWeight();
            List<ShipmentItemCommand> items = parcels.stream().map(p -> new ShipmentItemCommand(p.getItemName(), p.getQuantity(),
                    weightChanged ? weight : p.getWeight(), p.getLengthCm(), p.getWidthCm(), p.getHeightCm(),
                    p.getDeclaredValue(), p.isFragile(), p.isDangerousGoods())).toList();
            // Everything as booked (charge inputs included, as the edit table keeps them) but what the proforma changed.
            // A new pincode drops the receiver area: the destination is then found from the pincode alone.
            UpdateShipmentCommand command = new UpdateShipmentCommand(shipment.getVersion(), shipment.getPickupPincode(),
                    pincodeChanged ? pincode : shipment.getDeliveryPincode(), shipment.getSenderName(), shipment.getSenderAddress(),
                    shipment.getSenderContact(), nameChanged ? consignee : shipment.getReceiverName(), shipment.getReceiverAddress(),
                    shipment.getReceiverContact(), shipment.getServiceTypeId(), shipment.getPackageTypeId(),
                    shipment.getPaymentModeId(), shipment.getShipmentType(), shipment.getBookingDate(), shipment.getDeclaredValue(),
                    piecesChanged ? edit.pieces() : shipment.getNumberOfPackages(), shipment.getRemarks(),
                    stored == null ? null : stored.getOtherCharges(), stored == null ? null : stored.getOdaCharge(),
                    stored == null ? null : stored.getAppliedFreightFactor(), items, weight, null, null, null,
                    shipment.getInvoiceValue(), null, pincodeChanged ? null : shipment.getDestinationAreaId(),
                    stored == null ? null : stored.getRatePerKgOverride(), shipment.isAppointmentDelivery(),
                    shipment.getAppointmentDate(), shipment.getAppointmentTimeSlot(),
                    stored == null ? null : stored.getAppointmentDeliveryCharge(), shipment.isInsuranceApplicable(),
                    shipment.getDeliveryType(), stored == null ? null : stored.getDoorDeliveryCharge());
            shipment = update(id, command, true, ShipmentFieldChange.INVOICE_EDIT);
        }
        if (edit.charges() != null && edit.charges().any()) {
            applyInvoiceCharges(shipment, companyId, edit.charges(), edit.reason(), invoiceNumber);
        }
        return shipment;
    }

    /**
     * Puts a proforma line's edited charge columns on the booking's charge row. Each column is read as the invoice reads
     * it (fuel and FOV with a zone card's own, Other as what the named charges leave of the taxable value, without the booking's rounding); the
     * difference is added at the company GST % and the net amount rounded again by the company's rule. The result is a
     * typed amount: within the final-amount limits, with the system amount, the reason and the user kept.
     */
    private void applyInvoiceCharges(Shipment shipment, UUID companyId, InvoiceCharges in, String reason, String invoiceNumber) {
        String number = shipment.getShipmentNumber();
        ShipmentCharge c = chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseThrow(() -> new BusinessRuleException("Shipment %s has no charges on file to change.".formatted(number)));
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        if (mode.isCollectAtBooking() || counterCod(shipment, c)) {
            throw new BusinessRuleException(("Shipment %s was paid at booking: change its charges on the booking's edit screen, "
                    + "which settles the payment too.").formatted(number));
        }
        for (BigDecimal v : new BigDecimal[] {in.freight(), in.docket(), in.mathadi(), in.packing(), in.fuel(), in.fov(), in.oda(), in.other()}) {
            if (v != null && v.signum() < 0) {
                throw new BusinessRuleException("A charge cannot be below 0.");
            }
        }
        List<com.courier.modules.charge.application.BookingChargeService.Line> lines = bookingChargeService.linesFor(shipment.getId());
        List<ShipmentItem> parcels = itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
        Map<String, String> before = changeSnapshot(shipment, c.getNetAmount());
        before.putAll(moneySnapshot(c, lines, null, List.of(), null, parcels));
        before.putAll(chargeColumns(c));

        BigDecimal previousNet = nz(c.getNetAmount());
        BigDecimal freight = nz(c.getFreight());
        BigDecimal docket = nz(c.getDocketCharge());
        BigDecimal mathadi = nz(c.getMathadiCharge());
        BigDecimal packing = nz(c.getPackingCharge());
        BigDecimal fuel = nz(c.getFuelCharge()).add(nz(c.getCardFuelCharge()));
        BigDecimal fov = nz(c.getInsuranceCharge()).add(nz(c.getCardFovCharge()));
        BigDecimal oda = nz(c.getOdaCharge());
        BigDecimal other = nz(c.getNetAmount()).subtract(ShipmentCharge.roundingOnly(c.getRoundOff())).subtract(nz(c.getGstAmount()))
                .subtract(freight).subtract(docket).subtract(mathadi).subtract(packing).subtract(fuel).subtract(fov).subtract(oda);
        BigDecimal dFreight = change(in.freight(), freight);
        BigDecimal dDocket = change(in.docket(), docket);
        BigDecimal dMathadi = change(in.mathadi(), mathadi);
        BigDecimal dPacking = change(in.packing(), packing);
        BigDecimal dFuel = change(in.fuel(), fuel);
        BigDecimal dFov = change(in.fov(), fov);
        BigDecimal dOda = change(in.oda(), oda);
        BigDecimal dOther = change(in.other(), other);
        BigDecimal taxableChange = dFreight.add(dDocket).add(dMathadi).add(dPacking).add(dFuel).add(dFov).add(dOda).add(dOther);
        if (java.util.stream.Stream.of(dFreight, dDocket, dMathadi, dPacking, dFuel, dFov, dOda, dOther).allMatch(d -> d.signum() == 0)) {
            return;
        }
        if (mode.isFreeOfCost()) {
            throw new BusinessRuleException("Shipment %s is free of cost (FOC): its charges are 0. Change its payment mode first to charge it."
                    .formatted(number));
        }
        String why = blankToNull(reason);
        if (why == null) {
            throw new BusinessRuleException("Enter the reason for changing the charges.");
        }

        // Freight, fuel, FOV and ODA are the booking's own; a zone card's fuel / FOV leave Other Charges for them.
        BigDecimal otherCharges = nz(c.getOtherCharges());
        if (dFuel.signum() != 0) {
            otherCharges = otherCharges.subtract(nz(c.getCardFuelCharge()));
            c.setCardFuelCharge(null);
            c.setFuelCharge(in.fuel());
        }
        if (dFov.signum() != 0) {
            otherCharges = otherCharges.subtract(nz(c.getCardFovCharge()));
            c.setCardFovCharge(null);
            c.setInsuranceCharge(in.fov());
        }
        if (dFreight.signum() != 0) {
            c.setFreight(in.freight());
        }
        if (dOda.signum() != 0) {
            c.setOdaCharge(in.oda());
        }
        // Docket, mathadi, packing and other ride in Other Charges.
        if (dDocket.signum() != 0) {
            c.setDocketCharge(in.docket());
        }
        if (dMathadi.signum() != 0) {
            c.setMathadiCharge(in.mathadi());
        }
        if (dPacking.signum() != 0) {
            c.setPackingCharge(in.packing());
        }
        otherCharges = otherCharges.add(dDocket).add(dMathadi).add(dPacking).add(dOther);
        if (otherCharges.signum() < 0) {
            throw new BusinessRuleException(("Other can be at least %s on shipment %s: the rest of it is the booking's handling, "
                    + "door delivery, COD and similar charges.").formatted(plainMoney(other.subtract(nz(c.getOtherCharges()))), number));
        }
        c.setOtherCharges(otherCharges);

        BigDecimal gstRate = nz(c.getGstAmount()).signum() == 0 ? BigDecimal.ZERO
                : bookingGstPercentage(shipment.getBusinessCustomerId());
        BigDecimal gstChange = percentOf(taxableChange, gstRate);
        BigDecimal totalBeforeRoundOff = nz(c.getNetAmount()).subtract(nz(c.getRoundOff())).add(taxableChange).add(gstChange);
        BigDecimal net = roundOffRule().apply(totalBeforeRoundOff);
        BigDecimal system = c.getSystemNetAmount() != null ? c.getSystemNetAmount() : c.getNetAmount();
        requireFinalAmountAllowed(net, why, system);
        if (net.signum() <= 0) {
            throw new BusinessRuleException("The charges of shipment %s must add up to more than 0.".formatted(number));
        }
        c.setGstAmount(nz(c.getGstAmount()).add(gstChange));
        c.setRoundOff(net.subtract(totalBeforeRoundOff));
        c.setNetAmount(net);

        com.courier.modules.company.domain.Branch branch = branchService.getById(shipment.getBookingBranchId());
        BigDecimal company = percentOf(nz(c.getFreight()), nz(branch.getCompanyServiceChargePercentage()));
        BigDecimal basic = percentOf(nz(c.getFreight()).subtract(company), nz(branch.getCommissionOnBasicFreight()));
        BigDecimal onOther = percentOf(otherCharges, BigDecimal.valueOf(100).subtract(nz(branch.getCommissionOnOtherCharges())));
        c.setCompanyCommissionOnBasicFreight(company);
        c.setCommissionOnBasicFreight(basic);
        c.setBranchCommissionOnOtherAmount(onOther);
        c.setTotalCommission(basic.add(company).add(onOther));

        String fullReason = (invoiceNumber == null ? "Proforma" : "Proforma " + invoiceNumber) + ": " + why;
        c.setSystemNetAmount(system);
        c.setFinalAmountReason(fullReason.length() > 255 ? fullReason.substring(0, 255) : fullReason);
        c.setFinalAmountChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
        chargeRepository.save(c);

        Map<String, String> after = changeSnapshot(shipment, c.getNetAmount());
        after.putAll(moneySnapshot(c, lines, null, List.of(), null, parcels));
        after.putAll(chargeColumns(c));
        logChanges(companyId, shipment.getId(), before, after, ShipmentFieldChange.INVOICE_EDIT);
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", number);
        details.put("source", "proforma");
        if (invoiceNumber != null) {
            details.put("invoiceNumber", invoiceNumber);
        }
        details.put("changes", editChanges(chargeColumns(before), chargeColumns(after)));
        details.put("previousNetAmount", plain(previousNet));
        details.put("netAmount", plain(net));
        details.put("finalAmountReason", c.getFinalAmountReason());
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, shipment.getId(), details);
        log.info("Shipment {} ({}) charges edited from proforma {} by {}", number, shipment.getId(), invoiceNumber, currentActor());
    }

    /** The new value less the current one; nothing when the column is left as it is. */
    private static BigDecimal change(BigDecimal wanted, BigDecimal current) {
        return wanted == null ? BigDecimal.ZERO : wanted.subtract(current);
    }

    /** The invoice's charge columns of a booking, for its change history. */
    private static Map<String, String> chargeColumns(ShipmentCharge c) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("Freight", plain(nz(c.getFreight())));
        m.put("Docket charge", plain(c.getDocketCharge()));
        m.put("Mathadi charge", plain(c.getMathadiCharge()));
        m.put("Packing charge", plain(c.getPackingCharge()));
        m.put("Fuel surcharge", plain(nz(c.getFuelCharge()).add(nz(c.getCardFuelCharge()))));
        m.put("FOV", plain(nz(c.getInsuranceCharge()).add(nz(c.getCardFovCharge()))));
        m.put("GST", plain(nz(c.getGstAmount())));
        return m;
    }

    /** Only the charge-column entries of a snapshot. */
    private static Map<String, String> chargeColumns(Map<String, String> snapshot) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        for (String k : List.of("Freight", "Docket charge", "Mathadi charge", "Packing charge", "Fuel surcharge", "FOV",
                "ODA charge", "Other charges", "GST", "Total amount")) {
            m.put(k, snapshot.get(k));
        }
        return m;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS + BookingDeskAccess.OR_DESK_EDIT)
    public com.courier.modules.shipment.api.dto.ShipmentEditFormResponse editForm(UUID id) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireDeskOwnBranch(shipment);
        if (shipment.isInternational()) {
            throw new BusinessRuleException("Shipment %s is an international booking: edit it in OCCPL Operation, International Shipments."
                    .formatted(shipment.getShipmentNumber()));
        }
        boolean admin = SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN);
        ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        ShipmentPayment payment = shipmentPaymentService.find(id, companyId).orElse(null);
        EwayBillService.EwayBillDetails bill = ewayBillService.detailsForShipment(id).orElse(null);
        List<com.courier.modules.crossing.domain.CrossingDetail> route = crossingService.routeOf(id);
        List<com.courier.modules.charge.application.BookingChargeService.Line> lines = bookingChargeService.linesFor(id);
        ShipmentEditRules.Facts facts = editFacts(shipment, companyId, admin, payment, bill);
        int itemRows = itemRepository.findAllByShipmentIdWithinCompany(id, companyId).size();
        UUID customerId = shipment.getBusinessCustomerId();
        // The client may not be one of this user's own branch: the form still opens, only without the name.
        String customerName = customerId == null ? null
                : tryResolve(() -> customerService.getById(customerId).displayName());
        // Not blanked for a credit shipment (CreditAmountPolicy): an edit sends the saved amount back to keep a typed or
        // agreed price. The edit screens do not show it to users below company admin.
        return new com.courier.modules.shipment.api.dto.ShipmentEditFormResponse(
                com.courier.modules.shipment.domain.BookedVia.editScreen(shipment, itemRows, !route.isEmpty(), charge),
                shipment.getBookedVia(), shipment.keepsPrice() && charge != null,
                ShipmentEditRules.locks(shipment, facts), ShipmentEditRules.warnings(shipment, facts),
                customerId, customerName,
                lines.stream().filter(l -> l.code().clerk())
                        .map(l -> new com.courier.modules.shipment.api.dto.ShipmentEditFormResponse.ChargeLine(l.code(), l.amount())).toList(),
                typedOtherCharges(charge, lines),
                charge == null ? null : charge.getNetAmount(), charge == null ? null : charge.getSystemNetAmount(),
                charge == null ? null : charge.getFinalAmountReason(), charge == null ? null : charge.getOdaCharge(),
                charge == null ? null : charge.getDoorDeliveryCharge(), charge == null ? null : charge.getAppointmentDeliveryCharge(),
                charge == null ? null : charge.getRatePerKgOverride(), charge == null ? null : charge.getAppliedFreightFactor(),
                payment == null ? null : payment.getMethod(), payment == null ? null : payment.getStatus(),
                payment == null ? null : payment.getReference(),
                route.stream().map(com.courier.modules.crossing.domain.CrossingDetail::getBranchId).toList(),
                route.isEmpty() ? null : route.get(0).getCharge(),
                bill == null ? null : bill.status(), bill == null ? null : bill.data());
    }

    private ShipmentEditRules.Facts editFacts(Shipment shipment, UUID companyId, boolean admin, ShipmentPayment payment,
                                              EwayBillService.EwayBillDetails bill) {
        return new ShipmentEditRules.Facts(admin, payment,
                editLookup == null ? null : editLookup.invoiceNumber(companyId, shipment.getId()), bill != null && bill.issued(),
                editLookup == null ? Set.of() : editLookup.walletEntryTypes(companyId, shipment.getShipmentNumber()));
    }

    private static void requireUnlocked(Map<String, String> locks, String field, String label, boolean changed) {
        if (changed && locks.containsKey(field)) {
            throw new BusinessRuleException("The %s cannot be changed. %s".formatted(label, locks.get(field)));
        }
    }

    /** Equal amounts; nothing and zero are the same. */
    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        return nz(a).compareTo(nz(b)) == 0;
    }

    /** Other Charges as the clerk typed them: the stored figure also holds the Charges Master lines (COD apart) and the fuel. */
    private static BigDecimal typedOtherCharges(ShipmentCharge charge,
                                                List<com.courier.modules.charge.application.BookingChargeService.Line> lines) {
        if (charge == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal typed = nz(charge.getOtherCharges());
        for (com.courier.modules.charge.application.BookingChargeService.Line l : lines) {
            if (l.code() != com.courier.modules.charge.domain.BookingChargeCode.COD) {
                typed = typed.subtract(nz(l.amount()));
            }
        }
        return typed.max(BigDecimal.ZERO);
    }

    /** The edit's Charges Master picks; not sent means the ones on the shipment stay (COD only while it is still COD). */
    private static List<com.courier.modules.charge.application.BookingChargeService.Picked> pickedOnEdit(ShipmentEditForm form,
            List<com.courier.modules.charge.application.BookingChargeService.Line> booked, BigDecimal codAmount) {
        if (form.additionalCharges() != null) {
            return form.additionalCharges();
        }
        if (booked.isEmpty()) {
            return null;
        }
        return booked.stream().filter(l -> l.code().clerk())
                .filter(l -> codAmount != null || l.code() != com.courier.modules.charge.domain.BookingChargeCode.COD)
                .map(l -> new com.courier.modules.charge.application.BookingChargeService.Picked(l.code(), l.amount())).toList();
    }

    /** The same parcels as before. A shipment without parcel rows (old software) is compared by its weight. */
    private static boolean sameParcels(List<ShipmentItem> before, List<ShipmentItem> after, BigDecimal weightBefore, BigDecimal weightAfter) {
        if (before.isEmpty()) {
            return sameAmount(weightBefore, weightAfter) && after.stream().allMatch(i -> i.getLengthCm() == null);
        }
        if (before.size() != after.size()) {
            return false;
        }
        for (int i = 0; i < before.size(); i++) {
            ShipmentItem a = before.get(i), b = after.get(i);
            if (!Objects.equals(a.getQuantity(), b.getQuantity()) || !sameAmount(a.getWeight(), b.getWeight())
                    || !sameAmount(a.getLengthCm(), b.getLengthCm()) || !sameAmount(a.getWidthCm(), b.getWidthCm())
                    || !sameAmount(a.getHeightCm(), b.getHeightCm())) {
                return false;
            }
        }
        return true;
    }

    private String cityOnKeptPrice(Shipment shipment, UpdateShipmentCommand command) {
        boolean same = Objects.equals(shipment.getDeliveryPincode(), command.deliveryPincode())
                && Objects.equals(shipment.getDestinationAreaId(), command.destinationAreaId());
        if (same || pincodeCoverage == null) {
            return shipment.getToCity();
        }
        return (command.destinationAreaId() == null ? pincodeCoverage.findByPincode(command.deliveryPincode())
                : pincodeCoverage.findByPincodeAndArea(command.deliveryPincode(), command.destinationAreaId()))
                .map(com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort.CoverageRef::cityName)
                .orElse(shipment.getToCity());
    }

    /**
     * A shipment that keeps its price: only a different final amount changes it (company admin, with a reason). The
     * difference goes to freight, with GST split off only when the price had GST. Its commission stays.
     */
    private void changeKeptPrice(ShipmentCharge charge, ShipmentEditForm form, Map<String, String> locks, UUID customerId) {
        if (form != null && form.freightAmount() != null) {
            if (sameAmount(form.freightAmount(), charge.getFreight())) {
                return;
            }
            requireUnlocked(locks, ShipmentEditRules.FINAL_AMOUNT, "freight", true);
            BigDecimal system = charge.getSystemNetAmount() != null ? charge.getSystemNetAmount() : charge.getNetAmount();
            typedFreight(charge, form, nz(charge.getGstAmount()).signum() == 0 ? BigDecimal.ZERO : bookingGstPercentage(customerId))
                    .putOn(charge, system, form.finalAmountReason());
            chargeRepository.save(charge);
            return;
        }
        if (form == null || form.finalAmount() == null || sameAmount(form.finalAmount(), charge.getNetAmount())) {
            return;
        }
        requireUnlocked(locks, ShipmentEditRules.FINAL_AMOUNT, "amount", true);
        BigDecimal amount = form.finalAmount().setScale(MONEY_SCALE, java.math.RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            throw new BusinessRuleException("The final amount must be above 0.");
        }
        if (blankToNull(form.finalAmountReason()) == null) {
            throw new BusinessRuleException("Enter the reason for changing the final amount.");
        }
        BigDecimal difference = amount.subtract(nz(charge.getNetAmount()));
        BigDecimal gst = nz(charge.getGstAmount()).signum() == 0 ? BigDecimal.ZERO : bookingGstPercentage(customerId);
        BigDecimal freightDifference = difference.multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(100).add(gst), MONEY_SCALE, java.math.RoundingMode.HALF_UP);
        BigDecimal freight = nz(charge.getFreight()).add(freightDifference);
        if (freight.signum() < 0) {
            throw new BusinessRuleException("The final amount is too low: freight would go below 0.");
        }
        if (charge.getSystemNetAmount() == null) {
            charge.setSystemNetAmount(charge.getNetAmount());
        }
        charge.setFreight(freight);
        charge.setGstAmount(nz(charge.getGstAmount()).add(difference.subtract(freightDifference)));
        charge.setNetAmount(amount);
        charge.setFinalAmountReason(form.finalAmountReason().trim());
        charge.setFinalAmountChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
        chargeRepository.save(charge);
    }

    /** A typed freight with the GST, round-off and total that follow from it. */
    private record TypedFreight(BigDecimal freight, BigDecimal gst, BigDecimal roundOff, BigDecimal net) {
        void putOn(ShipmentCharge charge, BigDecimal system, String reason) {
            charge.setFreight(freight);
            charge.setBillingWeight(null); // a typed freight is no longer the slab's fixed rate
            charge.setGstAmount(gst);
            charge.setRoundOff(roundOff);
            charge.setNetAmount(net);
            charge.setSystemNetAmount(system);
            charge.setFinalAmountReason(reason.trim());
            charge.setFinalAmountChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
        }
    }

    /** The form's freight in place of the charge's: GST at {@code gst} % on the difference, the total rounded again by the company's rule. */
    private TypedFreight typedFreight(ShipmentCharge charge, ShipmentEditForm form, BigDecimal gst) {
        BigDecimal freight = form.freightAmount().setScale(MONEY_SCALE, java.math.RoundingMode.HALF_UP);
        if (freight.signum() < 0) {
            throw new BusinessRuleException("The freight cannot be below 0.");
        }
        if (blankToNull(form.finalAmountReason()) == null) {
            throw new BusinessRuleException("Enter the reason for changing the freight.");
        }
        BigDecimal difference = freight.subtract(nz(charge.getFreight()));
        BigDecimal gstDifference = percentOf(difference, gst);
        BigDecimal total = nz(charge.getNetAmount()).subtract(nz(charge.getRoundOff())).add(difference).add(gstDifference);
        BigDecimal net = roundOffRule().apply(total);
        if (net.signum() <= 0) {
            throw new BusinessRuleException("The final amount must be above 0.");
        }
        return new TypedFreight(freight, nz(charge.getGstAmount()).add(gstDifference), net.subtract(total), net);
    }

    /** A final amount typed on the shipment before this edit; {@code system} null when there was none. */
    private record TypedAmount(BigDecimal system, BigDecimal amount, String reason, UUID by,
                               BigDecimal freight, BigDecimal gst, BigDecimal roundOff) {
        static TypedAmount of(ShipmentCharge c) {
            return c == null ? new TypedAmount(null, null, null, null, null, null, null)
                    : new TypedAmount(c.getSystemNetAmount(), c.getNetAmount(), c.getFinalAmountReason(), c.getFinalAmountChangedBy(),
                            c.getFreight(), c.getGstAmount(), c.getRoundOff());
        }

        /** Puts the saved freight, GST and round-off back, so a typed freight stays as typed. Not when another charge moved. */
        void restoreSplit(ShipmentCharge c, BigDecimal others) {
            if (freight != null && sameAmount(others.add(freight).add(nz(gst)).add(nz(roundOff)), amount)) {
                c.setFreight(freight);
                c.setGstAmount(gst);
                c.setRoundOff(roundOff);
            }
        }
    }

    /**
     * The final amount on a freshly calculated charge: the booking screen's, within the booking limits. One agreed earlier
     * stays without a new check while the calculated amount is the same; outside a booking screen that is the only case.
     */
    private void applyTypedAmount(ShipmentCharge charge, TypedAmount typed, ShipmentEditForm form,
                                  com.courier.modules.company.domain.Branch bookingBranch, BigDecimal gst) {
        if (form != null && form.freightAmount() != null) {
            if (sameAmount(form.freightAmount(), charge.getFreight())) {
                return;   // the calculated freight
            }
            BigDecimal system = charge.getNetAmount();
            TypedFreight priced = typedFreight(charge, form, gst);
            requireFinalAmountAllowed(priced.net(), form.finalAmountReason(), system);
            priced.putOn(charge, system, form.finalAmountReason());
            commissionOnFreight(charge, bookingBranch);
            return;
        }
        boolean sameSystem = typed.system() != null && typed.reason() != null && sameAmount(typed.system(), charge.getNetAmount());
        if (sameSystem && (form == null || form.finalAmount() != null && sameAmount(form.finalAmount(), typed.amount()))) {
            String reason = form == null || blankToNull(form.finalAmountReason()) == null ? typed.reason() : form.finalAmountReason();
            BigDecimal others = nz(charge.getNetAmount()).subtract(nz(charge.getFreight())).subtract(nz(charge.getGstAmount()))
                    .subtract(nz(charge.getRoundOff()));
            applyFinalAmount(charge, typed.amount(), reason, bookingBranch, gst);
            typed.restoreSplit(charge, others);
            commissionOnFreight(charge, bookingBranch);
            charge.setFinalAmountChangedBy(typed.by());
            return;
        }
        if (form == null) {
            return;
        }
        BigDecimal amount = requireFinalAmountAllowed(form.finalAmount(), form.finalAmountReason(), charge.getNetAmount());
        if (amount != null) {
            applyFinalAmount(charge, amount, form.finalAmountReason(), bookingBranch, gst);
        }
    }

    private static Map<String, String> moneySnapshot(ShipmentCharge charge,
            List<com.courier.modules.charge.application.BookingChargeService.Line> lines, ShipmentPayment payment,
            List<com.courier.modules.crossing.domain.CrossingDetail> route, List<ShipmentItem> items) {
        return moneySnapshot(charge, lines, payment == null ? null : payment.getMethod(),
                route.stream().map(com.courier.modules.crossing.domain.CrossingDetail::getBranchId).toList(),
                route.isEmpty() ? null : route.get(0).getCharge(), items);
    }

    /** The edit history's lines that are not on the shipment itself: charges, how it was paid, crossing and parcels. */
    private static Map<String, String> moneySnapshot(ShipmentCharge c,
            List<com.courier.modules.charge.application.BookingChargeService.Line> lines, ShipmentPayment.Method method,
            List<UUID> route, BigDecimal crossingCharge, List<ShipmentItem> items) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        if (c != null) {
            m.put("Freight", plain(nz(c.getFreight())));
            m.put("Rate per KG (typed)", plain(c.getRatePerKgOverride()));
            m.put("Other charges", plain(nz(c.getOtherCharges())));
            m.put("ODA charge", plain(nz(c.getOdaCharge())));
            m.put("Door delivery charge", plain(nz(c.getDoorDeliveryCharge())));
            m.put("Appointment charge", plain(nz(c.getAppointmentDeliveryCharge())));
            m.put("COD charge", plain(nz(c.getCodCharge())));
            m.put("Final amount reason", c.getFinalAmountReason());
        }
        m.put("Added charges", lines.stream().sorted(Comparator.comparing(com.courier.modules.charge.application.BookingChargeService.Line::code))
                .map(l -> l.name() + " " + plain(l.amount())).collect(Collectors.joining(", ")));
        m.put("Paid by", method == null ? null : method.name());
        m.put("Crossing branches", route.stream().map(UUID::toString).collect(Collectors.joining(", ")));
        m.put("Crossing charge", plain(nz(crossingCharge)));
        m.put("Parcels", items.stream().map(i -> "%s × %s, %s kg%s".formatted(i.getItemName(), i.getQuantity(), plain(i.getWeight()),
                i.getLengthCm() == null ? "" : ", %s × %s × %s cm".formatted(plain(i.getLengthCm()), plain(i.getWidthCm()), plain(i.getHeightCm()))))
                .collect(Collectors.joining("; ")));
        return m;
    }

    /** The E-Way Bill details a booking screen can change, as one line of the edit history. */
    private static String ewayBillText(EwayBillDataCommand d) {
        if (d == null) {
            return null;
        }
        return java.util.stream.Stream.of(
                        blankToNull(d.invoiceNumber()) == null ? null : "Invoice " + d.invoiceNumber().trim(),
                        d.invoiceDate() == null ? null : d.invoiceDate().toString(),
                        blankToNull(d.consignorGstin()) == null ? null : "sender GSTIN " + d.consignorGstin().trim(),
                        blankToNull(d.consigneeGstin()) == null ? null : "receiver GSTIN " + d.consigneeGstin().trim(),
                        blankToNull(d.remarks()))
                .filter(Objects::nonNull).collect(Collectors.joining(", "));
    }

    // ------------------------------------------------------------- extras, shared by booking and editing

    /** What rides on top of freight: Other Charges with the Charges Master lines and fuel in it, COD, FOV and each line. */
    private record Extras(BigDecimal otherCharges, BigDecimal codCharge, BigDecimal fovAmount,
                          List<com.courier.modules.charge.application.BookingChargeService.Line> lines) {
    }

    /**
     * A business customer's booking, whatever the payment mode (TBB, COD, Paid, To Pay): their own charges and FOV rule
     * from the Charges Master are added without the clerk ticking them (owner, 2026-12-09; was TBB / COD only).
     */
    private static boolean customerBooking(UUID customerId) {
        return customerId != null;
    }

    private Extras extras(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal typedOther,
                          List<com.courier.modules.charge.application.BookingChargeService.Picked> picked,
                          List<com.courier.modules.charge.application.BookingChargeService.Line> booked,
                          FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride, BigDecimal odaCharge,
                          BigDecimal chargeableWeight, int pieces, BigDecimal codAmount, boolean insuranceApplicable, BigDecimal fovValue,
                          BigDecimal typedFov, BigDecimal typedFuel) {
        BigDecimal freight = effectiveFreight(freightCalc, ratePerKgOverride);
        com.courier.modules.charge.application.BookingChargeService.Resolved masterCharges = bookingChargeService.resolveOnEdit(
                customerId, serviceTypeId, packageTypeId, picked, freight, chargeableWeight, pieces, codAmount, booked, fovValue);
        BigDecimal otherCharges = nz(typedOther).add(masterCharges.othersTotal());
        BigDecimal codCharge = masterCharges.codCharge();
        // V195: the customer's FOV rule (else 0.2%, min 100), then their fuel surcharge last — % of freight, or of the
        // total (freight, ODA, FOV, every other charge and COD, before GST) — riding as Other Charges, kept as a line.
        // The clerk may type the FOV and the fuel surcharge in place of these (Cash / Credit Booking): typed wins.
        BigDecimal fovAmount = typedFov != null ? typedFov : fovFor(customerId, serviceTypeId, packageTypeId, fovValue);
        BigDecimal oda = odaCharge != null ? odaCharge : nz(freightCalc.odaCharge());
        BigDecimal fuel = typedFuel != null ? typedFuel : bookingChargeService.fuel(customerId, serviceTypeId, packageTypeId, freight,
                freight.add(oda).add(insuranceApplicable ? fovAmount : BigDecimal.ZERO).add(otherCharges).add(codCharge));
        List<com.courier.modules.charge.application.BookingChargeService.Line> lines = new java.util.ArrayList<>(masterCharges.lines());
        if (fuel.signum() > 0) {
            otherCharges = otherCharges.add(fuel);
            lines.add(new com.courier.modules.charge.application.BookingChargeService.Line(
                    com.courier.modules.charge.domain.BookingChargeCode.FUEL,
                    com.courier.modules.charge.domain.BookingChargeCode.FUEL.label(), fuel));
        }
        return new Extras(otherCharges, codCharge, fovAmount, lines);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.SEARCH_UPDATE + BookingDeskAccess.OR_DESK_EDIT)
    public List<BookingDateChange> changeBookingDate(List<UUID> shipmentIds, LocalDate bookingDate) {
        UUID companyId = requireCompany();
        if (bookingDate == null) {
            throw new BusinessRuleException("Choose the new booking date.");
        }
        if (bookingDate.isAfter(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")))) {
            throw new BusinessRuleException("The booking date cannot be in the future.");
        }
        List<UUID> ids = shipmentIds == null ? List.of() : shipmentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw new BusinessRuleException("Select at least one shipment.");
        }
        if (ids.size() > MAX_BULK_DATE_CHANGE) {
            throw new BusinessRuleException("Change at most %d shipments at a time.".formatted(MAX_BULK_DATE_CHANGE));
        }
        boolean admin = SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN);
        java.util.function.Predicate<Shipment> inScope = deskOwnBranch();

        List<BookingDateChange> results = new java.util.ArrayList<>();
        for (UUID id : ids) {
            Shipment shipment = shipmentRepository.findByIdWithinCompany(id, companyId)
                    .filter(inScope).orElse(null);
            if (shipment == null) {
                results.add(new BookingDateChange(id, null, BookingDateChange.REFUSED, "Shipment not found."));
                continue;
            }
            String number = shipment.getShipmentNumber();
            if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
                results.add(new BookingDateChange(id, number, BookingDateChange.REFUSED, "Cancelled."));
                continue;
            }
            if (!shipment.isEditable() && !admin) {
                results.add(new BookingDateChange(id, number, BookingDateChange.REFUSED,
                        "Only a BOOKED shipment can be changed (it is %s).".formatted(shipment.getStatus())));
                continue;
            }
            LocalDate previous = shipment.getBookingDate();
            if (bookingDate.equals(previous)) {
                results.add(new BookingDateChange(id, number, BookingDateChange.UNCHANGED, "Already on this date."));
                continue;
            }
            // Before any setter: the delivery-time lookup reads the platform's pincode master (see update()).
            // Once outscanned the expected delivery counts from the outscan, so a new booking date leaves it alone.
            LocalDate expectedDelivery = outscanDate(id, companyId) != null ? shipment.getExpectedDeliveryDate()
                    : expectedDeliveryDate(bookingDate, serviceTypeService.getById(shipment.getServiceTypeId()),
                            shipment.getDeliveryPincode(), shipment.getPackageTypeId());
            Map<String, String> before = editSnapshot(shipment);
            Map<String, String> beforeAll = changeSnapshot(shipment, null);
            shipment.setBookingDate(bookingDate);
            shipment.setExpectedDeliveryDate(expectedDelivery);
            Shipment saved = shipmentRepository.save(shipment);
            logChanges(companyId, saved.getId(), beforeAll, changeSnapshot(saved, null), ShipmentFieldChange.BULK_DATE);

            Map<String, Object> details = new java.util.LinkedHashMap<>();
            details.put("shipmentNumber", number);
            details.put("changes", editChanges(before, editSnapshot(saved)));
            details.put("bulk", "booking date only; charges unchanged");
            auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, saved.getId(), details);
            results.add(new BookingDateChange(id, number, BookingDateChange.CHANGED,
                    "%s → %s".formatted(previous, bookingDate)));
        }
        log.info("Booking date set to {} on {} of {} shipments in company {} by {}", bookingDate,
                results.stream().filter(r -> BookingDateChange.CHANGED.equals(r.outcome())).count(), ids.size(),
                companyId, currentActor());
        return results;
    }

    static final int MAX_BULK_DATE_CHANGE = 500;

    // ------------------------------------------------------- recalculate a credit booking's charges

    @Override
    @Transactional
    public BigDecimal fillBillingWeight(UUID id) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        // The weight follows the rate card's slab, also when the amount was changed by hand since (a proforma edit, a final
        // amount): only a typed Rate/KG prices the weight itself, not a slab.
        if (stored == null || stored.getBillingWeight() != null || stored.getRatePerKgOverride() != null
                || shipment.getStatus() == ShipmentStatus.CANCELLED || shipment.getChargeableWeight() == null) {
            return null;
        }
        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
        int pieces = items.isEmpty() && shipment.getNumberOfPackages() != null ? shipment.getNumberOfPackages() : totalQuantity(items);
        FreightCalculationResult freightCalc = freightCalculationService.calculate(
                shipment.getBookingBranchId(), shipment.getDeliveryPincode(), shipment.getDestinationAreaId(),
                shipment.getChargeableWeight(), shipment.getBusinessCustomerId(), shipment.getDeclaredValue(),
                new FreightCalculationService.TariffInput(shipment.getServiceTypeId(), shipment.getPackageTypeId(),
                        pieces, shipment.getBookingDate(), shipment.getPickupPincode(), shipment.isReturnPickup()));
        if (freightCalc.ratePending() || freightCalc.billingWeight() == null) {
            return null;
        }
        stored.setBillingWeight(freightCalc.billingWeight());
        chargeRepository.save(stored);
        return freightCalc.billingWeight();
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public ChargeRecalculation recalculateCreditCharges(UUID id, boolean apply, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        String number = shipment.getShipmentNumber();
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        BigDecimal previousNet = stored == null ? null : stored.getNetAmount();
        java.util.function.Function<String, ChargeRecalculation> skip = why -> new ChargeRecalculation(id, number,
                shipment.getBookingDate(), shipment.getStatus().name(), previousNet, previousNet, ChargeRecalculation.SKIPPED, why, List.of(),
                stored == null ? List.of() : chargeParts(stored, bookingChargeService.linesFor(id), null, null));
        String refusal = whyNotRecalculated(shipment, stored, companyId);
        if (refusal != null) {
            return skip.apply(refusal);
        }
        UUID customerId = shipment.getBusinessCustomerId();
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());

        // ---- priced afresh from today's rate card and Charges Master, as at its booking date and with its own parcels
        List<String> notes = new java.util.ArrayList<>();
        // Booked before weights were rounded up: charged, like a new booking, on the next full kg.
        // A minimum chargeable weight set, changed or removed since for the customer and service type applies too.
        WeightSummary weight = chargedWeight(shipment);
        BigDecimal chargeableWeight = weight.chargeableWeight();
        if (chargeableWeight != null && chargeableWeight.compareTo(shipment.getChargeableWeight()) != 0) {
            notes.add((weight.minWeightApplied() != null ? "Chargeable weight from %s to %s kg: the customer's minimum."
                    : shipment.getMinWeightApplied() != null ? "Chargeable weight from %s to %s kg: the customer's minimum no longer applies."
                    : "Chargeable weight rounded up from %s to %s kg.")
                    .formatted(plain(shipment.getChargeableWeight()), plain(chargeableWeight)));
        }
        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
        // The old software's shipments have no parcel rows, only their number of packages.
        int pieces = items.isEmpty() && shipment.getLegacyOrderId() != null && shipment.getNumberOfPackages() != null
                ? shipment.getNumberOfPackages() : totalQuantity(items);
        UUID serviceTypeId = shipment.getServiceTypeId();
        UUID packageTypeId = shipment.getPackageTypeId();
        FreightCalculationResult freightCalc = freightCalculationService.calculate(
                shipment.getBookingBranchId(), shipment.getDeliveryPincode(), shipment.getDestinationAreaId(),
                chargeableWeight, customerId, shipment.getDeclaredValue(),
                new FreightCalculationService.TariffInput(serviceTypeId, shipment.getPackageTypeId(),
                        pieces, shipment.getBookingDate(), shipment.getPickupPincode(), shipment.isReturnPickup()));
        if (freightCalc.ratePending()) {
            return skip.apply("No rate set up yet: " + freightCalc.ratePendingReason());
        }
        // An agreed Rate/KG stays, unless the rate card is now higher: a booking may not go below the card.
        BigDecimal ratePerKg = stored.getRatePerKgOverride();
        if (ratePerKg != null && freightCalc.ratePerKg() != null && ratePerKg.compareTo(freightCalc.ratePerKg()) < 0) {
            notes.add("Rate/KG %s typed at booking is below the rate card's %s: the rate card is used."
                    .formatted(plain(ratePerKg), plain(freightCalc.ratePerKg())));
            ratePerKg = null;
        }
        PricingResult priced = priceIt(shipment.getBusinessCustomerId(), shipment.getBookingBranchId(), null,
                shipment.getPickupPincode(), shipment.getDeliveryPincode(), serviceTypeId,
                shipment.getPackageTypeId(), shipment.getPaymentModeId(), chargeableWeight,
                shipment.getDeclaredValue(), shipment.getBookingDate(), null,
                shipment.getActualWeight(), pieces);

        List<com.courier.modules.charge.application.BookingChargeService.Line> previousLines = bookingChargeService.linesFor(id);
        BigDecimal codAmount = codAmountFor(mode, customerId, shipment.getCodAmount());
        // The customer's automatic charges are priced again; any other charge the clerk ticked keeps the amount booked.
        java.util.Set<com.courier.modules.charge.domain.BookingChargeCode> automatic = new java.util.HashSet<>();
        List<com.courier.modules.charge.application.BookingChargeService.Picked> auto =
                bookingChargeService.withCustomerCharges(customerId, serviceTypeId, packageTypeId, List.of(), null, shipment.isReturnPickup());
        if (auto != null) {
            auto.forEach(p -> automatic.add(p.code()));
        }
        List<com.courier.modules.charge.application.BookingChargeService.Picked> picked = new java.util.ArrayList<>();
        for (com.courier.modules.charge.application.BookingChargeService.Line l : previousLines) {
            if (!l.code().clerk()) {
                continue;   // fuel: worked out again below
            }
            if (l.code() == com.courier.modules.charge.domain.BookingChargeCode.COD) {
                if (codAmount != null) {
                    picked.add(new com.courier.modules.charge.application.BookingChargeService.Picked(l.code(), null));
                }
            } else {
                picked.add(new com.courier.modules.charge.application.BookingChargeService.Picked(l.code(),
                        automatic.contains(l.code()) ? null : l.amount()));
            }
        }
        picked = bookingChargeService.withCustomerCharges(customerId, serviceTypeId, packageTypeId, picked, codAmount, shipment.isReturnPickup());
        BigDecimal typedOther = typedOtherCharges(stored, previousLines);
        if (freightCalc.customerZoneName() != null && freightCalc.customerExtraCharges() != null
                && typedOther.compareTo(freightCalc.customerExtraCharges()) < 0) {
            typedOther = freightCalc.customerExtraCharges();
            notes.add("Other Charges raised to %s, the customer zone rate card's own charges.".formatted(plain(typedOther)));
        }
        boolean document = isDocument(packageTypeId, shipment.getShipmentType());   // no FOV, no ODA
        BigDecimal odaTyped = document ? BigDecimal.ZERO : null;
        boolean insuranceApplicable = !document
                && (shipment.isInsuranceApplicable() || bookingChargeService.hasCustomerFov(customerId, serviceTypeId, packageTypeId));
        Extras extras = extras(customerId, serviceTypeId, packageTypeId, typedOther, picked, previousLines, freightCalc, ratePerKg, odaTyped,
                chargeableWeight, pieces, codAmount, insuranceApplicable,
                fovValue(shipment.getInvoiceValue(), shipment.getDeclaredValue()), document ? BigDecimal.ZERO : null, null);
        com.courier.modules.company.domain.Branch bookingBranch = branchService.getById(shipment.getBookingBranchId());
        ShipmentCharge fresh = toCharge(priced, extras.otherCharges(), odaTyped, bookingBranch, freightCalc, ratePerKg,
                stored.getAppointmentDeliveryCharge(), insuranceApplicable, stored.getDoorDeliveryCharge(),
                toPayChargeFor(mode), extras.codCharge(), extras.fovAmount());
        BigDecimal newNet = fresh.getNetAmount();
        if (fresh.getFreight() == null || fresh.getFreight().signum() == 0) {
            if (shipment.getLegacyOrderId() != null) {
                return skip.apply("No freight found on the rate card for this route and weight: it keeps its old-software amount.");
            }
            notes.add("No freight found on the rate card for this route and weight: check the customer's rate card and its start date.");
        }
        if (previousNet != null && newNet.compareTo(previousNet) < 0) {
            notes.add("Lower than before.");
        }
        // The zone is looked up again from today's masters; the booking does not keep the one it was priced on.
        if (!sameAmount(stored.getFreight(), fresh.getFreight()) && blankToNull(freightCalc.customerZoneName()) != null) {
            notes.add("Freight from %s to %s, on today's rate: %s.".formatted(plain(nz(stored.getFreight())), plain(nz(fresh.getFreight())),
                    freightCalc.customerZoneName()));
        }
        // Each charge counts, not only the rounded total: 42 without GST and 35 with it both round to 40, and the invoice bills the
        // freight. A booking waiting for its rate is written even when nothing differs: it is priced now, and may be invoiced.
        List<ChargePart> parts = chargeParts(stored, previousLines, fresh, extras.lines());
        boolean sameCharges = parts.stream().allMatch(p -> sameAmount(p.before(), p.after()));
        if (!sameCharges && sameAmount(previousNet, newNet)) {
            notes.add("Same total after rounding, but the charges in it change.");
        }
        String outcome = !shipment.isRatePending() && sameCharges ? ChargeRecalculation.UNCHANGED : ChargeRecalculation.CHANGES;
        ChargeRecalculation result = new ChargeRecalculation(id, number, shipment.getBookingDate(), shipment.getStatus().name(),
                previousNet, newNet, outcome, null, List.copyOf(notes), parts);
        if (!apply || ChargeRecalculation.UNCHANGED.equals(outcome)) {
            return result;
        }

        // ---- written: the charge row, its lines, a new version of the shipment, its history and the audit trail
        Map<String, String> beforeAll = changeSnapshot(shipment, previousNet);
        beforeAll.putAll(moneySnapshot(stored, previousLines, (ShipmentPayment) null, List.of(), items));
        boolean insuranceBefore = shipment.isInsuranceApplicable();
        shipment.setInsuranceApplicable(insuranceApplicable);
        shipment.setChargeableWeight(chargeableWeight);
        shipment.setMinWeightApplied(weight.minWeightApplied());
        shipment.setDefaultRate(freightCalc.defaultRate());
        shipment.setRatePending(false);
        shipment.setUpdatedAt(Instant.now());
        Shipment saved = shipmentRepository.save(shipment);
        ShipmentCharge written = replaceCharges(saved, companyId, priced, extras.otherCharges(), odaTyped, bookingBranch, freightCalc,
                ratePerKg, stored.getAppointmentDeliveryCharge(), insuranceApplicable, stored.getDoorDeliveryCharge(),
                toPayChargeFor(mode), extras.codCharge(), extras.fovAmount());
        bookingChargeService.replace(saved.getId(), extras.lines());
        Map<String, String> afterAll = changeSnapshot(saved, written.getNetAmount());
        afterAll.putAll(moneySnapshot(written, extras.lines(), (ShipmentPayment) null, List.of(), items));
        logChanges(companyId, saved.getId(), beforeAll, afterAll, ShipmentFieldChange.RECALC_CHARGES);

        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", number);
        details.put("recalculated", "charges priced again from the customer's rate card and charges");
        details.put("previousNetAmount", plain(previousNet));
        details.put("netAmount", plain(written.getNetAmount()));
        if (insuranceBefore != insuranceApplicable) {
            details.put("insurance", "FOV now applies (customer FOV rule)");
        }
        if (blankToNull(reason) != null) {
            details.put("reason", reason.trim());
        }
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, saved.getId(), details);
        log.info("Shipment {} ({}) charges recalculated {} -> {} in company {} by {}", number, id, previousNet,
                written.getNetAmount(), companyId, currentActor());
        return new ChargeRecalculation(id, number, saved.getBookingDate(), saved.getStatus().name(), previousNet,
                written.getNetAmount(), ChargeRecalculation.CHANGED, null, List.copyOf(notes), parts);
    }

    /** Why a booking's charges are never recalculated, or null when they may be. */
    private String whyNotRecalculated(Shipment shipment, ShipmentCharge stored, UUID companyId) {
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            return "Cancelled.";
        }
        if (shipment.isInternational()) {
            return "International booking.";
        }
        if (shipment.isForPartnerCarrier()) {
            return "Booked with a partner carrier: it keeps the price it was booked at.";
        }
        // An old-software shipment is billed here, so it is priced here as well (owner, 2027-01-01); an edit still keeps its price.
        if (shipment.keepsPrice() && shipment.getLegacyOrderId() == null) {
            return "Booked on the customer portal or partner API: it keeps the price it was booked at.";
        }
        if (shipment.getBusinessCustomerId() == null) {
            return "Not a business customer booking.";
        }
        if (stored == null) {
            return "No charges on file.";
        }
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        if (!mode.isRequiresCreditAccount() || mode.isCollectAtBooking()) {
            return "Not a credit booking (%s): its money already went through the branch wallet.".formatted(mode.getName());
        }
        if (shipmentPaymentService.findForEdit(shipment.getId(), companyId).isPresent()) {
            return "A payment is recorded on it.";
        }
        if (stored.getFinalAmountReason() != null) {
            return "Its final amount %s was typed by hand (%s): edit the shipment to change it."
                    .formatted(plain(stored.getNetAmount()), stored.getFinalAmountReason());
        }
        return null;
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public ChargeRecalculation recalculateForOda(UUID id, boolean apply, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        String number = shipment.getShipmentNumber();
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        BigDecimal previousNet = stored == null ? null : stored.getNetAmount();
        List<com.courier.modules.charge.application.BookingChargeService.Line> lines = bookingChargeService.linesFor(id);
        java.util.function.Function<String, ChargeRecalculation> skip = why -> new ChargeRecalculation(id, number,
                shipment.getBookingDate(), shipment.getStatus().name(), previousNet, previousNet, ChargeRecalculation.SKIPPED, why, List.of(),
                stored == null ? List.of() : chargeParts(stored, lines, null, null));
        String refusal = whyNotRecalculated(shipment, stored, companyId);
        if (refusal != null) {
            return skip.apply(refusal);
        }
        if (shipment.isRatePending() || shipment.getLegacyOrderId() != null && nz(previousNet).signum() == 0) {
            return skip.apply("Its rate is not set up yet: choose Everything once it is.");
        }
        com.courier.modules.oda.application.OdaChargeService.OdaCharge oda = odaCharges == null ? null
                : odaCharges.charge(new com.courier.modules.oda.application.OdaChargeService.Shipment(shipment.getBusinessCustomerId(),
                        shipment.getServiceTypeId(), isDocument(shipment.getPackageTypeId(), shipment.getShipmentType()),
                        shipment.getPickupPincode(), shipment.getDeliveryPincode(), chargedWeight(shipment).chargeableWeight(),
                        shipment.isReturnPickup())).orElse(null);
        if (oda == null) {
            return skip.apply("No ODA rates are set up for this customer and service.");
        }
        if (oda.missingDistance()) {
            return skip.apply("Pincode %s is ODA but has no distance: fill it in the pincode master.".formatted(oda.pincode()));
        }

        // Only ODA, its GST and the rounding move; the commission is on freight and other charges, so it stays.
        BigDecimal change = oda.amount().subtract(nz(stored.getOdaCharge()));
        ShipmentCharge fresh = ShipmentCharge.builder().build();
        copyChargeValues(stored, fresh);
        fresh.setCodCharge(stored.getCodCharge());
        if (change.signum() != 0) {
            BigDecimal gstRate = nz(stored.getGstAmount()).signum() == 0 ? BigDecimal.ZERO : bookingGstPercentage(shipment.getBusinessCustomerId());
            BigDecimal gstChange = percentOf(change, gstRate);
            BigDecimal beforeRoundOff = nz(stored.getNetAmount()).subtract(nz(stored.getRoundOff())).add(change).add(gstChange);
            BigDecimal net = roundOffRule().apply(beforeRoundOff);
            fresh.setOdaCharge(oda.amount());
            fresh.setGstAmount(nz(stored.getGstAmount()).add(gstChange));
            fresh.setRoundOff(net.subtract(beforeRoundOff));
            fresh.setNetAmount(net);
        }
        BigDecimal newNet = fresh.getNetAmount();
        List<String> notes = new java.util.ArrayList<>();
        if (oda.note() != null) {
            notes.add("ODA: " + oda.note());
        }
        if (change.signum() < 0) {
            notes.add("Lower than before.");
        }
        List<ChargePart> parts = chargeParts(stored, lines, fresh, lines);
        String outcome = change.signum() == 0 ? ChargeRecalculation.UNCHANGED : ChargeRecalculation.CHANGES;
        if (!apply || change.signum() == 0) {
            return new ChargeRecalculation(id, number, shipment.getBookingDate(), shipment.getStatus().name(),
                    previousNet, newNet, outcome, null, List.copyOf(notes), parts);
        }

        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
        Map<String, String> beforeAll = changeSnapshot(shipment, previousNet);
        beforeAll.putAll(moneySnapshot(stored, lines, (ShipmentPayment) null, List.of(), items));
        stored.setOdaCharge(fresh.getOdaCharge());
        stored.setGstAmount(fresh.getGstAmount());
        stored.setRoundOff(fresh.getRoundOff());
        stored.setNetAmount(newNet);
        chargeRepository.save(stored);
        shipment.setUpdatedAt(Instant.now());
        Shipment saved = shipmentRepository.save(shipment);
        Map<String, String> afterAll = changeSnapshot(saved, newNet);
        afterAll.putAll(moneySnapshot(stored, lines, (ShipmentPayment) null, List.of(), items));
        logChanges(companyId, id, beforeAll, afterAll, ShipmentFieldChange.RECALC_CHARGES);

        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", number);
        details.put("recalculated", "ODA charge only, from today's ODA rates");
        details.put("odaCharge", plain(oda.amount()));
        details.put("previousNetAmount", plain(previousNet));
        details.put("netAmount", plain(newNet));
        if (blankToNull(reason) != null) {
            details.put("reason", reason.trim());
        }
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id, details);
        log.info("Shipment {} ({}) ODA recalculated, net {} -> {} in company {} by {}", number, id, previousNet, newNet,
                companyId, currentActor());
        return new ChargeRecalculation(id, number, saved.getBookingDate(), saved.getStatus().name(), previousNet, newNet,
                ChargeRecalculation.CHANGED, null, List.copyOf(notes), parts);
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public ChargeRecalculation recalculateForRoundOff(UUID id, boolean apply, String reason) {
        // A booking from before bookings carried the customer's GST has none: its invoice adds it. That stays as it is here.
        boolean withoutGst = chargeRepository.findByShipmentIdWithinCompany(id, requireCompany())
                .map(c -> nz(c.getGstAmount()).signum() == 0).orElse(false);
        if (!withoutGst) {
            return roundOffOnly(id, apply, reason);
        }
        WITHOUT_GST.set(Boolean.TRUE);
        try {
            return roundOffOnly(id, apply, reason);
        } finally {
            WITHOUT_GST.remove();
        }
    }

    /** Set while {@link #recalculateForRoundOff} prices a booking that was charged no GST; null otherwise. */
    private static final ThreadLocal<Boolean> WITHOUT_GST = new ThreadLocal<>();

    private ChargeRecalculation roundOffOnly(UUID id, boolean apply, String reason) {
        ChargeRecalculation now = recalculateCreditCharges(id, false, null);
        if (!ChargeRecalculation.CHANGES.equals(now.outcome())) {
            return now;
        }
        BigDecimal before = weightBeforeRoundOff(loadOrThrow(id, requireCompany()));
        if (before == null) {
            return leftAlone(now, "Its weight was not rounded off. Its price differs for another reason: choose Everything to change it.");
        }
        ChargeRecalculation unrounded = ChargeableWeightCalculator.beforeRoundOff(before, () -> recalculateCreditCharges(id, false, null));
        // At the same total only the round-off may explain a charge that differs, never a new rate.
        if (sameAmount(now.newNet(), now.previousNet()) && !ChargeRecalculation.UNCHANGED.equals(unrounded.outcome())) {
            return leftAlone(now, "Same total, but its rates or charges changed for another reason: choose Everything to change them.");
        }
        if (!sameAmount(unrounded.newNet(), now.previousNet())) {
            return leftAlone(now, ("Rates or charges also changed since it was booked: today they give %s on its old weight of %s kg, "
                    + "booked at %s. Choose Everything to change it.").formatted(unrounded.newNet() == null ? "no price" : plain(unrounded.newNet()),
                    plain(before), now.previousNet() == null ? "no amount" : plain(now.previousNet())));
        }
        ChargeRecalculation result = apply ? recalculateCreditCharges(id, true, reason) : now;
        List<String> notes = new java.util.ArrayList<>(result.notes());
        if (notes.stream().noneMatch(n -> n.startsWith("Chargeable weight rounded up"))) {   // already rounded on the shipment
            notes.add(0, "Chargeable weight rounded up from %s to %s kg.".formatted(plain(before), plain(ChargeableWeightCalculator.roundUp(before))));
        }
        return new ChargeRecalculation(id, result.shipmentNumber(), result.bookingDate(), result.status(), result.previousNet(),
                result.newNet(), result.outcome(), result.message(), List.copyOf(notes), result.parts());
    }

    private static ChargeRecalculation leftAlone(ChargeRecalculation r, String why) {
        return new ChargeRecalculation(r.shipmentId(), r.shipmentNumber(), r.bookingDate(), r.status(), r.previousNet(),
                r.previousNet(), ChargeRecalculation.SKIPPED, why, List.of(), List.of());
    }

    /**
     * A parcel's chargeable weight as it was before the round-off: still on the shipment, or the higher of its actual and
     * volumetric weight once the shipment's own was rounded. Null for a document, and when the round-off did not change it.
     */
    private BigDecimal weightBeforeRoundOff(Shipment s) {
        BigDecimal saved = s.getChargeableWeight();
        if (saved == null || isDocument(s.getPackageTypeId(), s.getShipmentType())) {
            return null;
        }
        if (ChargeableWeightCalculator.roundUp(saved).compareTo(saved) != 0) {
            return saved;
        }
        BigDecimal own = ChargeableWeightCalculator.calculate(nz(s.getActualWeight()), nz(s.getVolumetricWeight()));
        return own.compareTo(saved) != 0 && ChargeableWeightCalculator.roundUp(own).compareTo(saved) == 0 ? own : null;
    }

    /**
     * The charges side by side, as the Account MIS splits them: the Charges Master lines out of Other Charges, the
     * customer's fuel line with the fuel. A charge that is 0 on both sides is left out; Freight, GST and Net always show.
     */
    static List<ChargePart> chargeParts(ShipmentCharge before,
                                        List<com.courier.modules.charge.application.BookingChargeService.Line> beforeLines,
                                        ShipmentCharge after,
                                        List<com.courier.modules.charge.application.BookingChargeService.Line> afterLines) {
        Map<String, String> labels = new java.util.LinkedHashMap<>();
        Map<String, BigDecimal> b = new java.util.HashMap<>();
        Map<String, BigDecimal> a = new java.util.HashMap<>();
        partsOf(before, beforeLines, labels, b);
        if (after != null) {
            partsOf(after, afterLines, labels, a);
        }
        java.util.Set<String> always = java.util.Set.of("FREIGHT", "GST", "NET");
        List<ChargePart> parts = new java.util.ArrayList<>();
        List<Map.Entry<String, String>> ordered = new java.util.ArrayList<>(labels.entrySet());
        ordered.sort(java.util.Comparator.comparingInt(e -> partRank(e.getKey())));
        for (Map.Entry<String, String> e : ordered) {
            BigDecimal was = b.get(e.getKey());
            BigDecimal now = after == null ? null : a.getOrDefault(e.getKey(), BigDecimal.ZERO);
            if (!always.contains(e.getKey()) && nz(was).signum() == 0 && nz(now).signum() == 0) {
                continue;
            }
            parts.add(new ChargePart(e.getKey(), e.getValue(), money(nz(was)), now == null ? null : money(now)));
        }
        return List.copyOf(parts);
    }

    private static final List<String> PARTS_BEFORE_LINES = List.of("FREIGHT", "ODA", "FOV", "FUEL", "HANDLING_RATE");
    private static final List<String> PARTS_AFTER_LINES = List.of("OTHER_TYPED", "COD_CHARGE", "APPOINTMENT_DELIVERY",
            "DOOR_DELIVERY", "TO_PAY_CHARGE", "DISCOUNT", "GST", "ROUND_OFF", "NET");

    /** Freight and the rate-card charges first, then the Charges Master lines in their own order, then the totals. */
    private static int partRank(String code) {
        int i = PARTS_BEFORE_LINES.indexOf(code);
        if (i >= 0) {
            return i;
        }
        i = PARTS_AFTER_LINES.indexOf(code);
        if (i >= 0) {
            return 1000 + i;
        }
        try {
            return 100 + com.courier.modules.charge.domain.BookingChargeCode.valueOf(code).ordinal();
        } catch (IllegalArgumentException e) {
            return 999;
        }
    }

    private static void partsOf(ShipmentCharge c, List<com.courier.modules.charge.application.BookingChargeService.Line> lines,
                                Map<String, String> labels, Map<String, BigDecimal> into) {
        java.util.function.BiConsumer<String[], BigDecimal> add = (key, amount) -> {
            labels.putIfAbsent(key[0], key[1]);
            into.merge(key[0], nz(amount), BigDecimal::add);
        };
        List<com.courier.modules.charge.application.BookingChargeService.Line> safe = lines == null ? List.of() : lines;
        add.accept(new String[] {"FREIGHT", "Freight"}, c.getFreight());
        add.accept(new String[] {"ODA", "ODA"}, c.getOdaCharge());
        add.accept(new String[] {"FOV", "FOV / Insurance"}, c.getInsuranceCharge());
        add.accept(new String[] {"FUEL", "Fuel Surcharge"}, c.getFuelCharge());
        add.accept(new String[] {"HANDLING_RATE", "Handling (rate card)"}, c.getHandlingCharge());
        for (com.courier.modules.charge.application.BookingChargeService.Line l : safe) {
            if (l.code() == com.courier.modules.charge.domain.BookingChargeCode.COD) {
                continue;   // the COD charge column below
            }
            add.accept(new String[] {l.code().name(), l.code() == com.courier.modules.charge.domain.BookingChargeCode.FUEL
                    ? "Fuel Surcharge" : l.code().label()}, l.amount());
        }
        add.accept(new String[] {"OTHER_TYPED", "Other Charges (typed)"}, typedOtherCharges(c, safe));
        add.accept(new String[] {"COD_CHARGE", "COD Charge"}, c.getCodCharge());
        add.accept(new String[] {"APPOINTMENT_DELIVERY", "Appointment Delivery"}, c.getAppointmentDeliveryCharge());
        add.accept(new String[] {"DOOR_DELIVERY", "Door Delivery"}, c.getDoorDeliveryCharge());
        add.accept(new String[] {"TO_PAY_CHARGE", "To-Pay Charge"}, c.getToPayCharge());
        add.accept(new String[] {"DISCOUNT", "Discount"}, nz(c.getDiscountAmount()).negate());
        add.accept(new String[] {"GST", "GST"}, c.getGstAmount());
        add.accept(new String[] {"ROUND_OFF", "Round Off"}, c.getRoundOff());
        add.accept(new String[] {"NET", "Net Amount"}, c.getNetAmount());
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static UpdateShipmentCommand pinCharges(UpdateShipmentCommand c, ShipmentCharge stored) {
        return new UpdateShipmentCommand(c.expectedVersion(), c.pickupPincode(), c.deliveryPincode(),
                c.senderName(), c.senderAddress(), c.senderContact(), c.receiverName(), c.receiverAddress(),
                c.receiverContact(), c.serviceTypeId(), c.packageTypeId(), c.paymentModeId(), c.shipmentType(),
                c.bookingDate(), c.declaredValue(), c.numberOfPackages(), c.remarks(),
                stored.getOtherCharges(), stored.getOdaCharge(), c.freightFactorOverride(), c.items(),
                c.actualWeight(), c.length(), c.width(), c.height(), c.invoiceValue(), c.ewayBill(),
                c.destinationAreaId(), stored.getRatePerKgOverride(), c.appointmentDelivery(),
                c.appointmentDate(), c.appointmentTimeSlot(), stored.getAppointmentDeliveryCharge(),
                c.insuranceApplicable(), c.deliveryType(), stored.getDoorDeliveryCharge());
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Shipment updateRatePerKg(UUID id, Long expectedVersion, BigDecimal ratePerKg) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireCurrentVersion(shipment, expectedVersion);
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", id));
        ShipmentCharge recalculated = recalculateAtRate(shipment, stored, companyId, ratePerKg, true);

        BigDecimal previousNet = stored.getNetAmount();
        copyChargeValues(recalculated, stored);
        chargeRepository.save(stored);

        log.info("Shipment {} ({}) Rate/KG set to {} by {}", shipment.getShipmentNumber(), id,
                recalculated.getRatePerKgOverride(), currentActor());
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id,
                Map.of("shipmentNumber", shipment.getShipmentNumber(),
                        "ratePerKg", recalculated.getRatePerKgOverride().toPlainString(),
                        "previousNetAmount", String.valueOf(previousNet),
                        "netAmount", stored.getNetAmount().toPlainString()));
        return shipmentRepository.save(shipment);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public Shipment setForwarderNumber(UUID id, String forwarderNumber) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("Shipment %s is cancelled; its forwarding number cannot be changed."
                    .formatted(shipment.getShipmentNumber()));
        }
        String value = forwarderNumber == null ? "" : forwarderNumber.trim();
        if (value.length() > 60) {
            throw new BusinessRuleException("The forwarding number can be at most 60 characters.");
        }
        String next = value.isEmpty() ? null : value;
        String previous = shipment.getForwarderNumber();
        if (java.util.Objects.equals(previous, next)) {
            return shipment;
        }
        shipment.setForwarderNumber(next);
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", shipment.getShipmentNumber());
        details.put("forwarderNumber", next == null ? "removed" : next);
        if (previous != null) {
            details.put("previousForwarderNumber", previous);
        }
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id, details);
        log.info("Shipment {} ({}) forwarding number set by {}", shipment.getShipmentNumber(), id, currentActor());
        return shipmentRepository.save(shipment);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public List<ShipmentItem> setDescription(UUID id, String description) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireDeskOwnBranch(shipment);
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("Shipment %s is cancelled; its description cannot be changed."
                    .formatted(shipment.getShipmentNumber()));
        }
        String next = description == null ? "" : description.trim().replaceAll("\\s+", " ");
        if (next.isEmpty()) {
            throw new BusinessRuleException("Enter the description.");
        }
        if (next.length() > 150) {
            throw new BusinessRuleException("The description can be at most 150 characters.");
        }
        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
        if (items.isEmpty()) {
            throw new BusinessRuleException("Shipment %s has no items to describe.".formatted(shipment.getShipmentNumber()));
        }
        String previous = items.stream().map(ShipmentItem::getItemName).distinct().collect(Collectors.joining(", "));
        if (previous.equals(next)) {
            return items;
        }
        items.forEach(i -> i.setItemName(next));
        List<ShipmentItem> saved = itemRepository.saveAll(items);
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", shipment.getShipmentNumber());
        details.put("description", next);
        details.put("previousDescription", previous);
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id, details);
        log.info("Shipment {} ({}) description changed by {}", shipment.getShipmentNumber(), id, currentActor());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public ShipmentCharges previewRatePerKg(UUID id, BigDecimal ratePerKg) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", id));
        ShipmentCharge preview = recalculateAtRate(shipment, stored, companyId, ratePerKg, false);
        List<com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator.Line> lines =
                applicableChargesCalculator.resolve(shipment.getServiceTypeId(), shipment.getChargeableWeight(),
                        shipment.getActualWeight(), shipment.getNumberOfPackages(),
                        shipment.getBookingBranchId(), shipment.getDeliveryBranchId(), preview.getFreight());
        return new ShipmentCharges(preview, resolveRouteCode(preview), resolveRateCode(preview), lines);
    }

    /** A fresh, unsaved charge for {@code shipment} at {@code ratePerKg} — every other input
     *  (other/ODA/appointment/door/To-Pay charges, insurance, weights) is the booked value. */
    private ShipmentCharge recalculateAtRate(Shipment shipment, ShipmentCharge stored, UUID companyId,
                                             BigDecimal ratePerKg, boolean markShipment) {
        if (!shipment.isEditable()) {
            throw new BusinessRuleException("Rate/KG can only be changed while shipment %s is BOOKED."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (ratePerKg == null || ratePerKg.signum() <= 0) {
            throw new BusinessRuleException("Rate/KG must be greater than zero.");
        }
        if (paymentModeService.getById(shipment.getPaymentModeId()).isFreeOfCost()) {
            throw new BusinessRuleException("Shipment %s is free of cost (FOC): it has no rate. Change its payment mode first."
                    .formatted(shipment.getShipmentNumber()));
        }
        return recalculate(shipment, stored, companyId, shipment.getPaymentModeId(),
                ratePerKg.setScale(2, java.math.RoundingMode.HALF_UP), stored.getToPayCharge(), markShipment);
    }

    /** A fresh, unsaved charge for {@code shipment} priced under {@code paymentModeId}, with an
     *  explicit Rate/KG override (null keeps the slab rate) and To-Pay charge. {@code markShipment}: the charge is
     *  written, so the shipment's default-rate mark follows what priced it now (false for a preview). */
    private ShipmentCharge recalculate(Shipment shipment, ShipmentCharge stored, UUID companyId,
                                       UUID paymentModeId, BigDecimal ratePerKgOverride,
                                       BigDecimal toPayCharge, boolean markShipment) {
        if (shipment.isForPartnerCarrier()) {
            throw new BusinessRuleException("Shipment %s is booked with %s at its price. Cancel it and book again to change it."
                    .formatted(shipment.getShipmentNumber(), shipment.getCarrierServiceName()));
        }
        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
        WeightSummary weight = chargedWeight(shipment);
        BigDecimal chargeableWeight = weight.chargeableWeight();
        FreightCalculationResult freightCalc = freightCalculationService.calculate(
                shipment.getBookingBranchId(), shipment.getDeliveryPincode(), shipment.getDestinationAreaId(),
                chargeableWeight, shipment.getBusinessCustomerId(), shipment.getDeclaredValue(),
                new FreightCalculationService.TariffInput(shipment.getServiceTypeId(), shipment.getPackageTypeId(),
                        totalQuantity(items), shipment.getBookingDate(), shipment.getPickupPincode(), shipment.isReturnPickup()));
        if (freightCalc.ratePending() && ratePerKgOverride == null) {
            throw new RateNotFoundException(freightCalc.ratePendingReason());
        }
        if (markShipment) {
            shipment.setChargeableWeight(chargeableWeight);
            shipment.setMinWeightApplied(weight.minWeightApplied());
            shipment.setDefaultRate(freightCalc.defaultRate());
            shipment.setRatePending(false);   // priced: from the rate card, or at the Rate/KG typed
        }
        PricingResult priced = priceIt(shipment.getBusinessCustomerId(), shipment.getBookingBranchId(), null,
                shipment.getPickupPincode(), shipment.getDeliveryPincode(), shipment.getServiceTypeId(),
                shipment.getPackageTypeId(), paymentModeId, chargeableWeight,
                shipment.getDeclaredValue(), shipment.getBookingDate(), stored.getAppliedFreightFactor(),
                shipment.getActualWeight(), totalQuantity(items));
        com.courier.modules.company.domain.Branch bookingBranch =
                branchService.getById(shipment.getBookingBranchId());
        ShipmentCharge fresh = toCharge(priced, stored.getOtherCharges(), stored.getOdaCharge(), bookingBranch,
                freightCalc, ratePerKgOverride,
                stored.getAppointmentDeliveryCharge(), shipment.isInsuranceApplicable(),
                stored.getDoorDeliveryCharge(), toPayCharge, stored.getCodCharge(), shipment.getInvoiceValue());
        fresh.setShipmentId(shipment.getId());
        fresh.setCompanyId(companyId);
        return fresh;
    }

    // ------------------------------------------------------- payment mode switch

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Shipment changePaymentMode(UUID id, Long expectedVersion, UUID paymentModeId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireCurrentVersion(shipment, expectedVersion);
        requireSwitchableStatus(shipment);
        PaymentMode current = paymentModeService.getById(shipment.getPaymentModeId());
        PaymentMode target = paymentModeService.getById(paymentModeId);
        requireSwitchable(current, target);
        if (shipmentPaymentService.walletUntouched(id, companyId)) {
            throw new BusinessRuleException("Shipment %s was paid by Razorpay or QR/UPI; its payment mode cannot be changed."
                    .formatted(shipment.getShipmentNumber()));
        }

        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", id));
        ShipmentCharge recalculated = recalculate(shipment, stored, companyId, target.getId(),
                stored.getRatePerKgOverride(), toPayChargeFor(target), true);

        BigDecimal previousNet = stored.getNetAmount();
        String number = shipment.getShipmentNumber();
        boolean arrived = arrivedAtDeliveryBranch(shipment);
        String direction;
        if (target.isCollectAtBooking()) {
            // TO_PAY -> PAID. A delivery branch it reached was debited the TO_PAY freight on arrival:
            // credit that back (the ledger says whether there is one), since the booking branch pays it now.
            walletService.refundToPayReceiptDebit(new ShipmentReversalCommand(number,
                    "Shipment " + number + " changed TO_PAY to PAID"));
            // Debit now, inside this transaction, so a short balance refuses the whole switch
            // instead of leaving a PAID shipment undebited.
            requireSufficientBalance(shipment.getBookingBranchId(), recalculated.getNetAmount());
            walletService.debitForBooking(new BookingDebitCommand(shipment.getBookingBranchId(),
                    recalculated.getNetAmount(), number,
                    "Freight for shipment " + number + " (changed TO_PAY to PAID)"));
            direction = "debited";
        } else {
            // PAID -> TO_PAY: give back exactly what the ledger says was debited.
            walletService.refundBookingDebit(new ShipmentReversalCommand(number,
                    "Shipment " + number + " changed PAID to TO_PAY"));
            // A TO_PAY shipment earns its booking-branch commission at delivery; the one a PAID shipment
            // earned on arrival comes back, unless the delivery commissions already ran (they won't again).
            if (!shipment.isCommissionCredited()) {
                walletService.reverseBookingCommission(new ShipmentReversalCommand(number,
                        "Shipment " + number + " changed PAID to TO_PAY: commission is earned at delivery"));
            }
            // Already at its delivery branch: that branch owes the TO_PAY freight now, as it would have on arrival.
            UUID deliveryBranch = arrived ? toPayBranch(shipment) : null;
            if (deliveryBranch != null) {
                walletService.debitForToPayReceivedAtBranch(new CodDeliveryDebitCommand(deliveryBranch,
                        recalculated.getNetAmount(), number,
                        "TO_PAY received at branch for shipment " + number + " (changed PAID to TO_PAY)"));
            }
            direction = "refunded";
        }

        copyChargeValues(recalculated, stored);
        chargeRepository.save(stored);
        // TO_PAY -> PAID after arrival: the commission a PAID shipment earns on arrival, which it missed
        // being TO_PAY then. Not when the delivery commissions already credited it.
        if (target.isCollectAtBooking() && arrived && !shipment.isCommissionCredited()) {
            publishInScanCommissionIfEarned(shipment, companyId, stored);
        }
        shipment.setPaymentModeChangedFromId(current.getId());
        shipment.setPaymentModeChangedAt(Instant.now());
        shipment.setPaymentModeChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
        shipment.setPaymentModeId(target.getId());
        Shipment saved = shipmentRepository.save(shipment);

        log.info("Shipment {} ({}) payment mode {} -> {} by {}, wallet {}", saved.getShipmentNumber(), id,
                current.getName(), target.getName(), currentActor(), direction);
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id,
                Map.of("shipmentNumber", saved.getShipmentNumber(),
                        "paymentModeFrom", current.getName(), "paymentModeTo", target.getName(),
                        "previousNetAmount", String.valueOf(previousNet),
                        "netAmount", stored.getNetAmount().toPlainString()));
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public com.courier.modules.shipment.api.dto.PaymentModeChangeResponse paymentModeChangeOptions(UUID id) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        PaymentMode current = paymentModeService.getById(shipment.getPaymentModeId());
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        BigDecimal balance = walletService.getForBranch(shipment.getBookingBranchId()).getAvailableBalance();

        List<com.courier.modules.shipment.api.dto.PaymentModeChangeResponse.Target> targets = new ArrayList<>();
        UUID deliveryBranch = arrivedAtDeliveryBranch(shipment) ? toPayBranch(shipment) : null;
        BigDecimal deliveryBalance = deliveryBranch == null ? BigDecimal.ZERO
                : walletService.getForBranch(deliveryBranch).getAvailableBalance();
        if (switchableStatus(shipment) && stored != null && (current.isCollectAtBooking() || isToPay(current))
                && !shipmentPaymentService.walletUntouched(id, companyId)) {
            for (PaymentMode candidate : paymentModeService.search(com.courier.modules.master.domain.MasterDataCriteria.of(
                    companyId, java.util.Set.of(com.courier.modules.master.domain.MasterStatus.ACTIVE), null),
                    org.springframework.data.domain.Pageable.unpaged()).getContent()) {
                if (!candidate.isActive() || candidate.getId().equals(current.getId())
                        || !isSwitchPair(current, candidate)) {
                    continue;
                }
                ShipmentCharge fresh;
                try {
                    fresh = recalculate(shipment, stored, companyId, candidate.getId(),
                            stored.getRatePerKgOverride(), toPayChargeFor(candidate), false);
                } catch (BusinessRuleException e) {
                    // Pricing config for this lane is gone since booking — the switch can't be
                    // priced, so don't offer it (the Track page must still load).
                    log.warn("Payment mode switch of shipment {} to {} not offered: {}",
                            shipment.getShipmentNumber(), candidate.getName(), e.getMessage());
                    continue;
                }
                boolean debit = candidate.isCollectAtBooking();
                // A debit moves the new net; a credit moves what the ledger holds, which is the
                // booked net for a normally-debited shipment.
                BigDecimal walletAmount = debit ? fresh.getNetAmount() : stored.getNetAmount();
                // At its delivery branch already: that branch gets its TO_PAY debit (the stored net)
                // back on a switch to PAID, or is debited the new net on a switch to TO_PAY.
                BigDecimal deliveryAmount = deliveryBranch == null ? null
                        : debit ? stored.getNetAmount() : fresh.getNetAmount();
                boolean sufficient = debit ? balance.compareTo(walletAmount) >= 0
                        : deliveryAmount == null || deliveryBalance.compareTo(deliveryAmount) >= 0;
                targets.add(new com.courier.modules.shipment.api.dto.PaymentModeChangeResponse.Target(
                        candidate.getId(), candidate.getName(), debit ? "DEBIT" : "CREDIT",
                        fresh.getNetAmount(), walletAmount, sufficient, deliveryBranch, deliveryAmount));
            }
        }
        String fromName = shipment.getPaymentModeChangedFromId() == null ? null
                : paymentModeService.getById(shipment.getPaymentModeChangedFromId()).getName();
        return new com.courier.modules.shipment.api.dto.PaymentModeChangeResponse(
                current.getId(), current.getName(), !targets.isEmpty(),
                stored == null ? null : stored.getNetAmount(), balance,
                shipment.getPaymentModeChangedAt() != null, fromName,
                shipment.getPaymentModeChangedAt(), targets);
    }

    private static boolean isToPay(PaymentMode mode) {
        return mode.isCollectAtDelivery() && !mode.isCashOnDelivery() && !mode.isRequiresCreditAccount();
    }

    /**
     * Any status but cancelled (its wallet entries were already reversed) and on its way back to the
     * sender (an RTO's money is settled by the return flow). Money already moved for the old payment mode
     * is reversed and charged for the new one — see changePaymentMode.
     */
    private static boolean switchableStatus(Shipment shipment) {
        return shipment.getStatus() != ShipmentStatus.CANCELLED && !shipment.isRto();
    }

    private static void requireSwitchableStatus(Shipment shipment) {
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("Shipment %s is cancelled; its payment mode cannot be changed."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (shipment.isRto()) {
            throw new BusinessRuleException("Shipment %s is returning to the sender; its payment mode cannot be changed."
                    .formatted(shipment.getShipmentNumber()));
        }
    }

    /** It reached its final delivery branch, where TO_PAY's freight is debited and PAID's commission credited. */
    private static boolean arrivedAtDeliveryBranch(Shipment shipment) {
        return shipment.getStatus() == ShipmentStatus.IN_SCAN
                || shipment.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY
                || shipment.getStatus() == ShipmentStatus.DELIVERED;
    }

    /**
     * The branch a TO_PAY shipment's freight is debited from on arrival: its delivery branch, or its booking
     * branch for a local delivery. None for a Direct Company Delivery, which has no delivery branch to debit.
     */
    private static UUID toPayBranch(Shipment shipment) {
        if (shipment.getDeliveryBranchId() != null) {
            return shipment.getDeliveryBranchId();
        }
        return shipment.getManifestId() == null ? shipment.getBookingBranchId() : null;
    }

    private static boolean isSwitchPair(PaymentMode from, PaymentMode to) {
        return (from.isCollectAtBooking() && isToPay(to)) || (isToPay(from) && to.isCollectAtBooking());
    }

    private static void requireSwitchable(PaymentMode from, PaymentMode to) {
        if (!isSwitchPair(from, to)) {
            throw new BusinessRuleException(
                    "Payment mode can only be switched between PAID and TO_PAY (from %s to %s)."
                            .formatted(from.getName(), to.getName()));
        }
    }

    /** Copies every computed money/commission field of {@code from} onto the managed {@code to}. */
    private static void copyChargeValues(ShipmentCharge from, ShipmentCharge to) {
        to.setFreight(from.getFreight());
        to.setFuelCharge(from.getFuelCharge());
        to.setHandlingCharge(from.getHandlingCharge());
        to.setOdaCharge(from.getOdaCharge());
        to.setInsuranceCharge(from.getInsuranceCharge());
        to.setApplicableCharges(from.getApplicableCharges());
        to.setGstAmount(from.getGstAmount());
        to.setDiscountAmount(from.getDiscountAmount());
        to.setRoundOff(from.getRoundOff());
        to.setOtherCharges(from.getOtherCharges());
        to.setAppointmentDeliveryCharge(from.getAppointmentDeliveryCharge());
        to.setDoorDeliveryCharge(from.getDoorDeliveryCharge());
        to.setToPayCharge(from.getToPayCharge());
        to.setCommissionOnBasicFreight(from.getCommissionOnBasicFreight());
        to.setBranchCommissionOnOtherAmount(from.getBranchCommissionOnOtherAmount());
        to.setCompanyCommissionOnBasicFreight(from.getCompanyCommissionOnBasicFreight());
        to.setTotalCommission(from.getTotalCommission());
        to.setNetAmount(from.getNetAmount());
        to.setMatchedRouteId(from.getMatchedRouteId());
        to.setMatchedRateId(from.getMatchedRateId());
        to.setAppliedFreightFactor(from.getAppliedFreightFactor());
        to.setRatePerKgOverride(from.getRatePerKgOverride());
    }

    // --------------------------------------------------------------------- reads

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(TRACKERS)
    public Shipment getById(UUID id) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(id, companyId);
        Shipment shipment = loadOrThrow(id, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return shipment;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(TRACKERS)
    public Shipment getByTrackingNumber(String trackingNumber) {
        UUID companyId = requireCompany();
        Shipment shipment = findByTrackingOrPackageId(companyId, trackingNumber)
                .or(() -> byForwarderNumber(companyId, trackingNumber))
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, trackingNumber));
        if (!ownDeliveryOrNotDeliveryPerson(shipment.getId(), companyId) || !touchesOwnBranchIfCreatedRole(shipment)) {
            throw new ResourceNotFoundException(ENTITY, trackingNumber);
        }
        return shipment;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> bulkTrack(Collection<String> numbers) {
        denyDeliveryPerson();
        List<Shipment> found = new ArrayList<>(shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(
                requireCompany(), numbers));
        Set<UUID> seen = found.stream().map(Shipment::getId).collect(Collectors.toCollection(HashSet::new));
        for (Shipment s : shipmentRepository.findAllByCompanyIdAndForwarderNumberIn(requireCompany(), numbers)) {
            if (seen.add(s.getId())) found.add(s);
        }
        if (!createdRoleOnly()) {
            return found;
        }
        // A created role's numbers that belong to another branch read as unknown, like any number we do not have.
        UUID own = userLookup.branchOf(SecurityUtils.requireCurrentUser().userId(), requireCompany()).orElse(null);
        return own == null ? List.of() : found.stream().filter(s -> ShipmentBranchGuard.touches(s, own)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DeliveryAssignment getDeliveryAssignment(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipmentId, companyId);
        return deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public String getDeliveryPerson(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipmentId, companyId);
        return shipmentRepository.findDeliveryPerson(TimeOrderedUuid.toBytes(shipmentId), TimeOrderedUuid.toBytes(companyId))
                .stream().filter(Objects::nonNull).findFirst().orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DeliveryHolders getDeliveryHolders(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipmentId, companyId);
        return shipmentRepository.findDeliveryHolders(TimeOrderedUuid.toBytes(shipmentId), TimeOrderedUuid.toBytes(companyId))
                .stream().findFirst()
                .map(r -> new DeliveryHolders((String) r[0], (String) r[1], (String) r[2]))
                .orElse(new DeliveryHolders(null, null, null));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('SHIPMENT_READ')" + OpsMenuAccess.SHIPMENT_LIST)
    public Page<Shipment> search(ShipmentCriteria criteria, Pageable pageable) {
        denyDeliveryPerson();
        return shipmentRepository.findAll(buildSpecification(criteria), pageable);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public ShipmentSummaryStats summaryStats(ShipmentCriteria criteria) {
        denyDeliveryPerson();
        return ShipmentReportTotals.summary(shipmentRepository.totalsOf(buildSpecification(criteria)));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<BranchCommissionSummary> commissionSummary(ShipmentCriteria criteria) {
        denyDeliveryPerson();
        return ShipmentReportTotals.commission(shipmentRepository.totalsOf(buildSpecification(criteria)));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<BranchPerformanceSummary> branchPerformance(ShipmentCriteria criteria) {
        denyDeliveryPerson();
        return ShipmentReportTotals.performance(shipmentRepository.totalsOf(buildSpecification(criteria)));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<VendorAuditRow> vendorAudit(ShipmentCriteria criteria) {
        denyDeliveryPerson();
        Specification<Shipment> filter = buildSpecification(criteria);
        List<ShipmentTotals> totals = shipmentRepository.totalsOf(filter);
        Map<UUID, PaymentMode> paymentModes = totals.stream()
                .map(ShipmentTotals::paymentModeId).distinct()
                .collect(Collectors.toMap(id -> id, paymentModeService::getById));
        return ShipmentReportTotals.vendorAudit(totals, shipmentRepository.piecesOf(filter), paymentModes,
                branchService::drsChargePerQtyOf);
    }

    /** Shared by {@link #search} and {@link #summaryStats} — see the class-level note on
     *  {@code ShipmentCriteria.deliveredDateFrom}/{@code deliveredDateTo} for why this can't
     *  live entirely inside {@link ShipmentSpecifications}. */
    private Specification<Shipment> buildSpecification(ShipmentCriteria criteria) {
        ShipmentCriteria safe = criteria == null ? ShipmentCriteria.none() : criteria;
        var spec = ShipmentSpecifications.matching(safe);
        if (safe.deliveredDateFrom() != null || safe.deliveredDateTo() != null) {
            Instant from = safe.deliveredDateFrom() != null
                    ? safe.deliveredDateFrom().atStartOfDay(ZoneOffset.UTC).toInstant() : Instant.EPOCH;
            Instant to = safe.deliveredDateTo() != null
                    ? safe.deliveredDateTo().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant() : Instant.now();
            List<UUID> deliveredIds = deliveryAssignmentRepository.findShipmentIdsDeliveredBetween(from, to);
            spec = spec.and((root, query, cb) -> deliveredIds.isEmpty()
                    ? cb.disjunction() : root.get("id").in(deliveredIds));
        }
        return spec.and(ownBranchScope());
    }

    /** A branch-bound caller (not a company/platform admin) only sees shipments their own
     *  branch booked, delivers, holds right now, or is next in line for. */
    private Specification<Shipment> ownBranchScope() {
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return (root, query, cb) -> cb.conjunction();
        }
        // A created-role caller is let into search by an OPS_* tick and usually lacks the user admin read that
        // UserService.getById checks, so their branch comes from the unsecured lookup port; built-in callers as before.
        // Customer Service too: from head office it has no branch, which getById answers with "not found".
        UUID ownBranchId = CreatedRoles.onlyCreatedRoles(caller) || BookingDeskAccess.companyWideWhenUnplaced(caller)
                ? userLookup.branchOf(caller.userId(), requireCompany()).orElse(null)
                : userService.getById(caller.userId()).getBranchId();
        if (ownBranchId == null && CreatedRoles.onlyCreatedRoles(caller)) {
            return (root, query, cb) -> cb.disjunction(); // a created role with no branch sees nothing, never everything
        }
        if (ownBranchId == null) {
            return (root, query, cb) -> cb.conjunction();
        }
        return (root, query, cb) -> cb.or(
                cb.equal(root.get("bookingBranchId"), ownBranchId),
                cb.equal(root.get("deliveryBranchId"), ownBranchId),
                cb.equal(root.get("currentLocationId"), ownBranchId),
                cb.equal(root.get("nextLocationId"), ownBranchId));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, BigDecimal> netAmountsFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return chargeRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, ShipmentCharge::getNetAmount));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, List<ShipmentItem>> itemsFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return itemRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.groupingBy(ShipmentItem::getShipmentId));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, ShipmentCharge> chargesFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return chargeRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, c -> c));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, Instant> deliveredAtFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return deliveryAssignmentRepository.findByShipmentIdIn(shipmentIds).stream()
                .filter(a -> a.getDeliveredAt() != null)
                .collect(Collectors.toMap(DeliveryAssignment::getShipmentId, DeliveryAssignment::getDeliveredAt));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, Instant> receivedAtFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return historyRepository
                .findAllByCompanyIdAndShipmentIdInAndStatus(requireCompany(), shipmentIds, ShipmentStatus.IN_SCAN)
                .stream()
                .collect(Collectors.toMap(ShipmentStatusHistory::getShipmentId, ShipmentStatusHistory::getChangedAt,
                        (a, b) -> a.isAfter(b) ? a : b));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, String> invoiceNumbersFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return ewayBillService.findLatestForShipments(shipmentIds).entrySet().stream()
                .filter(e -> e.getValue().invoiceNumber() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().invoiceNumber()));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, DeliveryPlace> deliveryPlacesFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        Map<UUID, DeliveryPlace> out = new java.util.HashMap<>();
        for (Object[] r : shipmentRepository.findDeliveryPlaces(shipmentIds.stream().map(TimeOrderedUuid::toBytes).toList())) {
            out.put(TimeOrderedUuid.fromBytes((byte[]) r[0]),
                    new DeliveryPlace(r[1] == null ? null : r[1].toString(), r[2] == null ? null : r[2].toString()));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, Handlers> handlersFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        Map<UUID, Handlers> out = new java.util.HashMap<>();
        for (Object[] r : shipmentRepository.findHandlers(shipmentIds.stream().map(TimeOrderedUuid::toBytes).toList())) {
            out.put(TimeOrderedUuid.fromBytes((byte[]) r[0]),
                    new Handlers(r[1] == null ? null : r[1].toString(), r[2] == null ? null : r[2].toString()));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, String> ewayBillNumbersFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return ewayBillService.findLatestForShipments(shipmentIds).entrySet().stream()
                .filter(e -> e.getValue().ewayBillNumber() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().ewayBillNumber()));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, List<ShipmentAsset>> podAssetsFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return shipmentAssetRepository
                .findByShipmentIdInAndAssetTypeWithinCompany(shipmentIds, ShipmentAssetType.POD, requireCompany())
                .stream()
                .collect(Collectors.groupingBy(ShipmentAsset::getShipmentId));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> findByManifestIds(Collection<UUID> manifestIds) {
        if (manifestIds.isEmpty()) return List.of();
        return shipmentRepository.findAllByCompanyIdAndManifestIdIn(requireCompany(), manifestIds);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentItem> getItems(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public ShipmentCharges getCharges(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", shipmentId));

        List<com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator.Line> applicableChargeLines =
                applicableChargesCalculator.resolve(shipment.getServiceTypeId(), shipment.getChargeableWeight(),
                        shipment.getActualWeight(), shipment.getNumberOfPackages(),
                        shipment.getBookingBranchId(), shipment.getDeliveryBranchId(), charge.getFreight());

        return new ShipmentCharges(charge, resolveRouteCode(charge), resolveRateCode(charge), applicableChargeLines);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentStatusHistory> getHistory(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentDocument> getDocuments(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return documentRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentAsset> getAssets(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentAsset> proofPhotos(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                .filter(ShipmentServiceImpl::isProofPhoto).toList();
    }

    private static boolean inAttempt(ShipmentAsset a, Instant dispatchedAt) {
        return dispatchedAt == null || (a.getCreatedAt() != null && a.getCreatedAt().isAfter(dispatchedAt));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Set<UUID> currentAttemptProofIds(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        Optional<DeliveryAssignment> assignment = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId);
        if (assignment.isEmpty()) {
            return Set.of();
        }
        Instant dispatchedAt = currentDispatchAt(shipment, companyId, assignment.get());
        return shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(ShipmentServiceImpl::isProofPhoto).filter(a -> inAttempt(a, dispatchedAt))
                .map(ShipmentAsset::getId).collect(Collectors.toSet());
    }

    /** A proof photo is a {@code POD} asset of kind {@code PROOF}; it is never the POD {@code PHOTO}. */
    private static boolean isProofPhoto(ShipmentAsset a) {
        return a.getAssetType() == ShipmentAssetType.POD && "PROOF".equals(a.getKind());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Optional<EwayBillService.EwayBillSnapshot> getEwayBill(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return ewayBillService.findLatestForShipment(shipment.getId());
    }

    // ------------------------------------------------------------------- cancel

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.SEARCH_CANCEL)
    public Shipment cancel(UUID id, String remarks) {
        return doCancel(id, remarks, false);
    }

    @Override
    @Transactional
    public Shipment cancelFromPortal(UUID id, String remarks) {
        return doCancel(id, remarks, true);
    }

    private Shipment doCancel(UUID id, String remarks, boolean fromPortal) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        if (fromPortal && shipment.getForwardState() != null) {
            throw new BusinessRuleException("This shipment has been handed to a courier and can no longer be cancelled here.");
        }

        // A delivered one too (owner, 2027-01-01), from the staff app only.
        boolean delivered = !fromPortal && shipment.getStatus() == ShipmentStatus.DELIVERED;
        if (!delivered && !shipment.getStatus().isCancellable()) {
            throw new BusinessRuleException(
                    "Shipment %s is %s and can no longer be cancelled — it has left the branch."
                            .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        if (remarks == null || remarks.isBlank()) {
            throw new BusinessRuleException("A reason is required to cancel a shipment.");
        }
        if (delivered) {
            requireDeliveredCancellable(shipment, companyId);
        }

        ShipmentStatus previous = shipment.getStatus();
        if (delivered) {
            shipment.cancelDelivered();
        } else {
            shipment.transitionTo(ShipmentStatus.CANCELLED);
        }
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.CANCELLED, remarks.trim());
        if (!delivered) {
            // A delivered parcel travelled under its number: the number is not given to another booking.
            releaseShipmentNumber(saved);
        }
        shipmentPaymentService.onShipmentCancelled(saved.getId(), companyId);

        log.info("Shipment {} ({}) cancelled in company {} by {}", saved.getShipmentNumber(),
                saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.SHIPMENT_CANCELLED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "previousStatus", previous.name()));
        ActivityContext.recordChange("Shipments", "Cancel",
                "Cancelled shipment %s: %s".formatted(saved.getShipmentNumber(), remarks.trim()),
                "Shipment", saved.getId().toString(),
                Map.of("status", previous.name()),
                Map.of("status", saved.getStatus().name(), "reason", remarks.trim()));
        eventPublisher.publishEvent(new ShipmentEvent.Cancelled(
                saved.getId(), companyId, saved.getShipmentNumber(), Instant.now()));

        return saved;
    }

    /**
     * Who may cancel a delivered shipment, and when: the Company Admin, or the manager of its branch (as for {@link
     * #undoDelivery}); not while a final invoice or a cash bill charges it, since those do not follow. A proforma drops it
     * by itself. The delivery record and POD stay; the Cancelled event reverses what booking and delivery posted.
     */
    private void requireDeliveredCancellable(Shipment shipment, UUID companyId) {
        if (!managesShipment(shipment, companyId)) {
            throw new BusinessRuleException("Only the Company Admin, or the manager of its branch, can cancel delivered shipment %s."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (editLookup == null) {
            return;
        }
        String invoice = editLookup.finalInvoiceNumber(companyId, shipment.getId());
        if (invoice != null) {
            throw new BusinessRuleException("Shipment %s is on final invoice %s. Cancel that invoice first, then cancel the shipment."
                    .formatted(shipment.getShipmentNumber(), invoice));
        }
        String bill = editLookup.cashBillNumber(companyId, shipment.getId());
        if (bill != null) {
            throw new BusinessRuleException("Shipment %s is on cash bill %s. Cancel that bill first, then cancel the shipment."
                    .formatted(shipment.getShipmentNumber(), bill));
        }
    }

    /** The Company Admin for any shipment; a Branch Manager for one their own branch is part of. */
    private boolean managesShipment(Shipment shipment, UUID companyId) {
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.hasRole(Roles.COMPANY_ADMIN)) {
            return true;
        }
        if (!caller.hasRole(Roles.BRANCH_MANAGER)) {
            return false;
        }
        UUID own = userLookup.branchOf(caller.userId(), companyId).orElse(null);
        return own != null && ShipmentBranchGuard.touches(shipment, own);
    }

    // ---------------------------------------------------------------- documents

    @Override
    @Transactional
    @PreAuthorize(WRITERS + BookingDeskAccess.OR_DESK_UPLOAD)
    public ShipmentDocument addDocument(UUID shipmentId, AddDocumentCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireDeskOwnBranch(shipment);

        ShipmentDocumentType type = parseDocumentType(command.documentType());

        ShipmentDocument document = ShipmentDocument.builder()
                .shipmentId(shipment.getId())
                .documentType(type)
                .documentName(command.documentName())
                .documentUrl(command.documentUrl())
                .remarks(command.remarks())
                .build();
        document.applyInvariants();
        ShipmentDocument saved = documentRepository.save(document);

        auditService.record(AuditAction.SHIPMENT_DOCUMENT_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "documentType", type.name()));

        return saved;
    }

    private ShipmentDocumentType parseDocumentType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessRuleException("A document type is required.");
        }
        try {
            return ShipmentDocumentType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such document type: " + raw);
        }
    }

    // ============================================================= Shipment Movement (V19)

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS + OpsMenuAccess.MANIFEST_CREATE)
    public void requireFlowType(Collection<UUID> shipmentIds, FlowType flowType) {
        UUID companyId = requireCompany();
        for (UUID shipmentId : shipmentIds) {
            Shipment shipment = loadOrThrow(shipmentId, companyId);
            if (shipment.getFlowType() != flowType) {
                throw new BusinessRuleException(
                        "Shipment %s is a %s shipment — it cannot go on a %s manifest.".formatted(
                                shipment.getShipmentNumber(), shipment.getFlowType(), flowType));
            }
        }
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.MANIFEST_CREATE)
    public Shipment attachToManifest(UUID shipmentId, UUID manifestId, UUID expectedBookingBranchId,
                                     UUID expectedDeliveryBranchId, String manifestDestinationCity) {
        return attachToManifest(shipmentId, manifestId, expectedBookingBranchId,
                expectedDeliveryBranchId, manifestDestinationCity, false);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.MANIFEST_CREATE)
    public Shipment attachToManifest(UUID shipmentId, UUID manifestId, UUID expectedBookingBranchId,
                                     UUID expectedDeliveryBranchId, String manifestDestinationCity,
                                     boolean hubTransfer) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        // In-scanned at a branch (owner, 2026-11-29): that branch may send it on to another branch on a manifest instead of
        // delivering it itself. It is re-routed: its old next stop / delivery branch is dropped and the manifest's
        // destination becomes its delivery branch below, as for a shipment's first manifest.
        boolean reroute = shipment.getStatus() == ShipmentStatus.IN_SCAN;
        if (shipment.getStatus() != ShipmentStatus.BOOKED && shipment.getStatus() != ShipmentStatus.READY_FOR_MANIFEST && !reroute) {
            throw new BusinessRuleException("Shipment %s is %s — only BOOKED, READY_FOR_MANIFEST or in-scanned shipments can be "
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus())
                    + "added to a manifest.");
        }
        if (reroute) {
            UUID here = shipment.getCurrentLocationId() != null ? shipment.getCurrentLocationId() : shipment.getDeliveryBranchId();
            if (!Objects.equals(here, expectedBookingBranchId)) {
                throw new BusinessRuleException(
                        "Shipment %s is not at this branch.".formatted(shipment.getShipmentNumber()));
            }
            if (shipment.isRto()) {
                throw new BusinessRuleException("Shipment %s is being returned to the sender: send it on its return manifest."
                        .formatted(shipment.getShipmentNumber()));
            }
            shipment.setCurrentLocationId(here);
            shipment.setNextLocationId(null);
            shipment.setDeliveryBranchId(null);
            shipment.transitionTo(ShipmentStatus.READY_FOR_MANIFEST);
        }
        // Compared against where the shipment actually is right now, not its fixed booking
        // branch — the same value for a single-leg shipment, but different once a crossing
        // shipment has advanced past its first hop (see ShipmentServiceImpl.scanOneIn).
        UUID actualPosition = shipment.getCurrentLocationId() != null
                ? shipment.getCurrentLocationId() : shipment.getBookingBranchId();

        if (shipment.getNextLocationId() == null && shipment.getDeliveryBranchId() == null) {
            // Load Sheet's normal case since delivery-branch assignment moved here: nothing
            // has decided this shipment's next stop yet, so it can't be matched by branch —
            // matched by its own resolved destination city instead. Assigning the branch for
            // real, right here, is this shipment's very first delivery-branch assignment.
            if (!Objects.equals(actualPosition, expectedBookingBranchId)) {
                throw new BusinessRuleException(
                        "Shipment %s is not at this branch.".formatted(shipment.getShipmentNumber()));
            }
            // A hub Load Sheet carries mixed destinations — the hub sorts them onward — and a
            // branch Load Sheet with no destination city is a direct "send these to this branch"
            // pick, so the city match only applies when the sheet names a destination city.
            if (!hubTransfer && manifestDestinationCity != null && !manifestDestinationCity.isBlank()) {
                if (shipment.getToCity() == null
                        || !shipment.getToCity().trim().equalsIgnoreCase(manifestDestinationCity.trim())) {
                    throw new BusinessRuleException(
                            "Shipment %s is going to %s, not %s.".formatted(
                                    shipment.getShipmentNumber(), shipment.getToCity(), manifestDestinationCity));
                }
            }
            // A hub stop is only a next stop: the real delivery branch is assigned later, by
            // the hub's own Load Sheet, once the shipment has been received there.
            if (!hubTransfer) {
                shipment.setDeliveryBranchId(expectedDeliveryBranchId);
            }
            shipment.setNextLocationId(expectedDeliveryBranchId);
        } else {
            // Already has a real next stop — a crossing hop still ahead, or a legacy row
            // booked before Load Sheet deferred branch assignment. Same lane check as ever.
            UUID actualNextStop = shipment.getNextLocationId() != null
                    ? shipment.getNextLocationId() : shipment.getDeliveryBranchId();
            if (!Objects.equals(actualPosition, expectedBookingBranchId)
                    || !Objects.equals(actualNextStop, expectedDeliveryBranchId)) {
                throw new BusinessRuleException(
                        "Shipment %s travels a different lane than this manifest.".formatted(
                                shipment.getShipmentNumber()));
            }
        }

        ShipmentStatus previous = reroute ? ShipmentStatus.IN_SCAN : shipment.getStatus();
        shipment.setManifestId(manifestId);
        shipment.transitionTo(ShipmentStatus.MANIFEST_CREATED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.MANIFEST_CREATED,
                reroute ? "Sent on from this branch: added to manifest" : "Added to manifest",
                reroute ? expectedBookingBranchId : shipment.getBookingBranchId(), manifestId, null);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS)
    public void releaseFromDeletedManifest(UUID manifestId) {
        UUID companyId = requireCompany();
        for (Shipment s : shipmentRepository.findAllByCompanyIdAndManifestIdIn(companyId, List.of(manifestId))) {
            if (s.getStatus() == ShipmentStatus.MANIFEST_CREATED) {
                detachFromManifest(s.getId(), manifestId);
            } else {
                s.setManifestId(null);
                shipmentRepository.save(s);
                log.info("Shipment {} ({}) released from deleted manifest {} at status {}", s.getShipmentNumber(),
                        s.getId(), manifestId, s.getStatus());
            }
        }
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.MANIFEST_EDIT)
    public Shipment detachFromManifest(UUID shipmentId, UUID manifestId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        if (shipment.getStatus() != ShipmentStatus.MANIFEST_CREATED
                || !Objects.equals(shipment.getManifestId(), manifestId)) {
            throw new BusinessRuleException("Shipment %s is not on this manifest.".formatted(
                    shipment.getShipmentNumber()));
        }

        ShipmentStatus previous = shipment.getStatus();
        if (inScannedHere(shipment, companyId)) {
            // attachToManifest re-routed it to the manifest's destination. Off the manifest it is this branch's to
            // deliver again: left READY_FOR_MANIFEST and bound elsewhere, a DRS refused it (717837, 2026-12-22).
            shipment.setManifestId(null);
            shipment.setDeliveryBranchId(shipment.getCurrentLocationId());
            shipment.setNextLocationId(null);
            shipment.transitionTo(ShipmentStatus.IN_SCAN);
            Shipment saved = shipmentRepository.save(shipment);
            appendHistory(saved, companyId, previous, ShipmentStatus.IN_SCAN,
                    com.courier.modules.shipment.domain.ShipmentSteps.REMOVED_PREFIX
                            + ", back at this branch for delivery");
            return saved;
        }
        // A shipment still sitting at its own booking branch reverts to BOOKED, same as
        // ever. One that has already advanced past a crossing hop (its current location is
        // no longer where it was booked) reverts to READY_FOR_MANIFEST instead, so it stays
        // eligible for a future leg from wherever it physically is — not BOOKED, which would
        // let it be re-attached to a manifest starting from its original booking branch.
        boolean atOriginalBookingBranch = shipment.getCurrentLocationId() == null
                || Objects.equals(shipment.getCurrentLocationId(), shipment.getBookingBranchId());
        ShipmentStatus revertTo = atOriginalBookingBranch ? ShipmentStatus.BOOKED : ShipmentStatus.READY_FOR_MANIFEST;
        shipment.setManifestId(null);
        shipment.transitionTo(revertTo);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, revertTo, com.courier.modules.shipment.domain.ShipmentSteps.REMOVED_PREFIX);
        return saved;
    }

    /** In-scanned for delivery at the branch it is at now, and not dispatched since. Never a return: that one leaves on
     *  its return manifest. A hub arrival is READY_FOR_MANIFEST, not IN_SCAN, so it does not count either. */
    private boolean inScannedHere(Shipment shipment, UUID companyId) {
        UUID here = shipment.getCurrentLocationId();
        if (here == null || shipment.isRto()) {
            return false;
        }
        boolean inScanned = false;
        for (ShipmentStatusHistory h : historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId)) {
            if (h.getStatus() == ShipmentStatus.DISPATCHED) {
                inScanned = false;
            } else if (h.getStatus() == ShipmentStatus.IN_SCAN && here.equals(h.getBranchId())) {
                inScanned = true;
            }
        }
        return inScanned;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> findManifestCreatedShipments(UUID manifestId) {
        ShipmentCriteria criteria = new ShipmentCriteria(
                java.util.Set.of(ShipmentStatus.MANIFEST_CREATED), null, null, null, null, manifestId,
                null, null, null, null, null, null, null, null);
        return shipmentRepository.findAll(ShipmentSpecifications.matching(criteria));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<String> findEligibleDestinationCities(UUID currentLocationId) {
        denyDeliveryPerson();
        UUID companyId = requireCompany();
        return shipmentRepository.findDistinctToCityByCompanyIdAndCurrentLocationIdAndStatusIn(
                companyId, currentLocationId,
                java.util.Set.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public long countOnManifest(UUID manifestId, java.util.Set<ShipmentStatus> statuses) {
        return shipmentRepository.findAllByCompanyIdAndManifestIdIn(requireCompany(), List.of(manifestId)).stream()
                .filter(s -> statuses.contains(s.getStatus())).count();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public long countArrivalsAt(UUID branchId, Instant from, Instant to) {
        UUID companyId = requireCompany();
        return historyRepository.countByCompanyIdAndBranchIdAndStatusInAndChangedAtBetween(
                companyId, branchId, java.util.Set.of(ShipmentStatus.IN_SCAN, ShipmentStatus.READY_FOR_MANIFEST),
                from, to);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.DISPATCH)
    public List<Shipment> transitionToDispatched(List<UUID> shipmentIds, UUID manifestId, UUID vehicleId,
                                                 UUID bookingBranchId) {
        UUID companyId = requireCompany();
        List<Shipment> shipments = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, shipmentIds);
        // Worked out before any shipment changes: the delivery-time lookup reads the platform's pincode master, and a
        // query there would first flush a changed shipment under the platform company (see update()).
        Map<UUID, LocalDate> outscanEdd = firstOutscanExpectedDelivery(shipments, companyId);
        List<Shipment> saved = new ArrayList<>(shipments.size());
        for (Shipment shipment : shipments) {
            ShipmentStatus previous = shipment.getStatus();
            shipment.transitionTo(ShipmentStatus.DISPATCHED);
            if (outscanEdd.containsKey(shipment.getId())) {
                shipment.setExpectedDeliveryDate(outscanEdd.get(shipment.getId()));
            }
            Shipment s = shipmentRepository.save(shipment);
            appendHistory(s, companyId, previous, ShipmentStatus.DISPATCHED, "Manifest dispatched",
                    bookingBranchId, manifestId, vehicleId);
            saved.add(s);
            eventPublisher.publishEvent(new ShipmentEvent.Dispatched(s.getId(), companyId, Instant.now()));
        }
        auditService.record(AuditAction.MANIFEST_DISPATCHED, "Manifest", manifestId,
                Map.of("shipmentCount", saved.size(), "vehicleId", String.valueOf(vehicleId)));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.DISPATCH)
    public List<Shipment> markPickedUpForDirectDelivery(List<UUID> shipmentIds) {
        UUID companyId = requireCompany();
        List<Shipment> shipments = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, shipmentIds);
        List<Shipment> saved = new ArrayList<>(shipments.size());
        for (Shipment shipment : shipments) {
            ShipmentStatus previous = shipment.getStatus();
            shipment.transitionTo(ShipmentStatus.IN_SCAN);
            Shipment s = shipmentRepository.save(shipment);
            appendHistory(s, companyId, previous, ShipmentStatus.IN_SCAN,
                    "Picked up by company vehicle for direct delivery — no delivery branch",
                    null, s.getManifestId(), null);
            saved.add(s);
        }
        return saved;
    }

    // Branch commission is credited here, when the shipment is in-scanned at its own final
    // delivery branch — not at Trip Challan (manifest dispatch) creation, per direct user
    // request. Same condition booking used to gate the credit on: the payment mode collects
    // at booking, and the booking branch itself has instantCommission on. Caller already
    // checked paymentMode.isCollectAtBooking().
    /**
     * The money side of a shipment reaching its final delivery branch (in-scan there, or a local delivery straight
     * from its booking branch). TO_PAY's freight is the branch's liability the instant the shipment is physically
     * here, not deferred to actual delivery like COD — see ShipmentEvent.ToPayReceivedAtDeliveryBranch.
     * Collect-at-booking's booking-branch commission also credits here, on arrival at the final delivery branch —
     * see ShipmentEvent.InScanCommissionEarned.
     */
    private void settleArrivalAtDeliveryBranch(Shipment saved, UUID companyId, UUID deliveryBranchId) {
        PaymentMode paymentMode = paymentModeService.getById(saved.getPaymentModeId());
        boolean toPay = paymentMode.isCollectAtDelivery() && !paymentMode.isCashOnDelivery();
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId).orElse(null);
        if (paymentMode.isCollectAtBooking() || toPay || counterCod(saved, stored)) {
            ShipmentCharge charge = Optional.ofNullable(stored)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
            if (toPay) {
                eventPublisher.publishEvent(new ShipmentEvent.ToPayReceivedAtDeliveryBranch(
                        saved.getId(), companyId, deliveryBranchId, saved.getShipmentNumber(),
                        charge.getNetAmount(), Instant.now()));
            } else {
                publishInScanCommissionIfEarned(saved, companyId, charge);
            }
        }
    }

    /** Still at its booking branch, on no manifest, with no other branch to go to: the booking branch can deliver it itself. */
    static boolean localAtBookingBranch(Shipment s) {
        return (s.getStatus() == ShipmentStatus.BOOKED || s.getStatus() == ShipmentStatus.READY_FOR_MANIFEST)
                && s.getManifestId() == null && !s.isRto()
                && (s.getCurrentLocationId() == null || Objects.equals(s.getCurrentLocationId(), s.getBookingBranchId()))
                && (s.getDeliveryBranchId() == null || Objects.equals(s.getDeliveryBranchId(), s.getBookingBranchId()))
                && (s.getNextLocationId() == null || Objects.equals(s.getNextLocationId(), s.getBookingBranchId()));
    }

    private void publishInScanCommissionIfEarned(Shipment shipment, UUID companyId, ShipmentCharge charge) {
        BigDecimal branchCommission = eligibleBranchCommission(shipment.getBookingBranchId(), charge);
        if (branchCommission.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        eventPublisher.publishEvent(new ShipmentEvent.InScanCommissionEarned(
                shipment.getId(), companyId, shipment.getBookingBranchId(), shipment.getShipmentNumber(),
                branchCommission, Instant.now()));
    }

    // Delivery-side mirror of publishInScanCommissionIfEarned, for collect-at-delivery
    // (TO_PAY/COD) shipments only — their booking branch never gets an InScanCommissionEarned
    // (gated to collect-at-booking payment modes), so without this the booking branch's
    // commission on a TO_PAY order was never credited at all. Caller already checked
    // paymentMode.isCollectAtDelivery().
    private void publishDeliveryCommissionIfEarned(Shipment shipment, UUID companyId, ShipmentCharge charge) {
        BigDecimal branchCommission = eligibleBranchCommission(shipment.getBookingBranchId(), charge);
        if (branchCommission.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        eventPublisher.publishEvent(new ShipmentEvent.DeliveryCommissionEarned(
                shipment.getId(), companyId, shipment.getBookingBranchId(), shipment.getShipmentNumber(),
                branchCommission, Instant.now()));
    }

    // Zero when the booking branch has instantCommission off — same as if there were
    // nothing to credit, so callers don't need a separate check. instantCommissionOf(), not
    // getById(): the caller in-scanning here is routinely a different branch than the one
    // that booked the shipment, and getById()'s own-branch-only visibility check 404s on
    // exactly that — a real, active branch the caller just isn't allowed to *view* directly.
    private BigDecimal eligibleBranchCommission(UUID bookingBranchId, ShipmentCharge charge) {
        if (!branchService.instantCommissionOf(bookingBranchId)) {
            return BigDecimal.ZERO;
        }
        // Only the branch's own two lines — totalCommission (V28) also folds in the
        // company's own commissionOnBasicFreight, which is company revenue and must
        // never land in the branch's wallet.
        return charge.getCommissionOnBasicFreight().add(charge.getBranchCommissionOnOtherAmount());
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.IN_SCAN)
    public BulkMovementResult inScan(UUID receivingBranchId, List<String> trackingNumbers, String manifestNumber,
                                      List<String> missingTrackingNumbers, String remarks, String photoUrl) {
        UUID companyId = requireCompany();
        if (createdRoleOutside(own -> own.equals(receivingBranchId))) {
            throw new ResourceNotFoundException("Branch", receivingBranchId);
        }
        List<MovementOutcome> outcomes = new ArrayList<>();
        for (String trackingNumber : trackingNumbers) {
            outcomes.add(scanOneIn(companyId, receivingBranchId, trackingNumber, remarks, photoUrl));
        }
        // A parcel received before (Quick In-scan, an earlier part of the same manifest) may still be on the caller's
        // list: it has arrived, so it is not missing. A number we do not know stays on the ticket.
        List<String> stillMissing = missingTrackingNumbers == null ? List.of() : missingTrackingNumbers.stream()
                .filter(n -> findByTrackingOrPackageId(companyId, n)
                        .map(s -> s.getStatus() == ShipmentStatus.DISPATCHED).orElse(true))
                .toList();
        String shortageTicketNumber = stillMissing.isEmpty()
                ? null
                : raiseShortageTicket(receivingBranchId, manifestNumber, stillMissing);
        return new BulkMovementResult(outcomes, null, shortageTicketNumber);
    }

    /**
     * The operator's own explicit "not physically on this THC" checklist answer — see
     * {@link ShipmentService#inScan}'s own doc. Never blocks or rolls back the in-scan
     * itself: a missing "Shipment Issue" category (SUPER_ADMIN deactivated/renamed it) just
     * skips the ticket with a warning, same graceful-degradation precedent every other
     * best-effort side effect in this module follows.
     */
    private String raiseShortageTicket(UUID receivingBranchId, String manifestNumber,
                                        List<String> missingTrackingNumbers) {
        Optional<TicketCategory> category = ticketCategoryService.listCategories().stream()
                .filter(TicketCategory::isActive)
                .filter(c -> "Shipment Issue".equalsIgnoreCase(c.getName()))
                .findFirst();
        if (category.isEmpty()) {
            log.warn("No 'Shipment Issue' ticket category found — skipping auto-raised shortage ticket "
                    + "for {} short-received shipment(s) at branch {}", missingTrackingNumbers.size(), receivingBranchId);
            return null;
        }
        String manifestRef = (manifestNumber == null || manifestNumber.isBlank()) ? "" : " (" + manifestNumber + ")";
        String subject = "Short shipment received — %d shipment(s)%s".formatted(missingTrackingNumbers.size(), manifestRef);
        String description = ("The following %d shipment(s) were left unchecked as \"not physically available\" "
                + "during In Scan%s and are still showing DISPATCHED: %s.")
                .formatted(missingTrackingNumbers.size(), manifestRef, String.join(", ", missingTrackingNumbers));
        Ticket ticket = ticketService.create(new CreateTicketCommand(
                subject, description, category.get().getId(), null, TicketPriority.HIGH,
                null, null, receivingBranchId, null));
        log.info("Auto-raised ticket {} ({}) for {} short-received shipment(s) at branch {}",
                ticket.getTicketNumber(), ticket.getId(), missingTrackingNumbers.size(), receivingBranchId);
        return ticket.getTicketNumber();
    }

    /** The shipment number (what labels and screens show) or the tracking number, exactly; failing that, a label's
     *  package id ({@code <number>-002}) resolves to its shipment when the package number is within the shipment's
     *  {@code numberOfPackages}. */
    private Optional<Shipment> findByTrackingOrPackageId(UUID companyId, String scanned) {
        Optional<Shipment> exact = byNumber(companyId, scanned);
        if (exact.isPresent()) return exact;
        return PackageId.parse(scanned)
                .flatMap(p -> byNumber(companyId, p.awb())
                        .filter(s -> p.packageNo() <= (s.getNumberOfPackages() == null ? 1 : s.getNumberOfPackages())));
    }

    /** Track only (never scans): the co-loader's forwarder number, when exactly one shipment carries it. */
    private Optional<Shipment> byForwarderNumber(UUID companyId, String number) {
        if (number == null || number.isBlank()) return Optional.empty();
        List<Shipment> matches = shipmentRepository.findAllByCompanyIdAndForwarderNumberIn(companyId, List.of(number.trim()));
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    private Optional<Shipment> byNumber(UUID companyId, String number) {
        if (number == null || number.isBlank()) return Optional.empty();
        String n = number.trim();
        Optional<Shipment> byShipmentNo = shipmentRepository.findByCompanyIdAndShipmentNumber(companyId, n);
        return byShipmentNo.isPresent() ? byShipmentNo : shipmentRepository.findByCompanyIdAndTrackingNumber(companyId, n);
    }

    private MovementOutcome scanOneIn(UUID companyId, UUID receivingBranchId, String trackingNumber,
                                       String remarks, String photoUrl) {
        Optional<Shipment> found = findByTrackingOrPackageId(companyId, trackingNumber);
        if (found.isEmpty()) {
            return new MovementOutcome(trackingNumber, false, "No shipment with this number.");
        }
        Shipment shipment = found.get();
        if (shipment.getStatus() != ShipmentStatus.DISPATCHED) {
            return new MovementOutcome(trackingNumber, false,
                    "Cannot be received — currently " + shipment.getStatus() + ".");
        }
        // A shipment's next stop is its crossing hop when it has one still ahead, otherwise
        // its own delivery branch — the same value for a non-crossing shipment either way
        // (pre-V37 rows fall back to deliveryBranchId, since they never got nextLocationId
        // written).
        UUID expectedNextStop = shipment.getNextLocationId() != null
                ? shipment.getNextLocationId() : shipment.getDeliveryBranchId();
        if (!Objects.equals(expectedNextStop, receivingBranchId)) {
            return new MovementOutcome(trackingNumber, false,
                    "Receiving branch does not match this shipment's next stop.");
        }

        boolean finalDestination = Objects.equals(shipment.getDeliveryBranchId(), receivingBranchId);
        ShipmentStatus previous = shipment.getStatus();
        if (shipment.getManifestId() != null) {
            // Fires after commit (see ManifestReceiptListener): a failed in-scan below rolls back and never publishes it.
            eventPublisher.publishEvent(new ShipmentEvent.ArrivedOffManifest(shipment.getId(), companyId,
                    shipment.getManifestId(), Instant.now()));
        }
        shipment.setCurrentLocationId(receivingBranchId);

        if (finalDestination && shipment.isRto()) {
            // Back at its booking branch: no delivery-side money moves (nothing was delivered); it waits to be handed back.
            shipment.transitionTo(ShipmentStatus.IN_SCAN);
            Shipment saved = shipmentRepository.save(shipment);
            appendHistory(saved, companyId, previous, ShipmentStatus.IN_SCAN,
                    remarks == null || remarks.isBlank() ? "Back at the booking branch, to be handed to the sender" : remarks.trim(),
                    receivingBranchId, saved.getManifestId(), null);
            recordAsset(saved.getId(), companyId, ShipmentAssetType.IN_SCAN, "PHOTO", photoUrl);
            auditService.record(AuditAction.SHIPMENT_IN_SCANNED, ENTITY, saved.getId(),
                    Map.of("shipmentNumber", saved.getShipmentNumber(), "rto", true));
            eventPublisher.publishEvent(new ShipmentEvent.RtoReceived(saved.getId(), companyId, Instant.now()));
            return new MovementOutcome(trackingNumber, true, null);
        }
        if (finalDestination) {
            shipment.transitionTo(ShipmentStatus.IN_SCAN);
            Shipment saved = shipmentRepository.save(shipment);
            appendHistory(saved, companyId, previous, ShipmentStatus.IN_SCAN,
                    remarks == null || remarks.isBlank() ? "In scan" : remarks.trim(),
                    receivingBranchId, saved.getManifestId(), null);
            recordAsset(saved.getId(), companyId, ShipmentAssetType.IN_SCAN, "PHOTO", photoUrl);
            auditService.record(AuditAction.SHIPMENT_IN_SCANNED, ENTITY, saved.getId(),
                    Map.of("shipmentNumber", saved.getShipmentNumber()));
            eventPublisher.publishEvent(new ShipmentEvent.ReceivedAtBranch(saved.getId(), companyId, Instant.now()));

            settleArrivalAtDeliveryBranch(saved, companyId, receivingBranchId);
            return new MovementOutcome(trackingNumber, true, null);
        }

        // Received at an intermediate crossing hub, not the final branch: this hop of the
        // route is done, and the shipment is ready for its next leg's manifest — not
        // IN_SCAN, which this codebase's out-for-delivery worklist would otherwise treat as
        // "arrived, ready to go out for delivery" at the wrong branch.
        UUID nextHop = crossingService.arriveAt(shipment.getId(), receivingBranchId)
                .orElse(shipment.getDeliveryBranchId());
        shipment.setNextLocationId(nextHop);
        shipment.setManifestId(null);
        shipment.transitionTo(ShipmentStatus.READY_FOR_MANIFEST);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.READY_FOR_MANIFEST,
                remarks == null || remarks.isBlank() ? "In scan at crossing hub, ready for next leg" : remarks.trim(),
                receivingBranchId, null, null);
        recordAsset(saved.getId(), companyId, ShipmentAssetType.IN_SCAN, "PHOTO", photoUrl);
        auditService.record(AuditAction.SHIPMENT_IN_SCANNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "crossingHub", true));
        return new MovementOutcome(trackingNumber, true, null);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.ASSIGN_DRS + BookingDeskAccess.OR_SERVICE_ASSIGN)
    public BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                                    UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge) {
        return assignOutForDelivery(shipmentIds, deliveryUserId, vehicleId, fuelCost, deliveryCharge, null);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.ASSIGN_DRS + BookingDeskAccess.OR_SERVICE_ASSIGN)
    public BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                                    UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge,
                                                    UUID coLoaderId, Map<UUID, String> forwarderNumbers) {
        return assignOutForDelivery(shipmentIds, deliveryUserId, vehicleId, fuelCost, deliveryCharge, coLoaderId, null,
                forwarderNumbers);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.ASSIGN_DRS + BookingDeskAccess.OR_SERVICE_ASSIGN)
    public BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                                    UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge,
                                                    UUID coLoaderId, UUID vendorBranchId,
                                                    Map<UUID, String> forwarderNumbers) {
        Map<UUID, String> numbers = new java.util.HashMap<>();
        if (forwarderNumbers != null) {
            forwarderNumbers.forEach((id, number) -> {
                if (!shipmentIds.contains(id)) {
                    throw new BusinessRuleException("A forwarder number was given for a shipment that is not on this DRS.");
                }
                String v = number == null ? "" : number.trim();
                if (v.length() > 60) {
                    throw new BusinessRuleException("A forwarder number is longer than 60 characters.");
                }
                if (!v.isEmpty()) {
                    numbers.put(id, v);
                }
            });
        }
        BulkMovementResult result = startDrs(shipmentIds, deliveryUserId, vehicleId, fuelCost,
                deliveryCharge, coLoaderId, vendorBranchId);
        if (!numbers.isEmpty()) {
            for (Shipment s : shipmentRepository.findAllByCompanyIdAndIdIn(requireCompany(), numbers.keySet())) {
                if (s.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY) {
                    s.setForwarderNumber(numbers.get(s.getId()));
                    shipmentRepository.save(s);
                }
            }
        }
        return result;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.ASSIGN_DRS + BookingDeskAccess.OR_SERVICE_ASSIGN)
    public BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                                    UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge,
                                                    UUID coLoaderId) {
        return startDrs(shipmentIds, deliveryUserId, vehicleId, fuelCost, deliveryCharge, coLoaderId, null);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAnyRole('" + Roles.DELIVERY_PERSON + "', 'DELIVERY_OPERATOR')")
    public BulkMovementResult startOwnDrs(Collection<UUID> shipmentIds, UUID callerId, UUID vehicleId) {
        UUID companyId = requireCompany();
        if (!callerId.equals(SecurityUtils.requireCurrentUser().userId())) {
            throw new com.courier.shared.exception.ForbiddenException("A delivery boy's own DRS is for himself only.");
        }
        String drsNumber = nextDrsNumber(companyId);
        List<MovementOutcome> outcomes = new ArrayList<>();
        java.util.function.Predicate<Shipment> inScope = ownBranchFilterIfCreatedRole();
        for (UUID shipmentId : shipmentIds) {
            outcomes.add(assignOneOutForDelivery(companyId, shipmentId, callerId, drsNumber, vehicleId, null, null, null, null, true,
                    inScope));
        }
        return new BulkMovementResult(outcomes, drsNumber);
    }

    private BulkMovementResult startDrs(Collection<UUID> shipmentIds, UUID deliveryUserId, UUID vehicleId,
                                        BigDecimal fuelCost, BigDecimal deliveryCharge, UUID coLoaderId,
                                        UUID vendorBranchId) {
        UUID companyId = requireCompany();
        // Like a manifest: a delivery boy, a co-loader and a vendor may each be named, in any combination, but at least one.
        if (deliveryUserId == null && coLoaderId == null && vendorBranchId == null) {
            throw new BusinessRuleException("Choose who delivers these shipments: a delivery boy, a co-loader or a vendor.");
        }
        if (deliveryUserId != null) {
            if (BookingDeskAccess.deskOnly(SecurityUtils.requireCurrentUser())) {
                // A created-role caller (or Customer Service) is let in by an OPS_* tick and usually lacks the user admin read that
                // UserService.getById checks, so the delivery boy is checked through the lookup port, held to the same
                // placement rule (caller's branch/hub, or a delivery boy ticked for that branch).
                userLookup.contactVisibleTo(deliveryUserId, SecurityUtils.requireCurrentUser().userId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException("User", deliveryUserId));
            } else {
                userService.getById(deliveryUserId); // 404s if foreign/missing — no role restriction, see module doc
            }
        }
        if (coLoaderId != null) {
            coLoaderLookup.requireActive(coLoaderId);
        }
        if (vendorBranchId != null) {
            requireActiveVendor(vendorBranchId);
        }

        String drsNumber = nextDrsNumber(companyId);
        List<MovementOutcome> outcomes = new ArrayList<>();
        java.util.function.Predicate<Shipment> inScope = deskOwnBranch();
        for (UUID shipmentId : shipmentIds) {
            outcomes.add(assignOneOutForDelivery(companyId, shipmentId, deliveryUserId, drsNumber,
                    vehicleId, fuelCost, deliveryCharge, coLoaderId, vendorBranchId, false, inScope));
        }
        publishDrsAssigned(companyId, deliveryUserId, drsNumber, outcomes);
        return new BulkMovementResult(outcomes, drsNumber);
    }

    /**
     * Tells the delivery boy's phone (push module, after commit) that shipments were put on a DRS for him. Once per
     * batch, only for what actually went out, and never when he assigned them to himself.
     */
    private void publishDrsAssigned(UUID companyId, UUID deliveryUserId, String drsNumber, List<MovementOutcome> outcomes) {
        if (deliveryUserId == null) {
            return;
        }
        int assigned = (int) outcomes.stream().filter(MovementOutcome::success).count();
        UUID actor = SecurityUtils.getCurrentUserId().orElse(null);
        if (assigned == 0 || deliveryUserId.equals(actor)) {
            return;
        }
        eventPublisher.publishEvent(new com.courier.modules.shipment.application.event.DrsAssigned(
                companyId, deliveryUserId, drsNumber, assigned, actor));
    }

    /** A vendor on a DRS is an active Pickup-Delivery Partner branch of this company. Checked against the branch directory,
     *  not {@code getById}: branch staff may only load their own branch, but any vendor may take their parcels out. */
    private void requireActiveVendor(UUID vendorBranchId) {
        boolean vendor = branchService.listActiveDirectory().stream().anyMatch(b -> vendorBranchId.equals(b.getId())
                && b.getBranchType() == com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER);
        if (!vendor) {
            throw new BusinessRuleException("Choose an active vendor (Pickup-Delivery Partner) for this DRS.");
        }
    }

    private MovementOutcome assignOneOutForDelivery(UUID companyId, UUID shipmentId, UUID deliveryUserId,
                                                      String drsNumber, UUID vehicleId, BigDecimal fuelCost,
                                                      BigDecimal deliveryCharge, UUID coLoaderId,
                                                      UUID vendorBranchId, boolean selfMade,
                                                      java.util.function.Predicate<Shipment> inScope) {
        Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId)
                .filter(inScope).orElse(null);
        if (shipment == null) {
            return new MovementOutcome(shipmentId.toString(), false, "No such shipment.");
        }
        // A shipment received at a hub (READY_FOR_MANIFEST, no delivery branch assigned, no
        // longer at its booking branch) may be delivered straight from the hub.
        boolean atHubUnassigned = shipment.getStatus() == ShipmentStatus.READY_FOR_MANIFEST
                && shipment.getDeliveryBranchId() == null
                && shipment.getCurrentLocationId() != null
                && !Objects.equals(shipment.getCurrentLocationId(), shipment.getBookingBranchId());
        // Booked here for a local address: the booking branch delivers it itself, without a transfer (Scan → Assign to
        // Delivery, as on the earlier portal). It becomes its own delivery branch.
        boolean localDelivery = !atHubUnassigned && localAtBookingBranch(shipment);
        // An RTO on its way back is READY_FOR_MANIFEST too: say what it is, not its status (owner, 2026-12-19, 759493).
        if (shipment.isRto() && shipment.getStatus() == ShipmentStatus.READY_FOR_MANIFEST) {
            return new MovementOutcome(shipment.getShipmentNumber(), false,
                    "Being returned to the sender (RTO): put it on a Load Sheet to its booking branch, not a DRS.");
        }
        if (shipment.getStatus() != ShipmentStatus.IN_SCAN && !atHubUnassigned && !localDelivery) {
            return new MovementOutcome(shipment.getShipmentNumber(), false,
                    "Cannot be assigned — currently " + shipment.getStatus() + ".");
        }
        if (localDelivery) {
            shipment.setDeliveryBranchId(shipment.getBookingBranchId());
            shipment.setNextLocationId(null);
            shipment.setCurrentLocationId(shipment.getBookingBranchId());
            if (shipment.getStatus() == ShipmentStatus.BOOKED) {
                shipment.transitionTo(ShipmentStatus.READY_FOR_MANIFEST);
            }
        }
        if (shipment.isRto()) {
            return new MovementOutcome(shipment.getShipmentNumber(), false,
                    "Being returned to the sender: hand it back at the booking branch instead.");
        }

        deliveryAssignmentRepository.restoreRemoved(com.courier.shared.domain.TimeOrderedUuid.toBytes(companyId),
                com.courier.shared.domain.TimeOrderedUuid.toBytes(shipmentId));
        DeliveryAssignment assignment = deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseGet(() -> {
                    DeliveryAssignment fresh = DeliveryAssignment.builder().build();
                    fresh.setCompanyId(companyId);
                    fresh.setShipmentId(shipmentId);
                    return fresh;
                });
        if (assignment.isNew()) {
            assignment.setDeliveryBranchId(shipment.getDeliveryBranchId());
            assignment.setDeliveryUserId(deliveryUserId);
            assignment.setCoLoaderId(coLoaderId);
            assignment.setVendorBranchId(vendorBranchId);
            assignment.setAssignedAt(Instant.now());
        } else {
            assignment.reassign(deliveryUserId, coLoaderId, vendorBranchId, shipment.getDeliveryBranchId());
        }
        assignment.setDrsNumber(drsNumber);
        assignment.setSelfMade(selfMade);
        assignment.setVehicleId(vehicleId);
        assignment.setFuelCost(fuelCost);
        assignment.setDeliveryCharge(deliveryCharge);
        deliveryAssignmentRepository.save(assignment);

        boolean selfDropRun = firstRunAfterSelfDrop(shipment, companyId);
        ShipmentStatus previous = shipment.getStatus();
        shipment.transitionTo(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setUndeliveredOpen(false); // a failed attempt, if any, was acted on: it is out again
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.OUT_FOR_DELIVERY,
                // The DRS number is kept on the history line: a later re-assignment overwrites the assignment row.
                (localDelivery ? "DRS (local delivery from the booking branch)" : "DRS")
                        + (drsNumber == null || drsNumber.isBlank() ? "" : " " + drsNumber),
                shipment.getDeliveryBranchId(), saved.getManifestId(), vehicleId);
        if (localDelivery) {
            settleArrivalAtDeliveryBranch(saved, companyId, saved.getBookingBranchId());
        } else if (selfDropRun) {
            settleArrivalAtDeliveryBranch(saved, companyId, saved.getDeliveryBranchId());
        }
        auditService.record(AuditAction.SHIPMENT_OUT_FOR_DELIVERY_ASSIGNED, ENTITY, saved.getId(),
                drsAudit(saved.getShipmentNumber(), drsNumber, deliveryUserId, coLoaderId, vendorBranchId));
        eventPublisher.publishEvent(new ShipmentEvent.OutForDelivery(saved.getId(), companyId, Instant.now()));
        return new MovementOutcome(saved.getShipmentNumber(), true, null);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS)
    public BulkMovementResult addToDrs(String drsNumber, Collection<UUID> shipmentIds) {
        UUID companyId = requireCompany();
        List<DeliveryAssignment> run = deliveryAssignmentRepository.findByDrsNumberWithinCompany(companyId, drsNumber);
        if (run.isEmpty()) {
            throw new ResourceNotFoundException("DRS", drsNumber);
        }
        DeliveryAssignment first = run.get(0);
        // Read before assigning: re-assigning a row of this run would move its own time to now.
        Instant runAssignedAt = first.getAssignedAt();
        UUID runUser = first.getDeliveryUserId(), runCoLoader = first.getCoLoaderId(), runVehicle = first.getVehicleId();
        UUID runVendor = first.getVendorBranchId();
        UUID runBranch = first.getDeliveryBranchId();
        if (run.stream().noneMatch(d -> d.getStatus() == DeliveryAssignmentStatus.ASSIGNED)) {
            throw new BusinessRuleException("DRS %s is complete; start a new DRS instead.".formatted(drsNumber));
        }
        List<MovementOutcome> outcomes = new ArrayList<>();
        java.util.function.Predicate<Shipment> inScope = ownBranchFilterIfCreatedRole();
        for (UUID shipmentId : shipmentIds) {
            Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId).orElse(null);
            if (shipment == null) {
                outcomes.add(new MovementOutcome(shipmentId.toString(), false, "No such shipment."));
                continue;
            }
            // Only a parcel waiting to go out from this run's branch.
            UUID branch = shipment.getDeliveryBranchId() != null ? shipment.getDeliveryBranchId()
                    : localAtBookingBranch(shipment) ? shipment.getBookingBranchId() : shipment.getCurrentLocationId();
            if (!Objects.equals(branch, runBranch)) {
                outcomes.add(new MovementOutcome(shipment.getShipmentNumber(), false, "Not delivered from this DRS's branch."));
                continue;
            }
            MovementOutcome outcome = assignOneOutForDelivery(companyId, shipmentId, runUser, drsNumber,
                    runVehicle, null, null, runCoLoader, runVendor, false, inScope);
            if (outcome.success()) {
                // Same run: keep it on the run's day, so it lists and prints with the rest.
                deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId)
                        .ifPresent(a -> { a.setAssignedAt(runAssignedAt); deliveryAssignmentRepository.save(a); });
            }
            outcomes.add(outcome);
        }
        publishDrsAssigned(companyId, runUser, drsNumber, outcomes);
        return new BulkMovementResult(outcomes, drsNumber);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS)
    public void removeFromDrs(String drsNumber, UUID shipmentId) {
        UUID companyId = requireCompany();
        DeliveryAssignment assignment = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId)
                .filter(a -> drsNumber.equals(a.getDrsNumber()))
                .orElseThrow(() -> new BusinessRuleException("This shipment is not on DRS %s.".formatted(drsNumber)));
        if (assignment.getStatus() == DeliveryAssignmentStatus.DELIVERED) {
            throw new BusinessRuleException("This shipment is already delivered and cannot come off the DRS.");
        }
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is %s, not out for delivery.".formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        ShipmentStatus previous = shipment.getStatus();
        shipment.transitionTo(ShipmentStatus.IN_SCAN);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.IN_SCAN, "Taken off DRS " + drsNumber,
                assignment.getDeliveryBranchId(), saved.getManifestId(), null);
        assignment.softDelete(SecurityUtils.requireCurrentUser().userId());
        deliveryAssignmentRepository.save(assignment);
        auditService.record(AuditAction.SHIPMENT_OUT_FOR_DELIVERY_ASSIGNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "removedFromDrs", drsNumber));
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.DRS_OTP + BookingDeskAccess.OR_SERVICE_ASSIGN)
    public DeliveryOtpIssued requestDeliveryDispatchOtp(UUID deliveryUserId) {
        UUID companyId = requireCompany();
        // Same delivery-boy check assignOutForDelivery itself uses (a created-role caller reads the delivery boy
        // through the lookup port, held to the placement rule: their own branch/hub, or a delivery boy ticked for it).
        String mobile;
        String deliveryUserName;
        if (BookingDeskAccess.deskOnly(SecurityUtils.requireCurrentUser())) {
            com.courier.modules.shipment.domain.UserLookupPort.Contact deliveryUser = userLookup.contactVisibleTo(deliveryUserId, SecurityUtils.requireCurrentUser().userId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("User", deliveryUserId));
            mobile = deliveryUser.mobile();
            deliveryUserName = deliveryUser.name();
        } else {
            com.courier.modules.company.domain.User deliveryUser = userService.getById(deliveryUserId);
            mobile = deliveryUser.getMobile();
            deliveryUserName = deliveryUser.effectiveDisplayName();
        }
        if (mobile == null || mobile.isBlank()) {
            throw new BusinessRuleException(
                    "%s has no mobile number on file — add one before requesting an OTP."
                            .formatted(deliveryUserName));
        }

        DeliveryDispatchOtp challenge = deliveryDispatchOtpRepository
                .findByCompanyIdAndDeliveryUserId(companyId, deliveryUserId)
                .orElseGet(() -> {
                    DeliveryDispatchOtp fresh = DeliveryDispatchOtp.builder().build();
                    fresh.setCompanyId(companyId);
                    fresh.setDeliveryUserId(deliveryUserId);
                    return fresh;
                });

        int expiryMinutes = Optional.ofNullable(companySettingsService.get().getOtpExpiryMinutes())
                .orElse(DEFAULT_OTP_EXPIRY_MINUTES);
        String otp = generateOtp();
        challenge.issue(passwordEncoder.encode(otp), Instant.now().plus(expiryMinutes, ChronoUnit.MINUTES));
        deliveryDispatchOtpRepository.save(challenge);

        sendOtpSms(companyId, mobile, otp, expiryMinutes);

        log.info("Delivery OTP issued for delivery user {} in company {} by {}",
                deliveryUserId, companyId, currentActor());

        return new DeliveryOtpIssued(maskMobile(mobile), expiryMinutes);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.DRS_OTP + BookingDeskAccess.OR_SERVICE_ASSIGN)
    public void verifyDeliveryDispatchOtp(UUID deliveryUserId, String otp) {
        UUID companyId = requireCompany();
        DeliveryDispatchOtp challenge = deliveryDispatchOtpRepository
                .findByCompanyIdAndDeliveryUserId(companyId, deliveryUserId)
                .orElseThrow(() -> new BusinessRuleException("Request a delivery OTP before verifying it."));
        boolean codeMatched = challenge.getOtpHash() != null
                && otp != null && passwordEncoder.matches(otp.trim(), challenge.getOtpHash());
        challenge.registerVerificationAttempt(codeMatched);
        deliveryDispatchOtpRepository.save(challenge);

        log.info("Delivery OTP verified for delivery user {} in company {} by {}",
                deliveryUserId, companyId, currentActor());
    }

    /** Sends the raw OTP over the company's configured SMS channel (Communication Center) —
     *  same mechanism {@code ManifestServiceImpl.sendOtpSms} uses for the driver dispatch
     *  OTP, duplicated rather than shared since {@code modules.shipment} must not depend on
     *  {@code modules.manifest} (see {@code ManifestServiceImpl}'s class doc). Falls back to
     *  log-only credentials when the company hasn't configured SMS at all. */
    private void sendOtpSms(UUID companyId, String mobile, String otp, int expiryMinutes) {
        Optional<CommunicationSetting> setting =
                communicationSettingService.findEnabled(companyId, CommunicationChannel.SMS);
        SmsProvider.SmsCredentials credentials = setting.map(s -> {
            Map<String, String> config = CommunicationConfigJson.read(objectMapper, s.getConfigJson());
            return new SmsProvider.SmsCredentials(s.getProvider(), config.get("apiUrl"), s.getSecret(),
                    config.get("senderId"));
        }).orElseGet(() -> new SmsProvider.SmsCredentials(null, null, null, null));

        String body = "Your OTP to receive shipments for delivery is %s. Valid for %d minute(s). "
                .formatted(otp, expiryMinutes) + "Do not share it with anyone.";
        try {
            SentMessageContent.hidden(() -> smsProvider.send(new SmsProvider.SmsMessage(mobile, body), credentials));
        } catch (ProviderSendException e) {
            throw new BusinessRuleException("Could not send the OTP SMS: " + e.getMessage());
        }
    }

    private static String generateOtp() {
        return String.valueOf(1000 + OTP_RANDOM.nextInt(9000));
    }

    private static String maskMobile(String mobile) {
        return mobile.length() < 4 ? "****" : "*".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 4);
    }

    @Override
    @Transactional
    @PreAuthorize(DELIVERY_WRITERS + OpsMenuAccess.DELIVER + DeliveryAccess.OR_BOOKING_STAFF)
    public Shipment markUndelivered(UUID shipmentId, com.courier.modules.shipment.domain.UndeliveredReason reason, String note) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is %s — only a shipment out for delivery can be marked not delivered."
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        if (reason == null) {
            throw new BusinessRuleException("Choose why the shipment could not be delivered.");
        }
        String cleanNote = note == null || note.isBlank() ? null : note.trim();
        if (reason == com.courier.modules.shipment.domain.UndeliveredReason.OTHER && cleanNote == null) {
            throw new BusinessRuleException("Add a note saying why it could not be delivered.");
        }
        if (cleanNote != null && cleanNote.length() > 255) {
            cleanNote = cleanNote.substring(0, 255);
        }
        requireFailedAttemptPhotoIfRider(shipment, companyId, reason);
        ShipmentStatus previous = shipment.getStatus();
        shipment.setFailedAttempts(shipment.getFailedAttempts() + 1);
        shipment.setUndeliveredReason(reason);
        shipment.setUndeliveredNote(cleanNote);
        shipment.setUndeliveredAt(Instant.now());
        shipment.setUndeliveredOpen(true);
        shipment.setUndeliveredChoice(null); // a new failed attempt is a new case: the customer chooses again
        shipment.setUndeliveredChoiceDate(null);
        shipment.setUndeliveredChoiceAt(null);
        shipment.transitionTo(ShipmentStatus.IN_SCAN);
        Shipment saved = shipmentRepository.save(shipment);
        String line = com.courier.modules.shipment.domain.DeliveryJourney.UNDELIVERED_PREFIX + saved.getFailedAttempts() + " failed: " + reason.getLabel()
                + (cleanNote == null ? "" : " (" + cleanNote + ")");
        appendHistory(saved, companyId, previous, ShipmentStatus.IN_SCAN, line, shipment.getDeliveryBranchId(), saved.getManifestId(), null);
        auditService.record(AuditAction.SHIPMENT_DELIVERY_FAILED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "reason", reason.name(), "attempt", String.valueOf(saved.getFailedAttempts())));
        log.info("Shipment {} not delivered (attempt {}): {}", saved.getShipmentNumber(), saved.getFailedAttempts(), reason);
        eventPublisher.publishEvent(new ShipmentEvent.DeliveryFailed(saved.getId(), companyId, Instant.now()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(OVERRIDE_WRITERS)
    public Shipment undoDelivery(UUID shipmentId, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) {
            throw new BusinessRuleException("Type why the delivery is being taken back.");
        }
        if (why.length() > 255) {
            why = why.substring(0, 255);
        }
        // A Branch Manager takes back only a delivery their own branch is part of; the Company Admin any.
        if (!managesShipment(shipment, companyId)) {
            throw new BusinessRuleException("Only the Company Admin, or the manager of its branch, can mark shipment %s not delivered."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (shipment.getStatus() != ShipmentStatus.DELIVERED) {
            throw new BusinessRuleException("Shipment %s is %s: only a delivered shipment can be marked not delivered."
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        // When the DELIVERED step was written: what the delivery posted comes after it.
        Instant recordedAt = historyRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(h -> h.getStatus() == ShipmentStatus.DELIVERED)
                .map(h -> h.getCreatedAt() != null ? h.getCreatedAt() : h.getChangedAt())
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);

        deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId).ifPresent(a -> {
            if (a.getStatus() == com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED) {
                a.undoDelivered();
                deliveryAssignmentRepository.save(a);
            }
        });
        Instant now = Instant.now();
        UUID by = SecurityUtils.getCurrentUserId().orElse(null);
        List<ShipmentAsset> pod = shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(a -> a.getAssetType() == ShipmentAssetType.POD && a.getRemovedAt() == null
                        && ("PHOTO".equals(a.getKind()) || "SIGNATURE".equals(a.getKind())))
                .toList();
        pod.forEach(a -> {
            a.setRemovedAt(now);
            a.setRemovedBy(by);
        });
        shipmentAssetRepository.saveAll(pod);
        deliveryCollectionService.undoCashAtDelivery(shipment);

        ShipmentStatus previous = shipment.getStatus();
        shipment.undoDelivery();
        Shipment saved = shipmentRepository.save(shipment);
        ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                .shipmentId(saved.getId())
                .manifestId(saved.getManifestId())
                .branchId(saved.getDeliveryBranchId())
                .status(ShipmentStatus.IN_SCAN)
                .previousStatus(previous)
                .remarks("Delivery undone (marked delivered by mistake): " + why)
                .changedBy(by)
                .changedAt(now)
                .manualOverride(true)
                .build();
        entry.setCompanyId(companyId);
        historyRepository.save(entry);
        auditService.record(AuditAction.SHIPMENT_DELIVERY_UNDONE, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "reason", why, "podRemoved", String.valueOf(pod.size())));
        log.info("Shipment {} ({}) delivery undone by {}: {}", saved.getShipmentNumber(), saved.getId(), currentActor(), why);
        eventPublisher.publishEvent(new ShipmentEvent.DeliveryUndone(saved.getId(), companyId, saved.getShipmentNumber(),
                recordedAt, why, now));
        return saved;
    }

    /**
     * A rider (the app) records a failed attempt for a reason seen at the door ({@link
     * com.courier.modules.shipment.domain.UndeliveredReason#needsPhoto}) only with at least one proof photo of this
     * attempt, uploaded with {@code POST /shipments/{id}/pod/proof-photos} before this call. Other reasons, and office
     * staff recording it from the web (usually after the rider is back), need none.
     */
    private void requireFailedAttemptPhotoIfRider(Shipment shipment, UUID companyId,
                                                  com.courier.modules.shipment.domain.UndeliveredReason reason) {
        if (!reason.needsPhoto() || !SecurityUtils.requireCurrentUser().isRider()) {
            return;
        }
        Instant dispatchedAt = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .map(a -> currentDispatchAt(shipment, companyId, a)).orElse(null);
        boolean hasPhoto = shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                .filter(ShipmentServiceImpl::isProofPhoto).anyMatch(a -> inAttempt(a, dispatchedAt));
        if (!hasPhoto) {
            throw new BusinessRuleException("Take at least one photo at the address before recording a failed delivery.");
        }
    }

    @Override
    @Transactional
    public Shipment recordDeliveryChoice(UUID shipmentId, com.courier.modules.shipment.domain.DeliveryChoice choice,
                                         java.time.LocalDate date, String address, String phone) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        if (!shipment.isUndeliveredOpen() || shipment.getStatus() != ShipmentStatus.IN_SCAN) {
            throw new BusinessRuleException("There is no failed delivery waiting for your answer on this shipment.");
        }
        if (choice == null) {
            throw new BusinessRuleException("Choose what to do with the shipment.");
        }
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String line;
        switch (choice) {
            case REATTEMPT -> {
                if (date == null || date.isBefore(today) || date.isAfter(today.plusDays(7))) {
                    throw new BusinessRuleException("Choose a delivery date between today and " + today.plusDays(7) + ".");
                }
                line = "Customer asked to deliver again on " + date;
            }
            case CHANGE_ADDRESS -> {
                String a = address == null ? "" : address.trim();
                if (a.length() < 10 || a.length() > 500) {
                    throw new BusinessRuleException("Enter the full new address (10 to 500 characters).");
                }
                String ph = phone == null || phone.isBlank() ? null : phone.replaceAll("[\\s-]", "");
                if (ph != null && !ph.matches("^(\\+91)?[6-9][0-9]{9}$")) {
                    throw new BusinessRuleException("Enter a valid 10-digit mobile number.");
                }
                shipment.setReceiverAddress(a);
                if (ph != null) {
                    shipment.setReceiverContact(ph);
                }
                line = "Customer gave a new delivery address" + (ph == null ? "" : " and phone");
            }
            default -> line = "Customer asked to return the shipment";
        }
        shipment.setUndeliveredChoice(choice);
        shipment.setUndeliveredChoiceDate(choice == com.courier.modules.shipment.domain.DeliveryChoice.REATTEMPT ? date : null);
        shipment.setUndeliveredChoiceAt(Instant.now());
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, ShipmentStatus.IN_SCAN, ShipmentStatus.IN_SCAN, line, saved.getCurrentLocationId(), saved.getManifestId(), null);
        auditService.record(AuditAction.SHIPMENT_DELIVERY_CHOICE, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "choice", choice.name()));
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS + OpsMenuAccess.UNDELIVERED_READ)
    public List<Shipment> openUndelivered() {
        UUID companyId = requireCompany();
        List<Shipment> open = shipmentRepository.findOpenUndelivered(companyId);
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return open;
        }
        // A created-role caller is let in by an OPS_* tick and usually lacks the user admin read that
        // UserService.getById checks, so their branch comes from the unsecured lookup port; built-in callers as before.
        UUID own = CreatedRoles.onlyCreatedRoles(caller)
                ? userLookup.branchOf(caller.userId(), companyId).orElse(null)
                : userService.getById(caller.userId()).getBranchId();
        return own == null ? List.of() : open.stream()
                .filter(s -> own.equals(s.getCurrentLocationId()) || own.equals(s.getDeliveryBranchId())).toList();
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.UNDELIVERED_RETURN)
    public Shipment returnToSender(UUID shipmentId, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        if (shipment.isRto()) {
            throw new BusinessRuleException("Shipment %s is already on its way back to the sender.".formatted(shipment.getShipmentNumber()));
        }
        // Not yet left its booking branch (on no manifest): handed straight back to the sender.
        if ((shipment.getStatus() == ShipmentStatus.BOOKED || shipment.getStatus() == ShipmentStatus.READY_FOR_MANIFEST)
                && shipment.getManifestId() == null
                && (shipment.getCurrentLocationId() == null || Objects.equals(shipment.getCurrentLocationId(), shipment.getBookingBranchId()))) {
            return returnBeforeDispatch(shipment, companyId, reason);
        }
        if (shipment.getStatus() != ShipmentStatus.IN_SCAN && shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is %s — only a shipment at the delivery branch or out for delivery can be returned."
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        ShipmentStatus previous = shipment.getStatus();
        UUID origin = shipment.getBookingBranchId();
        UUID here = shipment.getCurrentLocationId() != null ? shipment.getCurrentLocationId() : shipment.getDeliveryBranchId();
        shipment.setRto(true);
        shipment.setRtoStartedAt(Instant.now());
        shipment.setUndeliveredOpen(false);
        String note = com.courier.modules.shipment.domain.DeliveryJourney.RTO_STARTED_PREFIX + (why == null ? "" : ": " + why);
        ShipmentStatus next;
        if (Objects.equals(here, origin)) {
            // Delivered from its own booking branch: it is already back, waiting to be handed to the sender.
            next = ShipmentStatus.IN_SCAN;
            if (previous != ShipmentStatus.IN_SCAN) {
                shipment.transitionTo(ShipmentStatus.IN_SCAN);
            }
            note = note + " (at the booking branch; hand it back to the sender)";
        } else {
            // The way back is a normal leg: the Load Sheet at this branch offers the booking branch as its next stop.
            next = ShipmentStatus.READY_FOR_MANIFEST;
            shipment.setDeliveryBranchId(origin);
            shipment.setNextLocationId(origin);
            shipment.setManifestId(null);
            shipment.setCurrentLocationId(here);
            shipment.transitionTo(ShipmentStatus.READY_FOR_MANIFEST);
        }
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, next, note, here, null, null);
        auditService.record(AuditAction.SHIPMENT_RETURNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "reason", String.valueOf(why), "step", "RTO_STARTED"));
        eventPublisher.publishEvent(new ShipmentEvent.RtoStarted(saved.getId(), companyId, saved.getShipmentNumber(), Instant.now()));
        return saved;
    }

    /**
     * Returned to the sender before it ever left the booking branch (Scan → Assign to RTO, as on the earlier portal):
     * one step, straight to RETURNED with the reason. The freight stays charged (cancel is the way to undo a booking).
     */
    private Shipment returnBeforeDispatch(Shipment shipment, UUID companyId, String reason) {
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        if (why == null) {
            throw new BusinessRuleException("Enter why the shipment is going back to the sender.");
        }
        ShipmentStatus previous = shipment.getStatus();
        Instant now = Instant.now();
        shipment.setRto(true);
        shipment.setRtoStartedAt(now);
        shipment.setRtoDeliveredAt(now);
        shipment.setRtoHandedTo(shipment.getSenderName() == null ? "Sender"
                : shipment.getSenderName().length() > 120 ? shipment.getSenderName().substring(0, 120) : shipment.getSenderName());
        shipment.setUndeliveredOpen(false);
        shipment.setCurrentLocationId(shipment.getBookingBranchId());
        shipment.transitionTo(ShipmentStatus.RETURNED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.RETURNED, "Returned to sender before dispatch: " + why,
                saved.getBookingBranchId(), null, null);
        auditService.record(AuditAction.SHIPMENT_RETURNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "reason", why, "step", "RTO_BEFORE_DISPATCH"));
        eventPublisher.publishEvent(new ShipmentEvent.Returned(saved.getId(), companyId, now));
        return saved;
    }

    @Override
    @Transactional
    public void receivedBySelfDrop(UUID shipmentId, UUID branchId) {
        UUID companyId = requireCompany();
        Shipment s = loadOrThrow(shipmentId, companyId);
        boolean elsewhere = !Objects.equals(branchId, s.getBookingBranchId());
        if (elsewhere) {
            s.receiveSelfDropAt(branchId);
            s = shipmentRepository.save(s);
        } else if (s.getStatus() != ShipmentStatus.BOOKED || s.getManifestId() != null) {
            log.info("Self drop of shipment {} not added to its history: it is already {}", s.getShipmentNumber(), s.getStatus());
            return;
        }
        String name = branchLookup.findBranch(branchId, companyId)
                .map(com.courier.modules.shipment.domain.BranchLookupPort.BranchRef::branchName).orElse("the branch");
        appendHistory(s, companyId, ShipmentStatus.BOOKED, elsewhere ? ShipmentStatus.IN_SCAN : ShipmentStatus.BOOKED,
                "Self drop: received at " + name, branchId, null, null);
    }

    /**
     * Dropped by the customer at the branch now delivering it, and going out for the first time: it never arrived off a manifest, so
     * its arrival money was not settled yet. Sent on to another branch instead, that branch's in-scan settles it.
     */
    private boolean firstRunAfterSelfDrop(Shipment s, UUID companyId) {
        if (s.getStatus() != ShipmentStatus.IN_SCAN || s.getManifestId() != null || s.getDeliveryBranchId() == null
                || Objects.equals(s.getDeliveryBranchId(), s.getBookingBranchId())) {
            return false;
        }
        boolean received = false;
        for (ShipmentStatusHistory h : historyRepository.findAllByShipmentIdWithinCompany(s.getId(), companyId)) {
            if (h.getStatus() == ShipmentStatus.DISPATCHED || h.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY) {
                return false;
            }
            received |= h.getStatus() == ShipmentStatus.IN_SCAN && h.getPreviousStatus() == ShipmentStatus.BOOKED;
        }
        return received;
    }

    @Override
    @Transactional
    public void markReturnPickup(UUID companyId, UUID shipmentId) {
        shipmentRepository.findByIdWithinCompany(shipmentId, companyId).filter(s -> !s.isReturnPickup()).ifPresent(s -> {
            s.setReturnPickup(true);
            shipmentRepository.save(s);
            appendHistory(s, companyId, s.getStatus(), s.getStatus(), "Return pickup: collected from the customer's buyer, delivered to the customer",
                    s.getCurrentLocationId(), s.getManifestId(), null);
        });
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> openReturns() {
        if (SecurityUtils.requireCurrentUser().isRider()) {
            throw new com.courier.shared.exception.ForbiddenException("Delivery people only see their own work.");
        }
        UUID companyId = requireCompany();
        List<Shipment> open = shipmentRepository.findOpenReturns(companyId);
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return open;
        }
        // Created-role callers: their branch from the unsecured lookup port, as in openUndelivered.
        UUID own = CreatedRoles.onlyCreatedRoles(caller)
                ? userLookup.branchOf(caller.userId(), companyId).orElse(null)
                : userService.getById(caller.userId()).getBranchId();
        return own == null ? List.of() : open.stream()
                .filter(s -> own.equals(s.getCurrentLocationId()) || own.equals(s.getBookingBranchId())).toList();
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.HAND_BACK)
    public Shipment handBackToSender(UUID shipmentId, String receivedBy, String remarks, String photoUrl) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        if (!shipment.isRto()) {
            throw new BusinessRuleException("Shipment %s is not being returned to its sender.".formatted(shipment.getShipmentNumber()));
        }
        if (shipment.getStatus() != ShipmentStatus.IN_SCAN || !Objects.equals(shipment.getCurrentLocationId(), shipment.getBookingBranchId())) {
            throw new BusinessRuleException("Shipment %s is not back at its booking branch yet (currently %s).".formatted(
                    shipment.getShipmentNumber(), shipment.getStatus()));
        }
        if (receivedBy == null || receivedBy.isBlank()) {
            throw new BusinessRuleException("Enter who received the parcel back.");
        }
        String who = receivedBy.trim().length() > 120 ? receivedBy.trim().substring(0, 120) : receivedBy.trim();
        ShipmentStatus previous = shipment.getStatus();
        shipment.transitionTo(ShipmentStatus.RETURNED);
        shipment.setRtoDeliveredAt(Instant.now());
        shipment.setRtoHandedTo(who);
        Shipment saved = shipmentRepository.save(shipment);
        String note = "Returned to sender, received by " + who + (remarks == null || remarks.isBlank() ? "" : " — " + remarks.trim());
        appendHistory(saved, companyId, previous, ShipmentStatus.RETURNED, note, saved.getCurrentLocationId(), null, null);
        recordAsset(saved.getId(), companyId, ShipmentAssetType.POD, "PHOTO", photoUrl);
        auditService.record(AuditAction.SHIPMENT_RETURNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "receivedBy", who, "step", "RTO_DELIVERED"));
        eventPublisher.publishEvent(new ShipmentEvent.Returned(saved.getId(), companyId, Instant.now()));
        return saved;
    }

    private static final Set<ShipmentStatus> TAKEABLE_FOR_DELIVERY = java.util.EnumSet.of(ShipmentStatus.BOOKED,
            ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN);

    @Override
    @Transactional
    @PreAuthorize(WRITERS + DeliveryAccess.OR_BOOKING_STAFF)
    public Shipment takeForDelivery(UUID shipmentId) {
        UUID companyId = requireCompany();
        if (SecurityUtils.requireCurrentUser().isRider()) {
            throw new BusinessRuleException("A delivery person delivers from their own DRS.");
        }
        UUID caller = SecurityUtils.requireCurrentUser().userId();
        // Locked: a dispatch or in-scan of the same parcel at this moment must not book its money twice.
        Shipment shipment = shipmentRepository.findByIdWithinCompanyForUpdate(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, shipmentId));
        ShipmentStatus previous = shipment.getStatus();
        String number = shipment.getShipmentNumber();
        if (previous == ShipmentStatus.OUT_FOR_DELIVERY) {
            return shipment;
        }
        if (!TAKEABLE_FOR_DELIVERY.contains(previous)) {
            throw new BusinessRuleException("Shipment %s is %s and cannot be delivered from here.".formatted(number, previous));
        }
        if (shipment.isRto()) {
            throw new BusinessRuleException("Shipment %s is being returned to its sender: hand it back at the booking branch instead."
                    .formatted(number));
        }
        UUID at = shipment.getCurrentLocationId() != null ? shipment.getCurrentLocationId()
                : previous == ShipmentStatus.IN_SCAN ? shipment.getDeliveryBranchId() : shipment.getBookingBranchId();
        boolean settledHere = inScannedHere(shipment, companyId);
        // In-scanned: its To Pay freight and commission are already booked to the branch holding it.
        boolean held = previous == ShipmentStatus.IN_SCAN || settledHere;
        UUID own = userLookup.branchOf(caller, companyId).orElse(null);
        boolean onItsWay = own != null && (own.equals(at) || own.equals(shipment.getBookingBranchId())
                || own.equals(shipment.getNextLocationId()) || own.equals(shipment.getDeliveryBranchId()));
        UUID branch = own;
        if (SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)) {
            // An admin works for every branch, often without one of their own: the parcel's branch delivers it.
            if (held) {
                branch = at;
            } else if (!onItsWay) {
                branch = shipment.getDeliveryBranchId() != null ? shipment.getDeliveryBranchId() : at;
            }
        } else if (own == null) {
            throw new BusinessRuleException("Your login has no branch, so the delivery cannot be booked to one.");
        } else if (held && !own.equals(at)) {
            throw new BusinessRuleException("Shipment %s is in-scanned at another branch: that branch delivers it.".formatted(number));
        } else if (!onItsWay) {
            throw new BusinessRuleException("Shipment %s is not booked at, going to or at your branch.".formatted(number));
        }
        // A partner is paid per delivery: it delivers what was sent to it, never what it picks itself.
        if (!branch.equals(shipment.getDeliveryBranchId()) && branchService.getById(branch).getBranchType()
                == com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER) {
            throw new BusinessRuleException("Shipment %s was not sent to your branch for delivery.".formatted(number));
        }

        if (previous != ShipmentStatus.IN_SCAN) {
            if (previous == ShipmentStatus.DISPATCHED && shipment.getManifestId() != null) {
                eventPublisher.publishEvent(new ShipmentEvent.ArrivedOffManifest(shipmentId, companyId,
                        shipment.getManifestId(), Instant.now()));
            } else {
                shipment.setManifestId(null); // an open manifest must not dispatch it any more
            }
            shipment.forceStatus(ShipmentStatus.IN_SCAN);
        }
        shipment.setCurrentLocationId(branch);
        shipment.setDeliveryBranchId(branch);
        shipment.setNextLocationId(null);
        Shipment arrived = shipmentRepository.save(shipment);
        if (previous != ShipmentStatus.IN_SCAN) {
            appendHistory(arrived, companyId, previous, ShipmentStatus.IN_SCAN,
                    "Taken for direct delivery at this branch (was " + previous + ")", branch, arrived.getManifestId(), null);
            if (!settledHere) {
                settleArrivalAtDeliveryBranch(arrived, companyId, branch);
            }
        }
        MovementOutcome out = assignOneOutForDelivery(companyId, shipmentId, caller, nextDrsNumber(companyId), null, null, null,
                null, null, false, s -> true);
        if (!out.success()) {
            throw new BusinessRuleException(out.message());
        }
        log.info("Shipment {} ({}) taken for direct delivery from {} at branch {} by {}", number, shipmentId, previous,
                branch, currentActor());
        return arrived;
    }

    @Override
    @Transactional
    @PreAuthorize(DELIVERY_WRITERS + OpsMenuAccess.DELIVER + DeliveryAccess.OR_BOOKING_STAFF)
    public Shipment deliver(UUID shipmentId, DeliverCommand command) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);

        if (shipment.isRto()) {
            throw new BusinessRuleException("Shipment %s is being returned to its sender: hand it back at the booking branch instead."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is %s — only an OUT_FOR_DELIVERY shipment "
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus())
                    + "can be delivered.");
        }
        DeliveryAssignment assignment = deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("DeliveryAssignment", shipmentId));
        requirePod(shipment, companyId, command, assignment);
        PaymentMode paymentMode = paymentModeService.getById(shipment.getPaymentModeId());
        // Cash or Online (Razorpay QR): refused here, before anything changes, when Online was asked but not received.
        DeliveryCollection.Method collected = deliveryCollectionService.settleAtDelivery(shipment, paymentMode,
                command.collectionMode());
        boolean paidOnline = collected == DeliveryCollection.Method.ONLINE;
        java.time.ZoneId india = java.time.ZoneId.of("Asia/Kolkata");
        Instant deliveredAt = command.deliveredOn() == null || !command.deliveredOn().isBefore(LocalDate.now(india)) ? null
                : command.deliveredOn().atTime(12, 0).atZone(india).toInstant();
        assignment.markDelivered(command.receiverName(), command.remarks(), command.otp(), command.receiverRelation(),
                command.proof(), deliveredAt);
        deliveryAssignmentRepository.save(assignment);
        recordAsset(shipmentId, companyId, ShipmentAssetType.POD, "SIGNATURE", command.signatureUrl());
        recordAsset(shipmentId, companyId, ShipmentAssetType.POD, "PHOTO", command.photoUrl());
        if (command.morePhotoUrls() != null) {
            command.morePhotoUrls().stream().filter(java.util.Objects::nonNull).map(String::trim)
                    .filter(u -> !u.isEmpty() && !u.equals(command.photoUrl() == null ? null : command.photoUrl().trim()))
                    .distinct()
                    .forEach(u -> recordAsset(shipmentId, companyId, ShipmentAssetType.POD, "PHOTO", u));
        }

        ShipmentStatus previous = shipment.getStatus();
        shipment.transitionTo(ShipmentStatus.DELIVERED);
        shipment.setUndeliveredOpen(false);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.DELIVERED,
                command.remarks() == null || command.remarks().isBlank()
                        ? "Delivered to " + command.receiverName() : command.remarks().trim(),
                shipment.getDeliveryBranchId(), saved.getManifestId(), null);
        auditService.record(AuditAction.SHIPMENT_DELIVERED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "receiverName", command.receiverName()));
        if (assignment.getPodOverrideReason() != null) {
            Map<String, Object> details = new java.util.LinkedHashMap<>();
            details.put("shipmentNumber", saved.getShipmentNumber());
            details.put("reason", assignment.getPodOverrideReason().name());
            if (assignment.getPodOverrideNote() != null) {
                details.put("note", assignment.getPodOverrideNote());
            }
            details.put("deliveryUserId", String.valueOf(assignment.getDeliveryUserId()));
            auditService.record(AuditAction.SHIPMENT_DELIVERED_WITHOUT_POD, ENTITY, saved.getId(), details);
        }
        eventPublisher.publishEvent(new ShipmentEvent.Delivered(saved.getId(), companyId, Instant.now()));

        // Direct Company Delivery (no deliveryBranchId — see DeliveryMode's own doc) has no
        // delivery branch wallet to debit at all, so COD's collected-cash debit below is
        // skipped for it, same as TO_PAY's own in-scan debit already never fires for it
        // (scanOneIn never runs on a Direct Company Delivery shipment — see
        // ManifestServiceImpl.dispatch/markPickedUpForDirectDelivery). That money is
        // deliberately not attributed to any branch, on direct request.
        // A credit booking with a collection amount: its freight is billed, the amount is collected exactly like COD.
        boolean collectsForCustomer = DeliveryCollectionService.collectsForCustomer(saved, paymentMode);
        boolean cod = paymentMode.isCashOnDelivery() || collectsForCustomer;
        if ((paymentMode.isCollectAtDelivery() || collectsForCustomer) && saved.getDeliveryBranchId() != null) {
            // COD's amount is the consignee's, only real once actually collected here — TO_PAY
            // already debited its freight earlier, at in-scan (see scanOneIn), so it does not
            // repeat that debit on delivery. This is cash actually collected, a debit not a
            // commission, so it fires regardless of POD status, unlike the commission credits
            // creditDeliveryCommissionsIfEligible below.
            // Paid online: the money is in the company's Razorpay account, so the branch is not charged for it.
            if (cod && !paidOnline) {
                ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
                // A portal COD shipment collects the customer's COD amount (its freight was paid online); a counter one collects its freight.
                eventPublisher.publishEvent(new ShipmentEvent.CodCollectedAtDelivery(
                        saved.getId(), companyId, saved.getDeliveryBranchId(), saved.getShipmentNumber(),
                        collectsForCustomer ? saved.getCodAmount() : charge.getNetAmount(), Instant.now()));
            }
            // TO_PAY paid online: the freight debited from the branch at in-scan is credited back (once).
            if (!cod && paidOnline) {
                eventPublisher.publishEvent(new ShipmentEvent.ToPayPaidOnline(saved.getId(), companyId,
                        saved.getDeliveryBranchId(), saved.getShipmentNumber(), Instant.now()));
            }
        }
        // The amount collected for a business customer is the customer's money: it goes into their wallet (Phase 11.3).
        if (collectsForCustomer && saved.getBusinessCustomerId() != null && saved.getCodCollectedAt() == null) {
            saved.setCodCollectedAt(Instant.now());
            shipmentRepository.save(saved);
            eventPublisher.publishEvent(new ShipmentEvent.CodCollectedForCustomer(saved.getId(), companyId, saved.getBusinessCustomerId(),
                    saved.getShipmentNumber(), saved.getCodAmount(), Instant.now()));
        }

        // Collect-at-booking (PAID) commission normally credits at in-scan (see
        // publishInScanCommissionIfEarned/scanOneIn) — a Direct Company Delivery shipment
        // never gets a real in-scan, so it credits here instead, at the one moment every
        // Direct Company Delivery shipment does pass through. Booking-branch commission,
        // not delivery-branch — unaffected by there being no delivery branch.
        if (saved.getDeliveryBranchId() == null) {
            ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
            if (paymentMode.isCollectAtBooking() || counterCod(saved, charge)) {
                publishInScanCommissionIfEarned(saved, companyId, charge);
            }
        }

        // Covers the common case: POD Auto Verification already reached PASS before this
        // shipment was delivered (verify() runs against OUT_FOR_DELIVERY, ahead of "Complete
        // Delivery"). If POD isn't approved yet, this is a no-op — markPodApproved credits
        // it later instead, once approval actually happens.
        creditDeliveryCommissionsIfEligible(saved, companyId);

        if (command.installed() != null && saved.isInstallationRequired()) {
            return applyInstallation(saved, companyId, command.installed());
        }
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(DELIVERY_WRITERS)
    public Shipment recordInstallation(UUID shipmentId, boolean installed) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (shipment.getStatus() != ShipmentStatus.DELIVERED) {
            throw new BusinessRuleException("Shipment %s is %s: record the installation once it is delivered."
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        return applyInstallation(shipment, companyId, installed);
    }

    /**
     * The installation outcome of a delivered shipment (V218). Installed: the Charges Master's Installation Charges for this customer
     * and service type, on the shipment's packages / chargeable weight / freight, plus GST, is added to the shipment's charges (an
     * Installation Charges line, other charges, GST and net amount) and announced so a wallet-paid portal booking is debited. No
     * active Installation Charges in the Charges Master: recorded as installed with no charge, and the history says so.
     */
    private Shipment applyInstallation(Shipment shipment, UUID companyId, boolean installed) {
        if (!shipment.isInstallationRequired()) {
            throw new BusinessRuleException("Shipment %s was not booked with installation.".formatted(shipment.getShipmentNumber()));
        }
        if (shipment.getInstallationStatus() != null) {
            throw new BusinessRuleException("The installation of shipment %s is already recorded as %s."
                    .formatted(shipment.getShipmentNumber(), shipment.getInstallationStatus() == InstallationStatus.INSTALLED
                            ? "installed" : "not installed"));
        }
        shipment.setInstallationStatus(installed ? InstallationStatus.INSTALLED : InstallationStatus.NOT_INSTALLED);
        shipment.setInstallationRecordedAt(Instant.now());
        String note = installed ? "Installation done" : "Installation not done";
        BigDecimal withGst = BigDecimal.ZERO;
        if (installed) {
            ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", shipment.getId()));
            BigDecimal amount = paymentModeService.getById(shipment.getPaymentModeId()).isFreeOfCost() ? BigDecimal.ZERO
                    : installationAmount(shipment, charge);
            if (amount.signum() > 0) {
                BigDecimal gst = percentOf(amount, bookingGstPercentage(shipment.getBusinessCustomerId())).setScale(2, java.math.RoundingMode.HALF_UP);
                withGst = amount.add(gst);
                charge.setOtherCharges(nz(charge.getOtherCharges()).add(amount));
                charge.setGstAmount(nz(charge.getGstAmount()).add(gst));
                charge.setNetAmount(nz(charge.getNetAmount()).add(withGst));
                chargeRepository.save(charge);
                bookingChargeService.record(shipment.getId(), List.of(new com.courier.modules.charge.application.BookingChargeService.Line(
                        com.courier.modules.charge.domain.BookingChargeCode.INSTALLATION,
                        com.courier.modules.charge.domain.BookingChargeCode.INSTALLATION.label(), amount)));
                shipment.setInstallationCharge(amount);
                note = "Installation done: Installation Charges %s + GST %s".formatted(amount.toPlainString(), gst.toPlainString());
            } else {
                note = "Installation done: no Installation Charges set in the Charges Master, so nothing was charged";
            }
        }
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, saved.getStatus(), saved.getStatus(), note);
        auditService.record(AuditAction.SHIPMENT_INSTALLATION_RECORDED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "installed", installed, "charge", withGst.toPlainString()));
        if (withGst.signum() > 0) {
            eventPublisher.publishEvent(new ShipmentEvent.InstallationCharged(saved.getId(), companyId, saved.getShipmentNumber(),
                    withGst, Instant.now()));
        }
        return saved;
    }

    /** The Installation Charges before GST, or zero when the Charges Master has no active one for this customer. */
    private BigDecimal installationAmount(Shipment shipment, ShipmentCharge charge) {
        try {
            var resolved = bookingChargeService.resolve(shipment.getBusinessCustomerId(), shipment.getServiceTypeId(), shipment.getPackageTypeId(),
                    List.of(new com.courier.modules.charge.application.BookingChargeService.Picked(
                            com.courier.modules.charge.domain.BookingChargeCode.INSTALLATION, null)),
                    nz(charge.getFreight()), shipment.getChargeableWeight(), Math.max(1, shipment.getNumberOfPackages() == null ? 1 : shipment.getNumberOfPackages()), null, null);
            return resolved.othersTotal();
        } catch (BusinessRuleException notActive) {
            log.warn("Shipment {} was installed but Installation Charges are not active in the Charges Master: nothing charged",
                    shipment.getShipmentNumber());
            return BigDecimal.ZERO;
        }
    }

    // ------------------------------------------------------------- manual override

    @Override
    @Transactional
    @PreAuthorize(OVERRIDE_WRITERS + OpsMenuAccess.OVERRIDE)
    public OverrideStatusResult overrideStatus(UUID shipmentId, OverrideStatusCommand command) {
        // A refused deliver() falls through to a raw status write below, which would let a delivery person skip the
        // POD rule; they never force a status, whatever other role they also hold.
        if (SecurityUtils.requireCurrentUser().isRider()) {
            throw new com.courier.shared.exception.ForbiddenException("Delivery people cannot override a shipment's status.");
        }
        UUID companyId = requireCompany();
        if (!companySettingsService.get().isManualStatusOverrideEnabled()) {
            throw new BusinessRuleException("Manual status override is not enabled for this company "
                    + "— turn it on in Company Settings > Shipment first.");
        }
        if (command.reason() == null || command.reason().isBlank()) {
            throw new BusinessRuleException("A reason is required to override a shipment's status.");
        }
        if (command.targetStatus() == null) {
            throw new BusinessRuleException("A target status is required.");
        }

        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        ShipmentStatus previous = shipment.getStatus();
        ShipmentStatus target = command.targetStatus();
        if (previous.isTerminal()) {
            throw new BusinessRuleException("Shipment %s is %s, a final status — it cannot be "
                    .formatted(shipment.getShipmentNumber(), previous) + "overridden any further.");
        }
        if (previous == target) {
            throw new BusinessRuleException(
                    "Shipment %s is already %s.".formatted(shipment.getShipmentNumber(), target));
        }
        String reason = command.reason().trim();

        // Prefer the real service method when it covers this target — money/wallet/POD side
        // effects fire exactly as they would from the normal screen. Any precondition it
        // refuses (wrong current status, missing DeliveryAssignment, ...) falls through to the
        // raw write below instead of failing the whole call — an override must never block.
        try {
            switch (target) {
                case OUT_FOR_DELIVERY -> {
                    if (command.deliveryUserId() == null) {
                        throw new BusinessRuleException(
                                "A delivery user is required to override to OUT_FOR_DELIVERY.");
                    }
                    BulkMovementResult result = assignOutForDelivery(List.of(shipmentId), command.deliveryUserId(),
                            command.vehicleId(), command.fuelCost(), command.deliveryCharge());
                    MovementOutcome outcome = result.results().get(0);
                    if (!outcome.success()) {
                        throw new BusinessRuleException(outcome.message());
                    }
                    return new OverrideStatusResult(loadOrThrow(shipmentId, companyId), true, null);
                }
                case DELIVERED -> {
                    if (command.receiverName() == null || command.receiverName().isBlank()) {
                        throw new BusinessRuleException(
                                "A receiver name is required to override to DELIVERED.");
                    }
                    Shipment delivered = deliver(shipmentId, new DeliverCommand(command.receiverName(),
                            reason, command.otp(), command.signatureUrl(), command.photoUrl()));
                    return new OverrideStatusResult(delivered, true, null);
                }
                case CANCELLED -> {
                    return new OverrideStatusResult(cancel(shipmentId, reason), true, null);
                }
                default -> {
                    // No single-shipment real method covers this edge: DISPATCHED/IN_SCAN only
                    // ever happen as part of a manifest-wide THC dispatch (vehicle/driver, every
                    // shipment on that manifest together); BOOKED/READY_FOR_MANIFEST/
                    // MANIFEST_CREATED/RETURNED have no dedicated writer at all. Falls through.
                }
            }
        } catch (BusinessRuleException | ResourceNotFoundException preconditionNotMet) {
            // Real method exists but refused this shipment's current state — fall through.
        }

        shipment.forceStatus(target);
        // BOOKED / READY_FOR_MANIFEST mean "waiting for a manifest": the shipment is on none, else DRS and the
        // tracking page keep treating it as on the old one (which may later be deleted).
        UUID leftManifest = null;
        if ((target == ShipmentStatus.BOOKED || target == ShipmentStatus.READY_FOR_MANIFEST) && shipment.getManifestId() != null) {
            leftManifest = shipment.getManifestId();
            shipment.setManifestId(null);
        }
        Shipment saved = shipmentRepository.save(shipment);
        appendManualOverrideHistory(saved, companyId, previous, target,
                leftManifest == null ? reason : reason + " (removed from its manifest)");
        auditService.record(AuditAction.SHIPMENT_STATUS_OVERRIDDEN, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "from", previous.name(),
                        "to", target.name(), "reason", reason));
        log.info("Shipment {} ({}) status manually force-overridden {} -> {} in company {} by {}: {}",
                saved.getShipmentNumber(), saved.getId(), previous, target, companyId, currentActor(), reason);

        String warning = previous + " -> " + target + " has no matching normal step, so no automatic "
                + "money/wallet/POD processing ran for this jump — check manually if needed.";
        return new OverrideStatusResult(saved, false, warning);
    }

    // ------------------------------------------------------------- admin POD

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')" + OpsMenuAccess.POD_COMPANY_UPLOAD)
    public Shipment markDeliveredForPod(UUID shipmentId, String receiverName, LocalDate deliveredOn, String remarks) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        ShipmentStatus previous = shipment.getStatus();
        if (previous == ShipmentStatus.DELIVERED) {
            return shipment;
        }
        if (previous == ShipmentStatus.CANCELLED || previous == ShipmentStatus.RETURNED) {
            throw new BusinessRuleException("Shipment %s is %s; a POD cannot mark it delivered."
                    .formatted(shipment.getShipmentNumber(), previous));
        }
        if (receiverName == null || receiverName.isBlank()) {
            throw new BusinessRuleException("Enter the receiver's name to mark the shipment delivered.");
        }
        java.time.ZoneId india = java.time.ZoneId.of("Asia/Kolkata");
        LocalDate today = LocalDate.now(india);
        if (deliveredOn != null && deliveredOn.isAfter(today)) {
            throw new BusinessRuleException("The delivered date cannot be in the future.");
        }
        String receiver = receiverName.trim().length() > 150 ? receiverName.trim().substring(0, 150) : receiverName.trim();
        String note = remarks == null || remarks.isBlank() ? null : remarks.trim();

        // Out for delivery: the normal delivery, so its money and commissions run as from the delivery screen.
        if (previous == ShipmentStatus.OUT_FOR_DELIVERY && !shipment.isRto()) {
            try {
                return deliver(shipmentId, new DeliverCommand(receiver, note, null, null, null, null, null,
                        deliveredOn, null, null));
            } catch (BusinessRuleException | ResourceNotFoundException notTheNormalWay) {
                log.info("Shipment {} not delivered the normal way for an admin POD ({}); marking it delivered directly",
                        shipment.getShipmentNumber(), notTheNormalWay.getMessage());
            }
        }

        Instant at = deliveredOn == null || !deliveredOn.isBefore(today) ? Instant.now()
                : deliveredOn.atTime(12, 0).atZone(india).toInstant();
        DeliveryAssignment assignment = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseGet(() -> {
                    DeliveryAssignment fresh = DeliveryAssignment.builder()
                            .shipmentId(shipmentId)
                            .deliveryBranchId(firstNonNull(shipment.getDeliveryBranchId(), shipment.getCurrentLocationId(),
                                    shipment.getBookingBranchId()))
                            .assignedAt(at)
                            .build();
                    fresh.setCompanyId(companyId);
                    return fresh;
                });
        if (assignment.getStatus() == DeliveryAssignmentStatus.DELIVERED) {
            assignment.setDeliveredAt(at);
            assignment.setReceiverName(receiver);
        } else {
            if (assignment.getAssignedAt() != null && assignment.getAssignedAt().isAfter(at)) {
                assignment.setAssignedAt(at);
            }
            assignment.markDelivered(receiver, note, null, null, null, at);
        }
        deliveryAssignmentRepository.save(assignment);

        shipment.forceStatus(ShipmentStatus.DELIVERED);
        shipment.setUndeliveredOpen(false);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.DELIVERED,
                "Delivered to " + receiver + " (POD added by admin)" + (note == null ? "" : " — " + note),
                assignment.getDeliveryBranchId(), saved.getManifestId(), null);
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", saved.getShipmentNumber());
        details.put("receiverName", receiver);
        details.put("from", previous.name());
        auditService.record(AuditAction.SHIPMENT_DELIVERED, ENTITY, saved.getId(), details);
        log.info("Shipment {} ({}) marked delivered from {} for an admin POD by {}", saved.getShipmentNumber(),
                saved.getId(), previous, currentActor());
        eventPublisher.publishEvent(new ShipmentEvent.Delivered(saved.getId(), companyId, Instant.now()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Shipment removePod(UUID shipmentId, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        List<ShipmentAsset> pod = shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(a -> a.getAssetType() == ShipmentAssetType.POD
                        && ("PHOTO".equals(a.getKind()) || "SIGNATURE".equals(a.getKind())))
                .toList();
        if (pod.isEmpty()) {
            throw new BusinessRuleException("Shipment %s has no POD photo or signature to remove."
                    .formatted(shipment.getShipmentNumber()));
        }
        Instant now = Instant.now();
        UUID by = SecurityUtils.getCurrentUserId().orElse(null);
        for (ShipmentAsset a : pod) {
            a.setRemovedAt(now);
            a.setRemovedBy(by);
        }
        shipmentAssetRepository.saveAll(pod);

        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", shipment.getShipmentNumber());
        details.put("removed", pod.stream().map(a -> a.getKind().toLowerCase(java.util.Locale.ROOT)).distinct()
                .collect(Collectors.joining(", ")));
        if (reason != null && !reason.isBlank()) {
            details.put("reason", reason.trim().length() > 255 ? reason.trim().substring(0, 255) : reason.trim());
        }
        auditService.record(AuditAction.SHIPMENT_POD_REMOVED, ENTITY, shipmentId, details);
        log.info("Shipment {} ({}) POD removed ({} files) by {}", shipment.getShipmentNumber(), shipmentId, pod.size(),
                currentActor());
        return shipment;
    }

    /** Asset kinds of the files office staff attach from the tracking page; never the POD PHOTO/SIGNATURE or a PROOF photo. */
    static final Map<String, String> ATTACHMENT_KINDS = Map.of("POD", "ATT_POD", "PROOF", "ATT_PROOF");
    private static final Set<String> ATTACHMENT_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "heic", "pdf");

    private static boolean isAttachment(ShipmentAsset a) {
        return a.getAssetType() == ShipmentAssetType.POD && ATTACHMENT_KINDS.containsValue(a.getKind());
    }

    @Override
    @Transactional
    @PreAuthorize("hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.BRANCH_MANAGER + "', '" + Roles.HUB_MANAGER
            + "', '" + Roles.OPERATOR + "')" + DeliveryAccess.OR_BOOKING_STAFF)
    public ShipmentAsset addPodAttachment(UUID shipmentId, AddPodAttachmentCommand command) {
        UUID companyId = requireCompany();
        // Locked first so two uploads at once cannot both pass the cap check.
        Shipment shipment = shipmentRepository.findByIdWithinCompanyForUpdate(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, shipmentId));
        String type = command.type() == null ? "" : command.type().trim().toUpperCase(java.util.Locale.ROOT);
        String kind = ATTACHMENT_KINDS.get(type);
        if (kind == null) {
            throw new BusinessRuleException("Type must be POD or PROOF.");
        }
        if (command.content() == null || command.content().length == 0) {
            throw new BusinessRuleException("The file is empty.");
        }
        String extension = extensionOf(command.filename());
        if (!ATTACHMENT_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images or PDF can be attached.");
        }
        long count = shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(ShipmentServiceImpl::isAttachment).count();
        if (count >= MAX_POD_ATTACHMENTS) {
            throw new BusinessRuleException("Up to %d POD/proof files per shipment. Remove one to add another."
                    .formatted(MAX_POD_ATTACHMENTS));
        }

        String key = "%s/%s/%s-%s.%s".formatted(companyId, shipmentId, kind.toLowerCase(java.util.Locale.ROOT),
                UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "pod"));
        ShipmentAsset asset = ShipmentAsset.builder()
                .shipmentId(shipmentId)
                .assetType(ShipmentAssetType.POD)
                .kind(kind)
                .assetUrl(stored.url())
                .build();
        asset.setCompanyId(companyId);
        ShipmentAsset saved = shipmentAssetRepository.save(asset);

        auditService.record(AuditAction.SHIPMENT_POD_UPLOADED, ENTITY, shipmentId,
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "kind", type, "attachment", "true"));
        log.info("Shipment {} ({}) {} file attached by {}", shipment.getShipmentNumber(), shipmentId, type,
                currentActor());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentAsset> podAttachments(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        return shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                .filter(ShipmentServiceImpl::isAttachment).toList();
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public void removePodAttachment(UUID shipmentId, UUID attachmentId, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        ShipmentAsset asset = shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(ShipmentServiceImpl::isAttachment).filter(a -> a.getId().equals(attachmentId))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("POD file", attachmentId));
        asset.setRemovedAt(Instant.now());
        asset.setRemovedBy(SecurityUtils.getCurrentUserId().orElse(null));
        shipmentAssetRepository.save(asset);

        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("shipmentNumber", shipment.getShipmentNumber());
        details.put("removed", "ATT_POD".equals(asset.getKind()) ? "pod file" : "proof file");
        if (reason != null && !reason.isBlank()) {
            details.put("reason", reason.trim().length() > 255 ? reason.trim().substring(0, 255) : reason.trim());
        }
        auditService.record(AuditAction.SHIPMENT_POD_REMOVED, ENTITY, shipmentId, details);
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) return v;
        }
        return null;
    }

    private void appendManualOverrideHistory(Shipment shipment, UUID companyId, ShipmentStatus previous,
                                              ShipmentStatus status, String reason) {
        ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                .shipmentId(shipment.getId())
                .manifestId(shipment.getManifestId())
                .status(status)
                .previousStatus(previous)
                .remarks("Manual override: " + reason)
                .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                .changedAt(Instant.now())
                .manualOverride(true)
                .build();
        entry.setCompanyId(companyId);
        historyRepository.save(entry);
    }

    /**
     * Credits DRS charge, weight-based delivery commission and (for a collect-at-delivery
     * shipment) the booking branch's TO_PAY/COD commission — but only once, and only once
     * the shipment is both {@code DELIVERED} and {@code podApproved}. Called from {@link
     * #deliver} itself (POD already approved before delivery) and from {@link
     * #markPodApproved} (POD approved after delivery already happened) — whichever of the
     * two conditions is satisfied second is the one that actually triggers the credit.
     */
    private void creditDeliveryCommissionsIfEligible(Shipment shipment, UUID companyId) {
        if (shipment.getStatus() != ShipmentStatus.DELIVERED || !shipment.isPodApproved()
                || shipment.isCommissionCredited()) {
            return;
        }

        PaymentMode paymentMode = paymentModeService.getById(shipment.getPaymentModeId());
        if (paymentMode.isCollectAtDelivery()) {
            ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", shipment.getId()));
            // A COD booking with a COD charge had its freight paid at booking or billed: nothing to earn on at delivery.
            if (charge.getCodCharge() == null || charge.getCodCharge().signum() == 0) {
                publishDeliveryCommissionIfEarned(shipment, companyId, charge);
            }
        }

        // DRS charge and delivery-weight commission are both a *delivery branch's* own
        // configured rates, credited to that branch's wallet — a Direct Company Delivery
        // shipment has no delivery branch to own either rate or receive either credit, so
        // both are skipped for it entirely, on direct request (not deferred anywhere else).
        if (shipment.getDeliveryBranchId() != null) {
            int totalQty = itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                    .mapToInt(ShipmentItem::getQuantity).sum();
            com.courier.modules.company.domain.Branch deliveryBranch = branchService.getById(shipment.getDeliveryBranchId());
            if (deliveryBranch.getBranchType() == com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER) {
                // A partner is paid from its own delivery rate card (pdp module), not the branch
                // DRS / delivery-weight commission fields — publish for it and skip those two.
                eventPublisher.publishEvent(new ShipmentEvent.PartnerDeliveryEarned(
                        shipment.getId(), companyId, shipment.getDeliveryBranchId(), shipment.getShipmentNumber(),
                        shipment.getDeliveryPincode(),
                        shipment.getChargeableWeight() != null && shipment.getChargeableWeight().signum() > 0
                                ? shipment.getChargeableWeight() : shipment.getActualWeight(),
                        Instant.now()));
                shipment.setCommissionCredited(true);
                shipmentRepository.save(shipment);
                return;
            }
            BigDecimal drsCharge = deliveryBranch.getDrsChargePerQty().multiply(BigDecimal.valueOf(totalQty));
            if (drsCharge.compareTo(BigDecimal.ZERO) > 0) {
                eventPublisher.publishEvent(new ShipmentEvent.DrsChargeApplicable(
                        shipment.getId(), companyId, shipment.getDeliveryBranchId(), shipment.getShipmentNumber(),
                        drsCharge, Instant.now()));
            }

            // Independent of DRS charge: a per-kg commission on the shipment's own chargeable
            // weight, with a floor so a very light shipment still earns the floor's worth.
            BigDecimal chargeableWeight = shipment.getChargeableWeight() == null
                    ? BigDecimal.ZERO : shipment.getChargeableWeight();
            BigDecimal billableWeight = chargeableWeight.max(deliveryBranch.getDeliveryCommissionMinWeightKg());
            BigDecimal deliveryWeightCommission = deliveryBranch.getDeliveryCommissionRatePerKg()
                    .multiply(billableWeight);
            if (deliveryWeightCommission.compareTo(BigDecimal.ZERO) > 0) {
                eventPublisher.publishEvent(new ShipmentEvent.DeliveryWeightCommissionApplicable(
                        shipment.getId(), companyId, shipment.getDeliveryBranchId(), shipment.getShipmentNumber(),
                        deliveryWeightCommission, Instant.now()));
            }
        }

        shipment.setCommissionCredited(true);
        shipmentRepository.save(shipment);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public void requireOwnDelivery(UUID shipmentId) {
        requireOwnDeliveryIfDeliveryPerson(shipmentId, requireCompany());
        requireOwnBranchIfCreatedRole(shipmentId, requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public boolean ownDeliveredWithin(UUID shipmentId, java.time.Duration window) {
        UUID me = SecurityUtils.requireCurrentUser().userId();
        Instant since = Instant.now().minus(window);
        return deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, requireCompany())
                .filter(a -> a.getStatus() == DeliveryAssignmentStatus.DELIVERED)
                .filter(a -> me.equals(a.getDeliveryUserId()))
                .filter(a -> a.getDeliveredAt() != null && !a.getDeliveredAt().isBefore(since))
                .isPresent();
    }

    /**
     * A delivery person may act only on a shipment assigned to them: anything else is "not found" (404, not 403), so
     * other people's shipments are not revealed. No-op for every other caller.
     */
    private void requireOwnDeliveryIfDeliveryPerson(UUID shipmentId, UUID companyId) {
        if (!ownDeliveryOrNotDeliveryPerson(shipmentId, companyId)) {
            throw new ResourceNotFoundException("Shipment", shipmentId);
        }
    }

    /** True for every caller but a delivery person; for one, true only when the shipment is assigned to them. */
    private boolean ownDeliveryOrNotDeliveryPerson(UUID shipmentId, UUID companyId) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (!caller.isRider()) {
            return true;
        }
        return deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId)
                .map(a -> caller.userId().equals(a.getDeliveryUserId()))
                .orElse(false);
    }

    /**
     * The POD rule for closing a delivery (V209):
     * <ol>
     *   <li>A caller holding {@code DELIVERY_PERSON} needs the shipment's latest POD verification to be captured by the
     *       app, not {@code FAIL}, and uploaded after the current dispatch ({@link #currentDispatchAt}); they may not
     *       send a photo or signature url with this call, and they may never override. This applies only when the
     *       company's {@code podPhotoRequired} setting is on, or the delivery branch is a Pickup-Delivery Partner;
     *       otherwise the photo is optional for them (V286).</li>
     *   <li>Office staff closing a shipment assigned to a delivery person, with no usable POD photo on file (a POD
     *       {@code PHOTO} asset, one sent with this call, or a non-{@code FAIL} verification), must give an
     *       {@code overrideReason} ({@code OTHER} needs a note); it is recorded on the assignment with the caller and
     *       the time, and {@link #deliver} audits it. The Pickup-Delivery Partner photo rule still applies.</li>
     *   <li>Everything else: unchanged, including the Pickup-Delivery Partner rule.</li>
     * </ol>
     */
    private void requirePod(Shipment shipment, UUID companyId, DeliverCommand command, DeliveryAssignment assignment) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isRider()) {
            if (command.overrideReason() != null) {
                throw new BusinessRuleException("Only office staff can deliver without POD.");
            }
            // The app's POD upload is the only POD a delivery person gives: a url sent here would be stored as a POD
            // asset and shown as the POD photo in place of the stamped one.
            if (notBlank(command.photoUrl()) || notBlank(command.signatureUrl())) {
                throw new BusinessRuleException("A delivery person's POD comes from the app upload only: do not send "
                        + "photoUrl or signatureUrl.");
            }
            // Company Settings → Shipment → POD photo required. Off: the photo is optional at delivery (one uploaded
            // stays linked as before, and a delivery without one is listed as POD pending for staff to chase). A
            // Pickup-Delivery Partner delivery still needs its photo, so it keeps the app POD rule below.
            if (!companySettingsService.get().isPodPhotoRequired() && !isPartnerDelivery(shipment)) {
                return;
            }
            Instant dispatchedAt = currentDispatchAt(shipment, companyId, assignment);
            var usable = podVerificationRepository.findLatestByShipmentIdWithinCompany(shipment.getId(), companyId)
                    .filter(v -> v.isAppCaptured()
                            && v.getVerificationStatus() != com.courier.modules.pod.domain.PodVerificationStatus.FAIL);
            if (usable.isPresent() && !uploadedAfter(usable.get(), dispatchedAt)) {
                throw new BusinessRuleException(("The POD photo on file is from an earlier delivery attempt. "
                        + "Take a new POD photo for %s.").formatted(shipment.getShipmentNumber()));
            }
            if (usable.isEmpty()) {
                throw new BusinessRuleException("Upload the POD photo from the app before marking %s delivered."
                        .formatted(shipment.getShipmentNumber()));
            }
            return;
        }
        if ((userLookup.hasRole(assignment.getDeliveryUserId(), companyId, Roles.DELIVERY_PERSON)
                || userLookup.hasRole(assignment.getDeliveryUserId(), companyId, Roles.DELIVERY_OPERATOR))
                && !usablePodPhotoOnFile(shipment, companyId, command)) {
            if (command.overrideReason() == null) {
                throw new BusinessRuleException(("Shipment %s is with a delivery person and has no POD photo. To deliver "
                        + "it without POD, give an overrideReason (PHONE_BROKEN, UPLOAD_FAILED, COURIER_PARTNER or OTHER with an "
                        + "overrideNote).").formatted(shipment.getShipmentNumber()));
            }
            // An override waives the delivery-person POD rule only, never the Pickup-Delivery Partner photo rule.
            requirePodForPartnerDelivery(shipment, companyId, command);
            assignment.recordPodOverride(command.overrideReason(), command.overrideNote(), caller.userId(), Instant.now());
            return;
        }
        requirePodForPartnerDelivery(shipment, companyId, command);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * When the shipment went out on its current delivery attempt: the later of the assignment's {@code assignedAt}
     * (set on the first Out For Delivery and on every reassignment) and the latest {@code OUT_FOR_DELIVERY} history
     * entry. The history entry matters when a parcel is added back onto an existing run ({@link #addToDrs}), which
     * keeps the run's earlier {@code assignedAt}.
     */
    private Instant currentDispatchAt(Shipment shipment, UUID companyId, DeliveryAssignment assignment) {
        Instant at = assignment.getAssignedAt();
        for (ShipmentStatusHistory h : historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId)) {
            if (h.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY && h.getChangedAt() != null
                    && (at == null || h.getChangedAt().isAfter(at))) {
                at = h.getChangedAt();
            }
        }
        return at;
    }

    /** The verification was stored (server time) after {@code dispatchedAt}; one with no time on record does not count. */
    private static boolean uploadedAfter(com.courier.modules.pod.domain.PodVerification v, Instant dispatchedAt) {
        Instant uploaded = v.getCreatedAt() != null ? v.getCreatedAt() : v.getVerifiedAt();
        if (uploaded == null) {
            return false;
        }
        return dispatchedAt == null || uploaded.isAfter(dispatchedAt);
    }

    /** A POD photo sent with this call or stored as a {@code POD/PHOTO} asset, or a verification that did not fail. */
    private boolean usablePodPhotoOnFile(Shipment shipment, UUID companyId, DeliverCommand command) {
        if (command.photoUrl() != null && !command.photoUrl().isBlank()) {
            return true;
        }
        if (shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                .anyMatch(a -> a.getAssetType() == ShipmentAssetType.POD && "PHOTO".equals(a.getKind()))) {
            return true;
        }
        return podVerificationRepository.findLatestByShipmentIdWithinCompany(shipment.getId(), companyId)
                .filter(v -> v.getVerificationStatus() != com.courier.modules.pod.domain.PodVerificationStatus.FAIL)
                .isPresent();
    }

    /**
     * A Pickup-Delivery Partner may only mark a shipment delivered with a POD photo on file —
     * sent with this call, or already captured (POD Auto Verification stores it before
     * "Complete Delivery"). Every other delivery branch keeps POD optional at this step.
     */
    private void requirePodForPartnerDelivery(Shipment shipment, UUID companyId, DeliverCommand command) {
        if (!isPartnerDelivery(shipment)) {
            return;
        }
        boolean photoOnFile = command.photoUrl() != null && !command.photoUrl().isBlank()
                || shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                        .anyMatch(a -> a.getAssetType() == ShipmentAssetType.POD && "PHOTO".equals(a.getKind()));
        if (!photoOnFile) {
            throw new BusinessRuleException("A POD photo is required before a Pickup-Delivery Partner can mark "
                    + "shipment %s delivered. Upload the POD first.".formatted(shipment.getShipmentNumber()));
        }
    }

    /** The shipment's delivery branch is a Pickup-Delivery Partner. */
    private boolean isPartnerDelivery(Shipment shipment) {
        if (shipment.getDeliveryBranchId() == null) {
            return false;
        }
        com.courier.modules.company.domain.Branch deliveryBranch = branchService.getById(shipment.getDeliveryBranchId());
        return deliveryBranch.getBranchType() == com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.POD_APPROVE + OpsMenuAccess.POD_COMPANY_UPLOAD)
    public void markPodApproved(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        if (!shipment.isPodApproved()) {
            shipment.setPodApproved(true);
            shipment = shipmentRepository.save(shipment);
        }
        creditDeliveryCommissionsIfEligible(shipment, companyId);
    }

    /** Persists one asset row if {@code url} is actually present — {@code deliver()} calls
     *  this once for signature and once for photo, either of which is commonly blank. */
    private void recordAsset(UUID shipmentId, UUID companyId, ShipmentAssetType type, String kind, String url) {
        if (url == null || url.isBlank()) {
            return;
        }
        shipmentAssetRepository.save(ShipmentAsset.builder()
                .shipmentId(shipmentId)
                .assetType(type)
                .kind(kind)
                .assetUrl(url.trim())
                .build());
    }

    @Override
    @Transactional
    @PreAuthorize(DELIVERY_WRITERS + OpsMenuAccess.DELIVER + OpsMenuAccess.POD_COMPANY_UPLOAD + OpsMenuAccess.POD_BULK_UPLOAD + DeliveryAccess.OR_BOOKING_STAFF)
    public ShipmentAsset attachPodAsset(UUID shipmentId, String kind, String url) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(loadOrThrow(shipmentId, companyId));
        ShipmentAsset asset = ShipmentAsset.builder()
                .shipmentId(shipmentId)
                .assetType(ShipmentAssetType.POD)
                .kind(kind)
                .assetUrl(url.trim())
                .build();
        ShipmentAsset saved = shipmentAssetRepository.save(asset);
        eventPublisher.publishEvent(new ShipmentEvent.PodAttached(shipmentId, companyId, Instant.now()));
        return saved;
    }

    private static final Set<String> BOOKING_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "heic");

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.BOOK + OpsMenuAccess.SEARCH_UPDATE + BookingDeskAccess.OR_DESK_UPLOAD)
    public String uploadShipmentImage(UUID shipmentId, UploadShipmentImageCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        requireDeskOwnBranch(shipment);

        String extension = extensionOf(command.filename());
        if (!BOOKING_IMAGE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images are accepted for a shipment photo.");
        }

        String key = "%s/%s/photo-%s.%s".formatted(companyId, shipmentId, UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "shipment-photo"));

        recordAsset(shipmentId, companyId, ShipmentAssetType.BOOKING, "PHOTO", stored.url());

        auditService.record(AuditAction.SHIPMENT_IMAGE_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber()));

        return stored.url();
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.IN_SCAN)
    public String uploadInScanPhoto(UploadInScanPhotoCommand command) {
        UUID companyId = requireCompany();
        // No shipment or branch is named yet: a created role only needs a branch of their own to receive at.
        if (createdRoleOutside(own -> true)) {
            throw new ResourceNotFoundException("You have no branch to receive shipments at.");
        }

        String extension = extensionOf(command.filename());
        if (!BOOKING_IMAGE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images are accepted for an In Scan photo.");
        }

        String key = "%s/in-scan/photo-%s.%s".formatted(companyId, UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "in-scan-photo"));
        return stored.url();
    }

    private static final Set<String> POD_FILE_KINDS = Set.of("PHOTO", "SIGNATURE");

    /** Original-filename extension -> accepted, deliberately not the declared
     *  {@code Content-Type} header: browsers set that inconsistently for some video/HEIC
     *  variants, while the extension the user actually picked is what ends up in the S3
     *  key anyway. */
    private static final Set<String> POD_FILE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "heic", "mp4", "mov", "pdf");

    @Override
    @Transactional
    @PreAuthorize(DELIVERY_WRITERS + OpsMenuAccess.DELIVER + OpsMenuAccess.POD_COMPANY_UPLOAD + OpsMenuAccess.POD_BULK_UPLOAD + DeliveryAccess.OR_BOOKING_STAFF)
    public String uploadPodFile(UUID shipmentId, UploadPodFileCommand command) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);

        String kind = command.kind() == null ? "" : command.kind().trim().toUpperCase();
        if (!POD_FILE_KINDS.contains(kind)) {
            throw new BusinessRuleException("File kind must be one of " + POD_FILE_KINDS + ".");
        }
        String extension = extensionOf(command.filename());
        if (!POD_FILE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images, MP4/MOV video, or PDF are accepted for "
                            + "proof of delivery.");
        }

        String key = "%s/%s/%s-%s.%s".formatted(companyId, shipmentId, kind.toLowerCase(),
                UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "pod"));

        auditService.record(AuditAction.SHIPMENT_POD_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "kind", kind));

        return stored.url();
    }

    private static final int MAX_PROOF_PHOTOS = 5;
    private static final java.time.Duration PROOF_AFTER_DELIVERY_WINDOW = java.time.Duration.ofDays(7);

    @Override
    @Transactional
    @PreAuthorize(DELIVERY_WRITERS + DeliveryAccess.OR_BOOKING_STAFF)
    public List<ShipmentAsset> addProofPhoto(UUID shipmentId, AddProofPhotoCommand command) {
        UUID companyId = requireCompany();
        // The lock must be the first statement of the transaction. On InnoDB (REPEATABLE READ) the first plain read
        // fixes the transaction's snapshot; a read made before the lock would keep seeing the old data after the lock
        // wait ends, and miss a photo the other request just committed. So no ownership or other lookup comes before it.
        // The dedupe check, the cap check and the insert then run one at a time per shipment.
        Shipment shipment = shipmentRepository.findByIdWithinCompanyForUpdate(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, shipmentId));
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);

        if (shipment.getStatus() == ShipmentStatus.DELIVERED) {
            // After delivery, as for the POD itself: only the caller's own delivery of the last 7 days.
            if (!ownDeliveredWithin(shipmentId, PROOF_AFTER_DELIVERY_WINDOW)) {
                throw new BusinessRuleException(
                        "Proof photos after delivery are only for your own deliveries of the last 7 days.");
            }
        } else if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Proof photos can only be added while the shipment is out for delivery.");
        }
        if (command.capturedAt() == null) {
            throw new BusinessRuleException("The time the photo was taken (capturedAt) is required.");
        }
        String extension = extensionOf(command.filename());
        if (!BOOKING_IMAGE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images are accepted for a proof photo.");
        }

        DeliveryAssignment assignment = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new BusinessRuleException("This shipment has no delivery assignment."));
        Instant dispatchedAt = currentDispatchAt(shipment, companyId, assignment);

        // This attempt's proof photos (newest first): stored after the current dispatch, so a fresh attempt starts from zero.
        List<ShipmentAsset> attempt = new ArrayList<>(
                shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                        .filter(ShipmentServiceImpl::isProofPhoto)
                        .filter(a -> inAttempt(a, dispatchedAt)).toList());

        // Idempotent on (shipment, capturedAt) within this attempt, at millisecond precision: a retried upload is not stored or counted twice.
        Instant capturedMs = command.capturedAt().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        if (attempt.stream().anyMatch(a -> a.getCapturedAt() != null
                && a.getCapturedAt().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).equals(capturedMs))) {
            Collections.reverse(attempt);
            return attempt;
        }
        if (attempt.size() >= MAX_PROOF_PHOTOS) {
            throw new BusinessRuleException("Up to 5 proof photos per delivery.");
        }

        String key = "%s/%s/proof-%s.%s".formatted(companyId, shipmentId, UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "pod"));

        boolean located = !Boolean.FALSE.equals(command.locationAvailable());
        ShipmentAsset saved = shipmentAssetRepository.save(ShipmentAsset.builder()
                .shipmentId(shipmentId)
                .assetType(ShipmentAssetType.POD)
                .kind("PROOF")
                .assetUrl(stored.url())
                .capturedAt(command.capturedAt())
                .latitude(located ? command.latitude() : null)
                .longitude(located ? command.longitude() : null)
                .accuracyM(located ? command.accuracyM() : null)
                .locationAvailable(command.locationAvailable())
                .build());

        auditService.record(AuditAction.SHIPMENT_POD_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "kind", "PROOF"));

        // Repository order is newest first; the response is oldest first, with the new photo last.
        Collections.reverse(attempt);
        attempt.add(saved);
        return attempt;
    }

    private static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 || dot == filename.length() - 1 ? "" : filename.substring(dot + 1).toLowerCase();
    }

    // MANIFEST_CREATED doubles as "Loading Sheet Created" (V20, on direct request) — one
    // milestone, not two; see ShipmentStatus's own class doc.
    private static final Map<ShipmentStatus, String> TIMELINE_LABELS = Map.of(
            ShipmentStatus.BOOKED, "Booked",
            ShipmentStatus.MANIFEST_CREATED, "Loading Sheet Created",
            ShipmentStatus.DISPATCHED, "Dispatched",
            ShipmentStatus.IN_SCAN, "Received",
            ShipmentStatus.OUT_FOR_DELIVERY, "DRS",
            ShipmentStatus.DELIVERED, "Delivered");

    private static final List<ShipmentStatus> TIMELINE_ORDER = List.of(
            ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED,
            ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY,
            ShipmentStatus.DELIVERED);

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<TimelineStep> timeline(UUID shipmentId) {
        UUID companyId = requireCompany();
        requireOwnDeliveryIfDeliveryPerson(shipmentId, companyId);
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        requireOwnBranchIfCreatedRole(shipment);
        Map<ShipmentStatus, ShipmentStatusHistory> reached = com.courier.modules.shipment.domain.ShipmentSteps.reached(
                historyRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId));

        List<TimelineStep> steps = new ArrayList<>(TIMELINE_ORDER.size());
        for (ShipmentStatus status : TIMELINE_ORDER) {
            ShipmentStatusHistory entry = reached.get(status);
            steps.add(new TimelineStep(status, TIMELINE_LABELS.get(status),
                    entry == null ? null : entry.getChangedAt(),
                    entry == null ? null : entry.getChangedBy(),
                    entry != null));
        }
        return steps;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<DrsSummary> listDrs(LocalDate from, LocalDate to, UUID deliveryBranchId) {
        UUID companyId = requireCompany();
        // A delivery person only ever sees their own runs: the branch argument is ignored.
        UUID ownOnly = deliveryPersonId();
        LocalDate rangeFrom = from != null ? from : LocalDate.now().minusDays(30);
        LocalDate rangeTo = to != null ? to : LocalDate.now();
        Instant start = rangeFrom.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = rangeTo.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        List<DeliveryAssignment> rows;
        if (ownOnly != null) {
            rows = deliveryAssignmentRepository.findByDeliveryUserAndAssignedAtBetween(companyId, ownOnly, start, end);
        } else if (deliveryBranchId != null) {
            rows = deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(companyId, deliveryBranchId, start, end);
        } else {
            rows = deliveryAssignmentRepository.findByCompanyAndAssignedAtBetween(companyId, start, end);
        }

        Map<UUID, String> names = new java.util.HashMap<>();
        // Read once for every run: a branch has hundreds of runs in the range, and Scan loads this list after each action.
        Map<UUID, Instant> failedAt = failedDeliveriesOf(rows, companyId);
        return rows.stream()
                // One row per DRS number: two runs the same day with the same delivery boy stay apart. Rows from before
                // DRS numbers existed (null) still group by delivery boy + branch + day.
                .collect(Collectors.groupingBy(d -> new DrsGroupKey(d.getDeliveryUserId(), d.getCoLoaderId(), d.getVendorBranchId(),
                        d.getDeliveryBranchId(), d.getAssignedAt().atZone(ZoneOffset.UTC).toLocalDate(), d.getDrsNumber())))
                .entrySet().stream()
                .map(e -> {
                    long delivered = e.getValue().stream()
                            .filter(d -> d.getStatus() == DeliveryAssignmentStatus.DELIVERED).count();
                    int failed = failedOnRun(e.getValue(), failedAt);
                    return new DrsSummary(e.getKey().deliveryUserId(), e.getKey().deliveryBranchId(),
                            e.getKey().runDate(), representativeDrsNumber(e.getValue()), e.getValue().size(),
                            (int) delivered, e.getValue().size() - (int) delivered - failed, e.getKey().coLoaderId(),
                            failed, e.getKey().vendorBranchId(),
                            e.getValue().stream().anyMatch(DeliveryAssignment::isSelfMade),
                            verificationOf(e.getValue(), companyId, names));
                })
                .sorted(Comparator.comparing(DrsSummary::runDate)
                        .thenComparing(DrsSummary::drsNumber, Comparator.nullsFirst(Comparator.naturalOrder())).reversed())
                .toList();
    }

    /**
     * Parcels on this run marked "not delivered" during it. {@link #markUndelivered} leaves the assignment
     * {@code ASSIGNED} and stamps {@code undeliveredAt} on the shipment (moving it back to IN_SCAN), so a failed parcel
     * is an undelivered assignment whose shipment is no longer out for delivery and whose {@code undeliveredAt} is not
     * before the run's {@code assignedAt}. A re-dispatch refreshes {@code assignedAt} and puts the shipment back out for
     * delivery, so an earlier attempt's marker never counts.
     */
    private static int failedOnRun(List<DeliveryAssignment> run, Map<UUID, Instant> failedAt) {
        return (int) run.stream().filter(d -> d.getStatus() != DeliveryAssignmentStatus.DELIVERED)
                .filter(d -> d.getAssignedAt() != null && failedAt.containsKey(d.getShipmentId())
                        && !failedAt.get(d.getShipmentId()).isBefore(d.getAssignedAt()))
                .count();
    }

    /** When the last delivery attempt failed, for the undelivered parcels of these runs that are not out again. */
    private Map<UUID, Instant> failedDeliveriesOf(List<DeliveryAssignment> rows, UUID companyId) {
        Set<UUID> open = rows.stream().filter(d -> d.getStatus() != DeliveryAssignmentStatus.DELIVERED)
                .map(DeliveryAssignment::getShipmentId).collect(Collectors.toSet());
        if (open.isEmpty()) return Map.of();
        return shipmentRepository.findFailedDeliveries(companyId, open).stream()
                .collect(Collectors.toMap(r -> (UUID) r[0], r -> (Instant) r[1]));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DrsDetail getDrsDetail(UUID deliveryUserId, UUID deliveryBranchId, LocalDate runDate) {
        return getDrsDetail(deliveryUserId, null, deliveryBranchId, runDate);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DrsDetail getDrsDetail(UUID deliveryUserId, UUID coLoaderId, UUID deliveryBranchId, LocalDate runDate) {
        return getDrsDetail(deliveryUserId, coLoaderId, deliveryBranchId, runDate, null);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DrsDetail getDrsDetail(UUID deliveryUserId, UUID coLoaderId, UUID deliveryBranchId, LocalDate runDate,
                                  String drsNumber) {
        UUID companyId = requireCompany();
        UUID ownOnly = deliveryPersonId();
        if (ownOnly != null && !ownOnly.equals(deliveryUserId)) {
            // 404, not 403: a delivery person must not learn whether someone else's run exists.
            throw new ResourceNotFoundException("DRS", deliveryUserId);
        }
        boolean byNumber = drsNumber != null && !drsNumber.isBlank();
        Instant start = runDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = runDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        List<DeliveryAssignment> assignments = (deliveryUserId != null
                ? deliveryAssignmentRepository.findByDeliveryUserAndAssignedAtBetween(companyId, deliveryUserId, start, end)
                : deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(companyId, deliveryBranchId, start, end))
                .stream()
                .filter(d -> Objects.equals(d.getDeliveryUserId(), deliveryUserId)
                        && Objects.equals(d.getCoLoaderId(), coLoaderId)
                        && d.getDeliveryBranchId().equals(deliveryBranchId)
                        && (!byNumber || drsNumber.trim().equals(d.getDrsNumber())))
                .toList();
        if (assignments.isEmpty()) {
            throw new ResourceNotFoundException("DRS", deliveryUserId);
        }

        List<UUID> shipmentIds = assignments.stream().map(DeliveryAssignment::getShipmentId).toList();
        Map<UUID, Shipment> shipments = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, shipmentIds)
                .stream().collect(Collectors.toMap(Shipment::getId, s -> s));
        Map<UUID, BigDecimal> netAmounts = chargeRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, ShipmentCharge::getNetAmount));
        Map<UUID, String> ewayBillNumbers = ewayBillNumbersFor(shipmentIds);

        List<DrsShipmentRow> rows = assignments.stream()
                .map(a -> {
                    Shipment s = shipments.get(a.getShipmentId());
                    if (s == null) return null;
                    return new DrsShipmentRow(s.getId(), s.getShipmentNumber(), s.getTrackingNumber(),
                            s.getReceiverName(), s.getReceiverAddress(), s.getReceiverContact(), s.getPaymentModeId(),
                            netAmounts.get(s.getId()), s.getStatus(), a.getDeliveredAt(),
                            ewayBillNumbers.get(s.getId()), s.getFromCity(), s.getToCity(), s.getCodAmount(), s.getDeliveryPincode(),
                            s.getNumberOfPackages(), s.getActualWeight(), s.getForwarderNumber(), s.getBookingDate());
                })
                .filter(Objects::nonNull)
                .toList();
        UUID vehicleId = assignments.stream().map(DeliveryAssignment::getVehicleId).filter(Objects::nonNull).findFirst().orElse(null);
        return new DrsDetail(deliveryUserId, deliveryBranchId, runDate, representativeDrsNumber(assignments), rows, vehicleId,
                assignments.stream().anyMatch(DeliveryAssignment::isSelfMade),
                verificationOf(assignments, companyId, new java.util.HashMap<>()));
    }

    /** The run's "Verify & Print" record (V262), from whichever row carries it; null when not verified yet. */
    private DrsVerification verificationOf(List<DeliveryAssignment> run, UUID companyId, Map<UUID, String> names) {
        return run.stream().filter(a -> a.getVerifiedBy() != null && a.getVerifiedAt() != null)
                .min(Comparator.comparing(DeliveryAssignment::getVerifiedAt))
                .map(a -> new DrsVerification(a.getVerifiedBy(), names.computeIfAbsent(a.getVerifiedBy(),
                        id -> userLookup.findUser(id, companyId).map(com.courier.modules.shipment.domain.UserLookupPort.UserRef::fullName).orElse(null)),
                        a.getVerifiedAt()))
                .orElse(null);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS)
    public DrsVerification verifyDrs(String drsNumber) {
        UUID companyId = requireCompany();
        String number = drsNumber == null ? "" : drsNumber.trim();
        List<DeliveryAssignment> run = deliveryAssignmentRepository.findByDrsNumberWithinCompany(companyId, number);
        if (run.isEmpty()) {
            throw new ResourceNotFoundException("DRS", number);
        }
        if (run.stream().noneMatch(DeliveryAssignment::isSelfMade)) {
            throw new BusinessRuleException("DRS %s was made at the branch, not by the delivery boy; just print it.".formatted(number));
        }
        UUID caller = SecurityUtils.requireCurrentUser().userId();
        Map<UUID, String> names = new java.util.HashMap<>();
        DrsVerification existing = verificationOf(run, companyId, names);
        // Rows added to the run after it was verified carry the same record, so the run reads as one.
        UUID by = existing != null ? existing.verifiedBy() : caller;
        Instant at = existing != null ? existing.verifiedAt() : Instant.now();
        List<DeliveryAssignment> changed = run.stream().filter(a -> a.getVerifiedBy() == null)
                .peek(a -> { a.setVerifiedBy(by); a.setVerifiedAt(at); }).toList();
        if (!changed.isEmpty()) deliveryAssignmentRepository.saveAll(changed);
        return verificationOf(run, companyId, names);
    }

    /** The caller's user id when they are a delivery person (own work only), else null. */
    private static UUID deliveryPersonId() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        return caller.isRider() ? caller.userId() : null;
    }

    /** {@code assignments} is already ordered newest-first (the repository query's own
     *  {@code order by assignedAt desc}) — the most recently generated number in the group
     *  represents the run; null once no assignment in it carries one (pre-V31 rows only). */
    private String representativeDrsNumber(List<DeliveryAssignment> assignments) {
        return assignments.stream().map(DeliveryAssignment::getDrsNumber)
                .filter(Objects::nonNull).findFirst().orElse(null);
    }

    private record DrsGroupKey(UUID deliveryUserId, UUID coLoaderId, UUID vendorBranchId, UUID deliveryBranchId,
                               LocalDate runDate, String drsNumber) {
    }

    // ------------------------------------------------------------- cross-module

    /** MSRTC's booking-time delivery branch: mandatory, a different branch from the booking
     *  one, and never combined with Crossing (MSRTC only moves branch to branch). */
    private UUID requireMsrtcDeliveryBranch(UUID companyId, UUID bookingBranchId, UUID deliveryBranchId,
                                            boolean crossing) {
        if (crossing) {
            throw new BusinessRuleException("An MSRTC shipment goes branch to branch — Crossing is not available.");
        }
        if (deliveryBranchId == null) {
            throw new BusinessRuleException("An MSRTC shipment needs a delivery branch.");
        }
        if (deliveryBranchId.equals(bookingBranchId)) {
            throw new BusinessRuleException("The delivery branch must be a different branch from the booking branch.");
        }
        // Through the company-wide lookup, not BranchService.getById: that one is scoped to
        // the caller's own branch, and a branch desk must be able to book to another branch.
        return branchLookup.findBranch(deliveryBranchId, companyId)
                .filter(com.courier.modules.shipment.domain.BranchLookupPort.BranchRef::active)
                .orElseThrow(() -> new BusinessRuleException("The delivery branch was not found or is inactive."))
                .branchId();
    }

    /**
     * Route validation, serviceability and rate matching are all the Pricing Engine's own
     * job — this is the one call that covers all three of the brief's "Serviceability
     * Check", "Route Validation" and "Pricing Engine" workflow steps, since {@link
     * PricingEngine#calculate} already performs every one of them internally. Calling
     * {@code RouteService}/{@code RateService} separately first would duplicate logic
     * Pricing already owns — see {@code MEMORY/modules/shipment-booking.md}.
     *
     * <p>{@code actualWeight} passed here is this module's own already-computed
     * <b>chargeable</b> weight, with no dimensions — {@code ChargeableWeightCalculator
     * .calculate(chargeableWeight, 0) == chargeableWeight}, so the Pricing Engine's own
     * internal volumetric/chargeable recomputation is a no-op and the weight it prices
     * against is exactly the one this module already derived from the item grid.
     *
     * <p>Falling back to the company's distance+weight Freight Factor grid when no
     * route/rate is available for this lane is the Pricing Engine's own job now (any
     * caller of {@link PricingEngine#calculate} gets it, not just this one) — see {@code
     * PricingEngineImpl.priceByDistanceAndWeight}.
     */
    private PricingResult priceIt(UUID customerId, UUID bookingBranchId, UUID deliveryBranchId,
                                  String pickupPincode, String deliveryPincode,
                                  UUID serviceTypeId, UUID packageTypeId, UUID paymentModeId,
                                  BigDecimal chargeableWeight, BigDecimal declaredValue,
                                  LocalDate bookingDate, BigDecimal freightFactorOverride,
                                  BigDecimal totalActualWeight, Integer numberOfPackages) {
        PricingCommand command = new PricingCommand(bookingBranchId, deliveryBranchId,
                pickupPincode, deliveryPincode, serviceTypeId, packageTypeId, paymentModeId,
                chargeableWeight, null, null, null,
                packageTypeId != null && isDocument(packageTypeId, null) ? null : declaredValue,   // no value: no insurance (FOV) charge
                bookingDate, null, null,
                freightFactorOverride, totalActualWeight, numberOfPackages, customerGstPercentage(customerId));
        return pricingEngine.calculate(command);
    }

    private void requireSufficientBalance(UUID bookingBranchId, BigDecimal required) {
        Wallet wallet = walletService.getForBranch(bookingBranchId);
        if (wallet.getAvailableBalance().compareTo(required) < 0) {
            throw new BusinessRuleException(
                    "Insufficient wallet balance: available %s, required %s."
                            .formatted(wallet.getAvailableBalance().toPlainString(),
                                    required.toPlainString()));
        }
    }

    /**
     * {@code PackageType.maxWeightKg} — "refuse a booking above this, if set" is that
     * master's own documented rule, otherwise unenforced anywhere until a caller actually
     * books against it. Read-only; this module adds no ceiling of its own.
     */
    private void requireWithinPackageTypeCeiling(UUID packageTypeId, BigDecimal actualWeight) {
        if (packageTypeId == null) {
            return;
        }
        PackageType packageType = packageTypeService.getById(packageTypeId);
        BigDecimal ceiling = packageType.getMaxWeightKg();
        if (ceiling != null && actualWeight.compareTo(ceiling) > 0) {
            throw new BusinessRuleException(
                    "Actual weight %s kg exceeds the %s kg maximum for package type %s."
                            .formatted(actualWeight.toPlainString(), ceiling.toPlainString(),
                                    packageType.getCode()));
        }
    }

    /**
     * Booking date plus the delivery pincode's delivery time for the booking's network (document, surface or air,
     * from the pincode master, V171) rounded up to whole days; the service type's own days when the pincode has none.
     */
    private LocalDate expectedDeliveryDate(LocalDate bookingDate, ServiceType serviceType, String deliveryPincode,
                                           UUID packageTypeId) {
        Integer tatHours = networkCoverage == null ? null
                : networkCoverage.coverage(deliveryPincode, serviceType.getId(), packageTypeId)
                        .map(com.courier.modules.districtfreight.domain.NetworkCoveragePort.NetworkCoverageRef::tatHours)
                        .orElse(null);
        if (tatHours != null && tatHours > 0) {
            return bookingDate.plusDays((tatHours + 23) / 24);
        }
        Integer days = serviceType.getDeliveryDays();
        return days == null ? null : bookingDate.plusDays(days);
    }

    /**
     * The day the shipment was first outscanned (its earliest DISPATCHED step, India time), or null before its first
     * outscan. From then on the expected delivery date counts from this day, not the booking date (owner, 2026-12-19).
     */
    private LocalDate outscanDate(UUID shipmentId, UUID companyId) {
        return historyRepository.findAllByCompanyIdAndShipmentIdInAndStatus(companyId, List.of(shipmentId),
                        ShipmentStatus.DISPATCHED).stream()
                .map(ShipmentStatusHistory::getChangedAt).filter(Objects::nonNull).min(Comparator.naturalOrder())
                .map(at -> at.atZone(INDIA).toLocalDate()).orElse(null);
    }

    /** Today + delivery time for each shipment going out on its first outscan; later legs (hub to hub) keep theirs. */
    private Map<UUID, LocalDate> firstOutscanExpectedDelivery(List<Shipment> shipments, UUID companyId) {
        Set<UUID> outscanned = shipments.isEmpty() ? Set.of()
                : historyRepository.findAllByCompanyIdAndShipmentIdInAndStatus(companyId,
                                shipments.stream().map(Shipment::getId).toList(), ShipmentStatus.DISPATCHED).stream()
                        .map(ShipmentStatusHistory::getShipmentId).collect(Collectors.toSet());
        LocalDate today = LocalDate.now(INDIA);
        Map<UUID, ServiceType> types = new java.util.HashMap<>();
        Map<UUID, LocalDate> out = new java.util.HashMap<>();
        for (Shipment shipment : shipments) {
            if (outscanned.contains(shipment.getId()) || shipment.getServiceTypeId() == null || shipment.isForPartnerCarrier()) continue;
            ServiceType type = types.computeIfAbsent(shipment.getServiceTypeId(), serviceTypeService::getById);
            out.put(shipment.getId(), expectedDeliveryDate(today, type, shipment.getDeliveryPincode(),
                    shipment.getPackageTypeId()));
        }
        return out;
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public void refreshExpectedDelivery(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (shipment.getServiceTypeId() == null || shipment.isForPartnerCarrier()) return;
        LocalDate outscan = outscanDate(shipmentId, companyId);
        LocalDate expected = expectedDeliveryDate(outscan != null ? outscan : shipment.getBookingDate(),
                serviceTypeService.getById(shipment.getServiceTypeId()), shipment.getDeliveryPincode(),
                shipment.getPackageTypeId());
        if (!Objects.equals(expected, shipment.getExpectedDeliveryDate())) {
            shipment.setExpectedDeliveryDate(expected);
            shipmentRepository.save(shipment);
        }
    }

    /** Field-by-field edit history (V220). Optional so hand-built instances (tests) still work. */
    private ShipmentChangeLog changeLog;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setChangeLog(ShipmentChangeLog changeLog) {
        this.changeLog = changeLog;
    }

    /** What the change history compares: the edit snapshot plus dates, extras and the total amount. */
    static Map<String, String> changeSnapshot(Shipment s, BigDecimal netAmount) {
        Map<String, String> m = editSnapshot(s);
        m.put("Expected delivery", s.getExpectedDeliveryDate() == null ? null : s.getExpectedDeliveryDate().toString());
        m.put("Appointment delivery", s.isAppointmentDelivery() ? "Yes" : "No");
        m.put("Appointment date", s.getAppointmentDate() == null ? null : s.getAppointmentDate().toString());
        m.put("Appointment slot", s.getAppointmentTimeSlot());
        m.put("Insurance", s.isInsuranceApplicable() ? "Yes" : "No");
        m.put("Shipment type", s.getShipmentType() == null ? null : s.getShipmentType().name());
        m.put("Booking branch", s.getBookingBranchId() == null ? null : s.getBookingBranchId().toString());
        m.put("Receiver area", s.getDestinationAreaId() == null ? null : s.getDestinationAreaId().toString());
        m.put("Credit client", s.getBusinessCustomerId() == null ? null : s.getBusinessCustomerId().toString());
        m.put("COD amount", plain(s.getCodAmount()));
        m.put("U Code", s.getUcode());
        m.put("Reverse pickup", s.isReturnPickup() ? "Yes" : "No");
        m.put("Default rate", s.isDefaultRate() ? "Yes" : "No");
        m.put("Total amount", plain(netAmount));
        return m;
    }

    private void logChanges(UUID companyId, UUID shipmentId, Map<String, String> before, Map<String, String> after, String source) {
        if (changeLog != null) {
            changeLog.record(companyId, shipmentId, before, after, source);
        }
    }

    /** What other modules did with the shipment's money. Optional so hand-built instances (tests) still work. */
    private ShipmentEditLookup editLookup;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEditLookup(ShipmentEditLookup editLookup) {
        this.editLookup = editLookup;
    }

    /** The destination's city when an edit keeps the price (no freight calculation). Optional, as above. */
    private com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort pincodeCoverage;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPincodeCoverage(com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort pincodeCoverage) {
        this.pincodeCoverage = pincodeCoverage;
    }

    /** Optional so hand-built instances (tests) still work; always present in the application. */
    private com.courier.modules.districtfreight.domain.NetworkCoveragePort networkCoverage;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNetworkCoverage(com.courier.modules.districtfreight.domain.NetworkCoveragePort networkCoverage) {
        this.networkCoverage = networkCoverage;
    }

    // ------------------------------------------------------------------- weight

    private record WeightSummary(BigDecimal actualWeight, BigDecimal volumetricWeight,
                                 BigDecimal chargeableWeight, BigDecimal minWeightApplied) {
    }

    /** Everything {@code EwayBillService.generatePartAForShipment} needs beyond the
     *  user-typed {@code EwayBillDataCommand} — consignor/consignee identity and a short
     *  product description, all already on hand from the shipment being booked/edited.
     *  Product description is a short join of item names since {@code ShipmentItem} has
     *  no free-text description field of its own; "General cargo" when every item is
     *  unnamed, since Part-A needs some non-blank description. */
    private EwayBillService.ShipmentEwayBillContext ewayBillContext(String senderName, String senderAddress,
            String pickupPincode, String receiverName, String receiverAddress, String deliveryPincode,
            List<ShipmentItem> items) {
        String productDescription = items.stream()
                .map(ShipmentItem::getItemName)
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .limit(3)
                .collect(Collectors.joining(", "));
        return new EwayBillService.ShipmentEwayBillContext(senderName, senderAddress, pickupPincode,
                receiverName, receiverAddress, deliveryPincode,
                productDescription.isBlank() ? "General cargo" : productDescription);
    }

    private List<ShipmentItem> buildItems(List<ShipmentItemCommand> commands,
                                          BigDecimal fallbackWeight, BigDecimal fallbackLength,
                                          BigDecimal fallbackWidth, BigDecimal fallbackHeight) {
        List<ShipmentItemCommand> effective = (commands == null || commands.isEmpty())
                ? List.of(new ShipmentItemCommand("Package", 1, fallbackWeight, fallbackLength,
                        fallbackWidth, fallbackHeight, null, false, false))
                : commands;

        List<ShipmentItem> items = new ArrayList<>(effective.size());
        for (ShipmentItemCommand c : effective) {
            ShipmentItem item = ShipmentItem.builder()
                    .itemName(c.itemName())
                    .quantity(c.quantity() == null ? 1 : c.quantity())
                    .weight(c.weight())
                    .lengthCm(c.lengthCm())
                    .widthCm(c.widthCm())
                    .heightCm(c.heightCm())
                    .declaredValue(c.declaredValue())
                    .fragile(Boolean.TRUE.equals(c.fragile()))
                    .dangerousGoods(Boolean.TRUE.equals(c.dangerousGoods()))
                    .build();
            item.applyInvariants();
            items.add(item);
        }
        return items;
    }

    /**
     * Sums the item grid using the Pricing Engine's own reusable weight utilities —
     * {@link WeightCalculator#normalise}, {@link VolumetricCalculator#calculate} and
     * {@link ChargeableWeightCalculator#calculate} — rather than reimplementing the
     * volumetric formula here. {@code item.getWeight()} is the row's own total (not
     * multiplied by quantity — an operator weighing a packed carton enters what the
     * scale says, not a per-unit figure); each item's own dimensions still contribute
     * their own volumetric weight multiplied by quantity, since L/W/H describe one unit.
     * A shipment with no captured dimensions on any item prices on actual weight alone,
     * the same "not refused" rule {@code VolumetricCalculator} documents for a single
     * parcel.
     *
     * <p>Chargeable weight is the higher of the two; a parcel's is rounded up to the next full kg.
     * The volumetric divisor is the booked service type's own (Air and Surface commonly
     * differ), else the deployment default.
     */
    /** A document keeps its grams; a parcel is charged on the next full kg. The package type decides, as for the rate cards
     *  (many documents are saved with shipment type NON_DOCUMENT); a booking without one goes by its shipment type. */
    private boolean isDocument(UUID packageTypeId, ShipmentType shipmentType) {
        return packageTypeId == null ? shipmentType == ShipmentType.DOCUMENT : packageTypeService.getById(packageTypeId).isDocumentType();
    }

    /** The ODA charge the clerk typed, null for the system's; always zero on a document, which has none (owner, 2026-12-31). */
    private BigDecimal typedOda(CreateShipmentCommand c) {
        return isDocument(c.packageTypeId(), c.shipmentType()) ? BigDecimal.ZERO : c.odaCharge();
    }

    /** A saved shipment's weight as it is charged today. One raised by the customer's minimum starts again from its own weight. */
    private WeightSummary chargedWeight(Shipment s) {
        boolean document = isDocument(s.getPackageTypeId(), s.getShipmentType());
        BigDecimal own = s.getMinWeightApplied() == null ? s.getChargeableWeight()
                : ChargeableWeightCalculator.calculate(s.getActualWeight(), s.getVolumetricWeight());
        WeightSummary weight = new WeightSummary(s.getActualWeight(), s.getVolumetricWeight(),
                ChargeableWeightCalculator.charged(own, document), null);
        return withMinimum(weight, s.getBusinessCustomerId(), s.getServiceTypeId(), s.getPackageTypeId(), document);
    }

    /** Raises a parcel's chargeable weight to the business customer's minimum for the service type (V305), when it has one. */
    private WeightSummary withMinimum(WeightSummary w, UUID customerId, UUID serviceTypeId, UUID packageTypeId, boolean document) {
        if (customerId == null) {
            return w;
        }
        BigDecimal minimum = bookingChargeService.minWeight(customerId, serviceTypeId, packageTypeId);
        BigDecimal charged = ChargeableWeightCalculator.atLeast(w.chargeableWeight(), minimum, document);
        return Objects.equals(charged, w.chargeableWeight()) ? w
                : new WeightSummary(w.actualWeight(), w.volumetricWeight(), charged, minimum);
    }

    /** As above; a business customer's own CFT (V195: air for Air / Air Cargo service types, else surface) comes first. */
    private WeightSummary summariseWeight(List<ShipmentItem> items, UUID serviceTypeId, UUID packageTypeId, UUID companyId, UUID customerId,
                                          boolean document) {
        ServiceType type = serviceTypeId == null ? null : serviceTypeRepository
                .findByIdWithinCompany(serviceTypeId, companyId).orElse(null);
        Integer divisor = type == null ? null : type.getVolumetricDivisor();
        if (customerId != null) {
            boolean air = type != null && (type.getNetwork() == com.courier.modules.master.domain.ServiceNetwork.AIR
                    || type.getNetwork() == com.courier.modules.master.domain.ServiceNetwork.AIR_CARGO);
            Integer cft = bookingChargeService.cft(customerId, serviceTypeId, packageTypeId, air);
            if (cft != null) {
                divisor = cft;
            }
        }
        return summariseWeight(items, divisor, document);
    }

    private WeightSummary summariseWeight(List<ShipmentItem> items, Integer serviceTypeDivisor, boolean document) {
        BigDecimal divisor = VolumetricCalculator.divisor(serviceTypeDivisor,
                pricingProperties.toConfiguration().volumetricDivisor());
        BigDecimal actual = BigDecimal.ZERO;
        BigDecimal volumetric = BigDecimal.ZERO;
        for (ShipmentItem item : items) {
            int quantity = item.getQuantity() == null ? 1 : item.getQuantity();
            actual = actual.add(item.getWeight());
            BigDecimal itemVolumetric = VolumetricCalculator.calculate(
                    item.getLengthCm(), item.getWidthCm(), item.getHeightCm(), divisor);
            volumetric = volumetric.add(itemVolumetric.multiply(BigDecimal.valueOf(quantity)));
        }
        BigDecimal normalisedActual = WeightCalculator.normalise(actual);
        BigDecimal normalisedVolumetric = WeightCalculator.normalise(volumetric);
        BigDecimal chargeable = ChargeableWeightCalculator.calculate(normalisedActual, normalisedVolumetric, document);
        return new WeightSummary(normalisedActual, normalisedVolumetric, chargeable, null);
    }

    /** Sum of every item row's own {@code quantity} — the piece count a qty-level
     *  {@code Charge} (e.g. "Hamali") slab-matches and pays out on, per {@link
     *  ApplicableChargesCalculator}. Deliberately not {@code command.numberOfPackages()},
     *  a separate operator-entered box/carton count that can undercount the real piece
     *  total (e.g. one carton of 10 identical pieces booked as 1 package, 10 quantity). */
    private int totalQuantity(List<ShipmentItem> items) {
        int total = 0;
        for (ShipmentItem item : items) {
            total += item.getQuantity() == null ? 1 : item.getQuantity();
        }
        return total;
    }

    // -------------------------------------------------------------- persistence

    private void persistItems(Shipment shipment, UUID companyId, List<ShipmentItem> items) {
        for (ShipmentItem item : items) {
            item.setCompanyId(companyId);
            item.setShipmentId(shipment.getId());
            itemRepository.save(item);
        }
    }

    /** District Level Freight's own matched-slab rate/KG is a floor, never a ceiling — an
     *  operator may raise it at booking time (e.g. a negotiated premium), never lower it
     *  below what the system calculated. */
    /**
     * The operator's final amount, when given and different from the system's: needs a reason and must stay within the
     * company's Net Amount limits (Settings → Finance: {@code netAmountMaxDecreasePercent} below,
     * {@code netAmountMaxIncreasePercent} above the system amount). Null: charge the system amount.
     */
    BigDecimal requireFinalAmountAllowed(BigDecimal finalAmount, String reason, BigDecimal systemAmount) {
        if (finalAmount == null) {
            return null;
        }
        BigDecimal typed = finalAmount.setScale(MONEY_SCALE, java.math.RoundingMode.HALF_UP);
        if (typed.compareTo(systemAmount.setScale(MONEY_SCALE, java.math.RoundingMode.HALF_UP)) == 0) {
            return null;
        }
        if (typed.signum() <= 0) {
            throw new BusinessRuleException("The final amount must be above 0.");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessRuleException("Enter the reason for changing the final amount.");
        }
        var settings = companySettingsService.get();
        BigDecimal down = nz(settings.getNetAmountMaxDecreasePercent());
        BigDecimal up = nz(settings.getNetAmountMaxIncreasePercent());
        BigDecimal min = systemAmount.multiply(BigDecimal.valueOf(100).subtract(down))
                .divide(BigDecimal.valueOf(100), MONEY_SCALE, java.math.RoundingMode.CEILING);
        BigDecimal max = systemAmount.multiply(BigDecimal.valueOf(100).add(up))
                .divide(BigDecimal.valueOf(100), MONEY_SCALE, java.math.RoundingMode.FLOOR);
        if (typed.compareTo(min) < 0) {
            throw new BusinessRuleException("The final amount can be at most %s%% below %s: at least %s."
                    .formatted(down.stripTrailingZeros().toPlainString(), plainMoney(systemAmount), plainMoney(min)));
        }
        if (typed.compareTo(max) > 0) {
            throw new BusinessRuleException("The final amount can be at most %s%% above %s: at most %s."
                    .formatted(up.stripTrailingZeros().toPlainString(), plainMoney(systemAmount), plainMoney(max)));
        }
        return typed;
    }

    /**
     * Brings a saved charge to the operator's final amount. The difference is split at {@code gst} % (the booking's) into freight
     * (worked back: difference × 100 / (100 + GST %)) and GST (the rest), so freight + charges + GST + round-off still
     * add up to the new net amount; the commission lines follow the new freight. The system amount, the reason and the
     * user are kept on the charge.
     */
    void applyFinalAmount(ShipmentCharge charge, BigDecimal finalAmount, String reason,
                          com.courier.modules.company.domain.Branch bookingBranch, BigDecimal gst) {
        BigDecimal system = charge.getNetAmount();
        BigDecimal difference = finalAmount.subtract(system);
        BigDecimal freightDifference = difference.multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(100).add(gst), MONEY_SCALE, java.math.RoundingMode.HALF_UP);
        BigDecimal freight = nz(charge.getFreight()).add(freightDifference);
        if (freight.signum() < 0) {
            throw new BusinessRuleException("The final amount is too low: freight would go below 0.");
        }
        charge.setFreight(freight);
        charge.setGstAmount(nz(charge.getGstAmount()).add(difference.subtract(freightDifference)));
        charge.setNetAmount(finalAmount);
        commissionOnFreight(charge, bookingBranch);
        charge.setSystemNetAmount(system);
        charge.setFinalAmountReason(reason.trim());
        charge.setFinalAmountChangedBy(com.courier.shared.security.SecurityUtils.getCurrentUserId().orElse(null));
    }

    /** The commission lines of a charge, worked out on its freight. */
    private static void commissionOnFreight(ShipmentCharge charge, com.courier.modules.company.domain.Branch bookingBranch) {
        BigDecimal freight = nz(charge.getFreight());
        BigDecimal company = percentOf(freight, nz(bookingBranch.getCompanyServiceChargePercentage()));
        BigDecimal basic = percentOf(freight.subtract(company), nz(bookingBranch.getCommissionOnBasicFreight()));
        charge.setCompanyCommissionOnBasicFreight(company);
        charge.setCommissionOnBasicFreight(basic);
        charge.setTotalCommission(basic.add(company).add(nz(charge.getBranchCommissionOnOtherAmount())));
    }

    private static String plainMoney(BigDecimal v) {
        return v.setScale(MONEY_SCALE, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /**
     * A booking with no rate may be saved only when it can be priced later (V302): billed to the customer's account, not a
     * portal or partner booking (those keep the price they were booked at), and with no amount typed in place of the rate.
     */
    private static void requireMayStayUnpriced(FreightCalculationResult freightCalc, PaymentMode mode,
                                               com.courier.modules.shipment.domain.BookedVia bookedVia,
                                               BigDecimal ratePerKgOverride, BigDecimal finalAmount) {
        if (!freightCalc.ratePending() || mode.isFreeOfCost()) {
            return;
        }
        if (!mode.isRequiresCreditAccount() || mode.isCollectAtBooking() || bookedVia != null && bookedVia.keepsPrice()) {
            throw new RateNotFoundException(freightCalc.ratePendingReason()
                    + " Only a credit booking (billed to the customer later) can be made without a rate.");
        }
        if (ratePerKgOverride != null || finalAmount != null) {
            throw new RateNotFoundException(freightCalc.ratePendingReason()
                    + " Book it without an amount: it is priced once the rate is set up.");
        }
    }

    private void requireRateNotDecreased(BigDecimal ratePerKgOverride, FreightCalculationResult freightCalc) {
        if (ratePerKgOverride != null && ratePerKgOverride.compareTo(freightCalc.ratePerKg()) < 0) {
            throw new BusinessRuleException(
                    "Rate/KG cannot be lowered below the calculated rate of %s/KG for %s -> %s."
                            .formatted(freightCalc.ratePerKg().toPlainString(), freightCalc.bookingBranchCode(),
                                    freightCalc.districtName()));
        }
    }

    /** A Business Customer zone's docket/mathadi/pack/fuel/FOV lines ride as Other Charges —
     *  the operator may raise them, never go below the rate card. No-op for District Level Freight. */
    private void requireCustomerExtraCharges(BigDecimal otherCharges, FreightCalculationResult freightCalc) {
        BigDecimal required = freightCalc.customerExtraCharges();
        if (freightCalc.customerZoneName() == null || required == null || required.signum() <= 0) {
            return;
        }
        BigDecimal given = otherCharges == null ? BigDecimal.ZERO : otherCharges;
        if (given.compareTo(required) < 0) {
            throw new BusinessRuleException(
                    "Other Charges must be at least %s — %s (its docket, fuel and other charges)."
                            .formatted(required.toPlainString(), freightCalc.customerZoneName().startsWith("Zone tariff")
                                    ? freightCalc.customerZoneName() : "zone '" + freightCalc.customerZoneName() + "' rate card"));
        }
    }

    /** {@code freightCalc.baseFreight()} unless the operator raised Rate/KG above the
     *  matched slab's own rate — {@link #requireRateNotDecreased} has already refused a
     *  lower one by the time this runs. */
    private static BigDecimal effectiveFreight(FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride) {
        if (ratePerKgOverride == null) {
            return freightCalc.baseFreight();
        }
        return ratePerKgOverride.multiply(freightCalc.chargeableWeight())
                .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private ShipmentCharge persistCharges(Shipment shipment, UUID companyId, PricingResult priced,
                                          BigDecimal otherCharges, BigDecimal odaCharge,
                                          com.courier.modules.company.domain.Branch bookingBranch,
                                          FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                                          BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                          BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal codCharge, BigDecimal fovAmount) {
        ShipmentCharge charge = toCharge(priced, otherCharges, odaCharge, bookingBranch, freightCalc,
                ratePerKgOverride, appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, codCharge, fovAmount);
        charge.setCompanyId(companyId);
        charge.setShipmentId(shipment.getId());
        applyCardCharges(charge, freightCalc);
        if (ratePerKgOverride != null) {
            charge.setBillingWeight(null); // a typed Rate/KG prices the chargeable weight, not the slab
        }
        return chargeRepository.save(charge);
    }

    /**
     * The customer zone card's docket / mathadi / packing (V280) and fuel / FOV (V285), kept apart for the tax invoice's
     * columns. They also ride in Other Charges, which stay as they are: net amount, GST and commission do not change.
     */
    static void applyCardCharges(ShipmentCharge charge, FreightCalculationResult freightCalc) {
        FreightCalculationResult.CardCharges card = freightCalc == null ? null : freightCalc.cardCharges();
        charge.setDocketCharge(card == null ? null : card.docket());
        charge.setMathadiCharge(card == null ? null : card.mathadi());
        charge.setPackingCharge(card == null ? null : card.packing());
        charge.setCardFuelCharge(card == null ? null : card.fuel());
        charge.setCardFovCharge(card == null ? null : card.fov());
        charge.setBillingWeight(freightCalc == null ? null : freightCalc.billingWeight());
    }

    private ShipmentCharge replaceCharges(Shipment shipment, UUID companyId, PricingResult priced, BigDecimal otherCharges,
                                BigDecimal odaCharge, com.courier.modules.company.domain.Branch bookingBranch,
                                FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                                BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal codCharge, BigDecimal fovAmount) {
        ShipmentCharge existing = chargeRepository
                .findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseGet(() -> {
                    ShipmentCharge fresh = ShipmentCharge.builder().build();
                    fresh.setCompanyId(companyId);
                    fresh.setShipmentId(shipment.getId());
                    return fresh;
                });
        copyCharge(priced, otherCharges, odaCharge, bookingBranch, freightCalc, ratePerKgOverride,
                appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, codCharge, fovAmount, existing);
        applyCardCharges(existing, freightCalc);
        if (ratePerKgOverride != null) {
            existing.setBillingWeight(null); // a typed Rate/KG prices the chargeable weight, not the slab
        }
        return chargeRepository.save(existing);
    }

    /** What the branch wallet holds (or should hold) for a booking: {@code paid} false when it pays nothing. */
    private record WalletCharge(boolean paid, BigDecimal net, String number, UUID branchId) {
        boolean sameAs(WalletCharge o) {
            return paid == o.paid && (!paid || net != null && o.net != null && net.compareTo(o.net) == 0
                    && number.equals(o.number) && branchId.equals(o.branchId));
        }
    }

    /**
     * Keeps the booking branch's wallet in step with an edit that re-priced the shipment, moved it between a paid and an
     * unpaid mode, or corrected its number or branch: the booking debit still standing is refunded and the new net is
     * debited, so the wallet moves by exactly the difference and a later cancellation refunds the right amount. A booking
     * paid by Razorpay never touched the wallet, so it counts as not paid here. Returns what happened, for the audit trail,
     * or null.
     */
    private String settleEditOnWallet(String number, WalletCharge before, WalletCharge after) {
        if (before.sameAs(after)) {
            return null;
        }
        BigDecimal refunded = BigDecimal.ZERO;
        boolean wasDebited = false;
        if (before.paid()) {
            List<com.courier.modules.finance.domain.WalletTransaction> refunds = walletService.refundBookingDebit(new ShipmentReversalCommand(
                    before.number(), "Shipment " + number + " edited — replacing its booking charge"));
            wasDebited = !refunds.isEmpty();
            for (com.courier.modules.finance.domain.WalletTransaction r : refunds) {
                refunded = refunded.add(r.getAmount());
            }
        }
        // A paid booking with no debit on the ledger was settled some other way; don't start debiting it now.
        boolean debitNow = after.paid() && (wasDebited || !before.paid()) && after.net().signum() > 0;
        if (debitNow) {
            requireSufficientBalance(after.branchId(), after.net());
            walletService.debitForBooking(new BookingDebitCommand(after.branchId(), after.net(), after.number(),
                    "Freight for shipment " + after.number() + " (edited)"));
        }
        if (!wasDebited && !debitNow) {
            return null;
        }
        if (wasDebited && debitNow && !before.branchId().equals(after.branchId())) {
            return "credited %s to the old branch, debited %s from the new one".formatted(refunded.toPlainString(), after.net().toPlainString());
        }
        BigDecimal difference = (debitNow ? after.net() : BigDecimal.ZERO).subtract(refunded);
        return difference.signum() > 0 ? "debited " + difference.toPlainString()
                : difference.signum() < 0 ? "credited " + difference.negate().toPlainString() : "unchanged";
    }

    private ShipmentCharge toCharge(PricingResult priced, BigDecimal otherCharges, BigDecimal odaCharge,
                                    com.courier.modules.company.domain.Branch bookingBranch,
                                    FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                                    BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                    BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal codCharge, BigDecimal fovAmount) {
        ShipmentCharge charge = ShipmentCharge.builder().build();
        copyCharge(priced, otherCharges, odaCharge, bookingBranch, freightCalc, ratePerKgOverride,
                appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, codCharge, fovAmount, charge);
        return charge;
    }

    /** The company's To-Pay charge when {@code paymentMode} collects at delivery (To-Pay), else
     *  zero. Cash-on-delivery also collects at delivery but is the consignee's money, not a To-Pay
     *  freight collection, so it is excluded. Backend-decided — never taken from the request. */
    /** A counter COD booking: COD charge set and no credit client, so its freight was paid at booking (like PAID). */
    private static boolean counterCod(Shipment shipment, ShipmentCharge charge) {
        return charge != null && charge.getCodCharge() != null && charge.getCodCharge().signum() > 0
                && shipment.getBusinessCustomerId() == null;
    }

    /** COD charge: 2% of the amount the rider collects, never less than this. */
    static final BigDecimal COD_PERCENTAGE = new BigDecimal("2");
    static final BigDecimal COD_MINIMUM = new BigDecimal("100");

    /**
     * What the rider collects from the receiver for the shipper: on a Cash on Delivery booking, and on a business
     * customer's credit (To Be Billed) booking when one was typed. None on any other payment mode.
     */
    private static BigDecimal codAmountFor(PaymentMode paymentMode, UUID customerId, BigDecimal amount) {
        boolean allowed = paymentMode.isCashOnDelivery() || paymentMode.isRequiresCreditAccount() && customerId != null;
        return allowed && amount != null && amount.signum() > 0 ? amount : null;
    }

    /**
     * COD on an edit: a booking made with the Charges Master keeps what the clerk chose (its COD line, or none when
     * unticked); an older booking gets the master's COD. Zero when it is not COD.
     */
    private BigDecimal codChargeOnEdit(UUID shipmentId, UUID customerId, BigDecimal codAmount) {
        if (codAmount == null) {
            return BigDecimal.ZERO;
        }
        List<com.courier.modules.charge.application.BookingChargeService.Line> picked = bookingChargeService.linesFor(shipmentId);
        if (!picked.isEmpty()) {
            return picked.stream().filter(l -> l.code() == com.courier.modules.charge.domain.BookingChargeCode.COD)
                    .map(com.courier.modules.charge.application.BookingChargeService.Line::amount)
                    .findFirst().orElse(BigDecimal.ZERO);
        }
        return bookingChargeService.resolve(customerId, null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, 1, codAmount, null).codCharge();
    }

    /** 2% of the COD collection amount or {@link #COD_MINIMUM}, whichever is higher; zero when it is not COD. */
    static BigDecimal codCharge(BigDecimal codAmount) {
        if (codAmount == null || codAmount.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return percentOf(codAmount, COD_PERCENTAGE).max(COD_MINIMUM.setScale(MONEY_SCALE));
    }

    private BigDecimal toPayChargeFor(PaymentMode paymentMode) {
        if (!paymentMode.isCollectAtDelivery() || paymentMode.isCashOnDelivery()) {
            return BigDecimal.ZERO;
        }
        BigDecimal configured = companySettingsService.get().getToPayCharge();
        return configured == null ? BigDecimal.ZERO : configured;
    }

    /** Scale/rounding for money derived from a percentage — matches the column's own
     *  {@code DECIMAL(19,4)}. */
    private static final int MONEY_SCALE = 4;

    /** {@code insuranceApplicable}'s own rate — direct user request (FOV: 0.2% of the value,
     *  minimum 100), independent of the Pricing Engine's rate-driven {@code
     *  InsuranceCalculator} (which this overrides when checked). */
    private static final BigDecimal INSURANCE_PERCENTAGE = new BigDecimal("0.2");
    /** FOV is never less than this, however low the value. */
    static final BigDecimal FOV_MINIMUM = new BigDecimal("100");

    /** FOV (risk cover) when ticked: 0.2% of the value or {@link #FOV_MINIMUM}, whichever is higher. */
    static BigDecimal fov(BigDecimal value) {
        return percentOf(value == null ? BigDecimal.ZERO : value, INSURANCE_PERCENTAGE).max(FOV_MINIMUM.setScale(MONEY_SCALE));
    }

    /** The FOV amount for this value: the customer's FOV rule (V195), else 0.2% / min 100. Applied only when ticked. */
    private BigDecimal fovFor(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal value) {
        BigDecimal own = customerId == null ? null : bookingChargeService.fov(customerId, serviceTypeId, packageTypeId, value);
        return own != null ? own : fov(value);
    }

    /** What FOV is a percentage of: the invoice value, else the declared value (the Domestic page has only the latter). */
    static BigDecimal fovValue(BigDecimal invoiceValue, BigDecimal declaredValue) {
        return invoiceValue != null && invoiceValue.signum() > 0 ? invoiceValue : declaredValue;
    }

    /**
     * {@code otherCharges} is manual, typed at booking time — not part of the Pricing
     * Engine's own rate-driven breakup — so it is added on top of {@code priced.netAmount()}
     * rather than folded into the engine's calculation. GST on it is likewise computed here,
     * not by the Pricing Engine (which never sees {@code otherCharges} at all): at the
     * booking's GST % ({@link #gstPercentage}, Settings → Finance; the branch's own GST % is not used),
     * folded straight into the persisted {@code gstAmount} —
     * one combined GST figure, not a second line, so every report/receipt that already reads
     * {@code gstAmount} picks it up for free.
     *
     * <p>{@code freight} itself is District Level Freight's own authoritative figure
     * ({@code freightCalc.baseFreight()}), never {@code priced.freight()} — the Pricing
     * Engine is still called (see {@code priceIt}) purely for fuel/handling/insurance/
     * discount/round-off/GST%, which this integration does not change. Same delta trick as
     * {@code odaCharge} below: {@code freightDelta = freightCalc.baseFreight() -
     * priced.freight()} needs fresh GST at the booking's GST % ({@link #gstPercentage}),
     * since {@code priced.gstAmount()} only ever taxed the engine's own (now superseded)
     * freight figure.
     *
     * <p>The commission breakdown (V28) is computed here from the <b>booking</b> branch's
     * own percentages (V25) — "use this percentage from login branch config", each branch
     * carries its own rate. The branch's commission is taken on freight <b>after</b> the
     * company's service charge is deducted, not on the original freight:
     * <ul>
     *   <li>{@code companyCommissionOnBasicFreight = freight *
     *       companyServiceChargePercentage%} — company's cut, off the original freight</li>
     *   <li>{@code remainingFreight = freight - companyCommissionOnBasicFreight}</li>
     *   <li>{@code commissionOnBasicFreight = remainingFreight *
     *       commissionOnBasicFreight%} — branch's cut, off what's left after the company's</li>
     *   <li>{@code branchCommissionOnOtherAmount = otherCharges * (100 -
     *       commissionOnOtherCharges)%} — the branch's remainder after the company's cut</li>
     *   <li>{@code totalCommission = commissionOnBasicFreight +
     *       branchCommissionOnOtherAmount + companyCommissionOnBasicFreight} — every
     *       commission line on this shipment, summed and stored rather than re-derived on
     *       every report</li>
     * </ul>
     * The remaining freight share (after both cuts) is company/head-office revenue, not
     * stored separately.
     *
     * <p>{@code odaCharge} is an optional override of District Level Freight's own {@code
     * freightCalc.odaCharge()} — same manual-at-booking-time idea as {@code otherCharges},
     * except it replaces that line instead of adding a new one. GST is recomputed only on
     * the difference from {@code priced.odaCharge()} (the Pricing Engine's own, now-
     * superseded figure — {@code priced.gstAmount()} only ever taxed that one), at the
     * booking booking's GST % ({@link #gstPercentage}) — same source {@code gstOnOtherCharges}
     * uses. An unedited ODA still nets out correctly by the same delta-algebra {@code
     * freightDelta} above relies on.
     *
     * <p>{@code appointmentDeliveryCharge} (Appointment Delivery, manual at booking time)
     * is deliberately never taxed with GST, unlike {@code otherCharges} — direct user
     * request. Added straight into {@code netAmount}, with no corresponding line folded
     * into {@code gstAmount}.
     *
     * <p>{@code insuranceApplicable} (checkbox, manual at booking time), when true,
     * replaces the Pricing Engine's own rate-driven {@code priced.insuranceCharge()} with
     * FOV ({@link #fov}: 0.2% of the invoice value, else the declared value; at least 100) instead — same delta-and-tax treatment as {@code
     * odaCharge}: only the difference from the engine's figure needs fresh GST, since
     * {@code priced.gstAmount()} only ever taxed the engine's (now possibly superseded)
     * figure. {@code fovAmount} is already worked out by the caller ({@link #fovFor}: the customer's rule, else 0.2%, min 100).
     *
     * <p>{@code doorDeliveryCharge} (Door Delivery, manual at booking time, meaningful only
     * when {@code Shipment.deliveryType} is {@code DOOR}) is taxed with GST at the booking
     * booking's GST % ({@link #gstPercentage}) — same treatment as {@code otherCharges} (direct
     * user request; was previously GST-free like {@code appointmentDeliveryCharge}, which
     * stays untaxed). Callers already zero {@code doorDeliveryCharge} out for {@code OFFICE}
     * before it reaches here, so this method trusts it verbatim.
     *
     * <p>{@code toPayCharge} (the company's To-Pay charge, decided by {@link #toPayChargeFor} —
     * not typed) is taxed with GST at the company's GST %, same as
     * {@code doorDeliveryCharge}.
     */
    private void copyCharge(PricingResult priced, BigDecimal otherCharges, BigDecimal odaCharge,
                            com.courier.modules.company.domain.Branch bookingBranch,
                            FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                            BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                            BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal codCharge, BigDecimal fovAmount, ShipmentCharge charge) {
        BigDecimal gstRate = gstPercentage(priced);
        BigDecimal safeOtherCharges = otherCharges == null ? BigDecimal.ZERO : otherCharges;
        BigDecimal safeAppointmentDeliveryCharge =
                appointmentDeliveryCharge == null ? BigDecimal.ZERO : appointmentDeliveryCharge;
        BigDecimal safeDoorDeliveryCharge = doorDeliveryCharge == null ? BigDecimal.ZERO : doorDeliveryCharge;
        BigDecimal safeToPayCharge = toPayCharge == null ? BigDecimal.ZERO : toPayCharge;
        BigDecimal gstOnToPayCharge = percentOf(safeToPayCharge, gstRate);
        BigDecimal safeCodCharge = codCharge == null ? BigDecimal.ZERO : codCharge;
        BigDecimal gstOnCodCharge = percentOf(safeCodCharge, gstRate);
        BigDecimal safeFovAmount = fovAmount == null ? BigDecimal.ZERO : fovAmount;
        BigDecimal freight = effectiveFreight(freightCalc, ratePerKgOverride);
        BigDecimal freightDelta = freight.subtract(priced.freight());
        BigDecimal gstOnOtherCharges = percentOf(safeOtherCharges, gstRate);
        BigDecimal gstOnDoorDeliveryCharge = percentOf(safeDoorDeliveryCharge, gstRate);
        BigDecimal gstOnFreightDelta = percentOf(freightDelta, gstRate);

        BigDecimal finalOdaCharge = odaCharge == null ? freightCalc.odaCharge() : odaCharge;
        BigDecimal odaChargeDelta = finalOdaCharge.subtract(priced.odaCharge());
        BigDecimal gstOnOdaChargeDelta = percentOf(odaChargeDelta, gstRate);

        BigDecimal finalInsuranceCharge = insuranceApplicable
                ? safeFovAmount : priced.insuranceCharge();
        BigDecimal insuranceChargeDelta = finalInsuranceCharge.subtract(priced.insuranceCharge());
        BigDecimal gstOnInsuranceChargeDelta = percentOf(insuranceChargeDelta, gstRate);

        BigDecimal branchShareOfOtherCharges = BigDecimal.valueOf(100)
                .subtract(bookingBranch.getCommissionOnOtherCharges());
        BigDecimal companyCommissionOnBasicFreight =
                percentOf(freight, bookingBranch.getCompanyServiceChargePercentage());
        BigDecimal remainingFreight = freight.subtract(companyCommissionOnBasicFreight);
        BigDecimal commissionOnBasicFreight =
                percentOf(remainingFreight, bookingBranch.getCommissionOnBasicFreight());
        BigDecimal branchCommissionOnOtherAmount = percentOf(safeOtherCharges, branchShareOfOtherCharges);
        BigDecimal totalCommission = commissionOnBasicFreight
                .add(branchCommissionOnOtherAmount)
                .add(companyCommissionOnBasicFreight);

        charge.setFreight(freight);
        charge.setFuelCharge(priced.fuelCharge());
        charge.setHandlingCharge(priced.handlingCharge());
        charge.setOdaCharge(finalOdaCharge);
        charge.setInsuranceCharge(finalInsuranceCharge);
        charge.setApplicableCharges(priced.applicableCharges());
        charge.setGstAmount(priced.gstAmount().add(gstOnOtherCharges).add(gstOnOdaChargeDelta).add(gstOnFreightDelta)
                .add(gstOnInsuranceChargeDelta).add(gstOnDoorDeliveryCharge).add(gstOnToPayCharge).add(gstOnCodCharge));
        charge.setDiscountAmount(priced.discountAmount());
        // Other Charges/ODA/Door Delivery/Freight/Insurance deltas are added after the
        // Pricing Engine already rounded its own totalBeforeRoundOff — re-round the full
        // total here rather than reusing priced.roundOff(), or the persisted Net Amount
        // drifts off the company's round-off rule (e.g. no longer a multiple of 5).
        BigDecimal totalBeforeRoundOff = priced.netAmount().subtract(priced.roundOff())
                .add(safeOtherCharges).add(gstOnOtherCharges)
                .add(odaChargeDelta).add(gstOnOdaChargeDelta).add(freightDelta).add(gstOnFreightDelta)
                .add(safeAppointmentDeliveryCharge).add(safeDoorDeliveryCharge).add(gstOnDoorDeliveryCharge)
                .add(insuranceChargeDelta).add(gstOnInsuranceChargeDelta)
                .add(safeToPayCharge).add(gstOnToPayCharge)
                .add(safeCodCharge).add(gstOnCodCharge);
        BigDecimal roundedNetAmount = roundOffRule().apply(totalBeforeRoundOff);
        charge.setRoundOff(roundedNetAmount.subtract(totalBeforeRoundOff));
        charge.setOtherCharges(safeOtherCharges);
        charge.setAppointmentDeliveryCharge(safeAppointmentDeliveryCharge);
        charge.setDoorDeliveryCharge(safeDoorDeliveryCharge);
        charge.setToPayCharge(safeToPayCharge);
        charge.setCodCharge(safeCodCharge);
        charge.setCommissionOnBasicFreight(commissionOnBasicFreight);
        charge.setBranchCommissionOnOtherAmount(branchCommissionOnOtherAmount);
        charge.setCompanyCommissionOnBasicFreight(companyCommissionOnBasicFreight);
        charge.setTotalCommission(totalCommission);
        charge.setNetAmount(roundedNetAmount);
        charge.setMatchedRouteId(priced.matchedRoute() == null ? null : priced.matchedRoute().getId());
        charge.setMatchedRateId(priced.matchedRate() == null ? null : priced.matchedRate().getId());
        charge.setAppliedFreightFactor(priced.appliedFreightFactor());
        charge.setRatePerKgOverride(ratePerKgOverride);
        // Freshly calculated: a final amount typed before no longer applies (the caller puts one on again).
        charge.setSystemNetAmount(null);
        charge.setFinalAmountReason(null);
        charge.setFinalAmountChangedBy(null);
    }

    /**
     * A portal shipment's commission, by the counter formula: the company's service charge comes off the freight first, the branch
     * earns its percentage of the rest, plus its share of any other charges. No settings: no commission.
     */
    static void applyPortalCommission(ShipmentCharge charge, com.courier.modules.shipment.domain.BranchLookupPort.CommissionRates rates) {
        if (rates == null) {
            charge.setCommissionOnBasicFreight(BigDecimal.ZERO);
            charge.setBranchCommissionOnOtherAmount(BigDecimal.ZERO);
            charge.setCompanyCommissionOnBasicFreight(BigDecimal.ZERO);
            charge.setTotalCommission(BigDecimal.ZERO);
            return;
        }
        BigDecimal freight = nz(charge.getFreight());
        BigDecimal other = nz(charge.getOtherCharges());
        BigDecimal company = percentOf(freight, nz(rates.companyServiceChargePercentage()));
        BigDecimal basic = percentOf(freight.subtract(company), nz(rates.commissionOnBasicFreight()));
        BigDecimal onOther = percentOf(other, BigDecimal.valueOf(100).subtract(nz(rates.commissionOnOtherCharges())));
        charge.setCommissionOnBasicFreight(basic);
        charge.setBranchCommissionOnOtherAmount(onOther);
        charge.setCompanyCommissionOnBasicFreight(company);
        charge.setTotalCommission(basic.add(onOther).add(company));
    }

    /**
     * A free of cost (FOC) shipment: every amount on its charge is 0, the commission too, since there is no money to share.
     * What was typed for a price (Rate/KG, final amount) goes as well.
     */
    static void freeOfCost(ShipmentCharge charge) {
        BigDecimal none = BigDecimal.ZERO.setScale(MONEY_SCALE);
        charge.setFreight(none);
        charge.setFuelCharge(none);
        charge.setHandlingCharge(none);
        charge.setOdaCharge(none);
        charge.setInsuranceCharge(none);
        charge.setDocketCharge(null);
        charge.setMathadiCharge(null);
        charge.setPackingCharge(null);
        charge.setCardFuelCharge(null);
        charge.setCardFovCharge(null);
        charge.setBillingWeight(null);
        charge.setApplicableCharges(none);
        charge.setGstAmount(none);
        charge.setDiscountAmount(none);
        charge.setRoundOff(none);
        charge.setOtherCharges(none);
        charge.setAppointmentDeliveryCharge(none);
        charge.setDoorDeliveryCharge(none);
        charge.setToPayCharge(none);
        charge.setCodCharge(none);
        charge.setCommissionOnBasicFreight(none);
        charge.setBranchCommissionOnOtherAmount(none);
        charge.setCompanyCommissionOnBasicFreight(none);
        charge.setTotalCommission(none);
        charge.setNetAmount(none);
        charge.setRatePerKgOverride(null);
        charge.setSystemNetAmount(null);
        charge.setFinalAmountReason(null);
        charge.setFinalAmountChangedBy(null);
    }

    private static BigDecimal percentOf(BigDecimal amount, BigDecimal percentage) {
        return amount.multiply(percentage)
                .divide(BigDecimal.valueOf(100), MONEY_SCALE, java.math.RoundingMode.HALF_UP);
    }

    /** The GST rate of a walk-in booking: the company's (Settings → Finance → GST Percentage), not the branch's. */
    private BigDecimal bookingGstPercentage() {
        BigDecimal gst = companySettingsService.get().getGstPercentage();
        return gst == null ? BigDecimal.ZERO : gst;
    }

    /** The GST rate of a booking: the business customer's (their own GST %, else Credit customer GST %), else the walk-in rate. */
    private BigDecimal bookingGstPercentage(UUID customerId) {
        BigDecimal own = customerGstPercentage(customerId);
        return own != null ? own : bookingGstPercentage();
    }

    private BigDecimal customerGstPercentage(UUID customerId) {
        if (WITHOUT_GST.get() != null) {
            return BigDecimal.ZERO;
        }
        return customerId == null || customerGst == null ? null : customerGst.percent(customerId);
    }

    /** The rate the engine priced with, so the charges added on top of its price carry the same GST. */
    private BigDecimal gstPercentage(PricingResult priced) {
        return priced.gstPercentage() != null ? priced.gstPercentage() : bookingGstPercentage();
    }

    /** Same total {@link #copyCharge} persists as {@code netAmount} — used ahead of that
     *  call too, for the pre-booking wallet-sufficiency check and audit logging, so both
     *  never drift apart. Re-rounds per the company's {@link #roundOffRule()} the same way
     *  {@link #copyCharge} does, rather than reusing {@code priced.roundOff()}. */
    private BigDecimal netAmountWithOtherCharges(PricingResult priced, BigDecimal otherCharges,
                                                  BigDecimal odaCharge,
                                                  com.courier.modules.company.domain.Branch bookingBranch,
                                                  FreightCalculationResult freightCalc,
                                                  BigDecimal ratePerKgOverride,
                                                  BigDecimal appointmentDeliveryCharge,
                                                  boolean insuranceApplicable,
                                                  BigDecimal doorDeliveryCharge,
                                                  BigDecimal toPayCharge,
                                                  BigDecimal codCharge,
                                                  BigDecimal fovAmount) {
        BigDecimal gstRate = gstPercentage(priced);
        BigDecimal safeOtherCharges = otherCharges == null ? BigDecimal.ZERO : otherCharges;
        BigDecimal safeAppointmentDeliveryCharge =
                appointmentDeliveryCharge == null ? BigDecimal.ZERO : appointmentDeliveryCharge;
        BigDecimal safeDoorDeliveryCharge = doorDeliveryCharge == null ? BigDecimal.ZERO : doorDeliveryCharge;
        BigDecimal safeToPayCharge = toPayCharge == null ? BigDecimal.ZERO : toPayCharge;
        BigDecimal gstOnToPayCharge = percentOf(safeToPayCharge, gstRate);
        BigDecimal safeCodCharge = codCharge == null ? BigDecimal.ZERO : codCharge;
        BigDecimal gstOnCodCharge = percentOf(safeCodCharge, gstRate);
        BigDecimal safeFovAmount = fovAmount == null ? BigDecimal.ZERO : fovAmount;
        BigDecimal gstOnDoorDeliveryCharge = percentOf(safeDoorDeliveryCharge, gstRate);
        BigDecimal freight = effectiveFreight(freightCalc, ratePerKgOverride);
        BigDecimal freightDelta = freight.subtract(priced.freight());
        BigDecimal gstOnFreightDelta = percentOf(freightDelta, gstRate);
        BigDecimal finalOdaCharge = odaCharge == null ? freightCalc.odaCharge() : odaCharge;
        BigDecimal odaChargeDelta = finalOdaCharge.subtract(priced.odaCharge());
        BigDecimal gstOnOdaChargeDelta = percentOf(odaChargeDelta, gstRate);
        BigDecimal finalInsuranceCharge = insuranceApplicable
                ? safeFovAmount : priced.insuranceCharge();
        BigDecimal insuranceChargeDelta = finalInsuranceCharge.subtract(priced.insuranceCharge());
        BigDecimal gstOnInsuranceChargeDelta = percentOf(insuranceChargeDelta, gstRate);
        BigDecimal totalBeforeRoundOff = priced.netAmount().subtract(priced.roundOff())
                .add(safeOtherCharges).add(percentOf(safeOtherCharges, gstRate))
                .add(odaChargeDelta).add(gstOnOdaChargeDelta).add(freightDelta).add(gstOnFreightDelta)
                .add(safeAppointmentDeliveryCharge).add(safeDoorDeliveryCharge).add(gstOnDoorDeliveryCharge)
                .add(insuranceChargeDelta).add(gstOnInsuranceChargeDelta)
                .add(safeToPayCharge).add(gstOnToPayCharge)
                .add(safeCodCharge).add(gstOnCodCharge);
        return roundOffRule().apply(totalBeforeRoundOff);
    }

    /** The company's configured {@link RoundingRule} for Shipment Booking's final Net
     *  Amount — see {@code CompanySettings.roundOffRule}. Same resolution (and same blank/
     *  since-renamed-value fallback to {@link PricingProperties#getRoundingRule()}) as
     *  {@code PricingEngineImpl.resolveRoundingRule}, so the two never disagree. */
    private RoundingRule roundOffRule() {
        String stored = companySettingsService.get().getRoundOffRule();
        if (stored == null || stored.isBlank()) {
            return pricingProperties.getRoundingRule();
        }
        try {
            return RoundingRule.valueOf(stored);
        } catch (IllegalArgumentException invalid) {
            return pricingProperties.getRoundingRule();
        }
    }

    private void appendHistory(Shipment shipment, UUID companyId, ShipmentStatus previous,
                               ShipmentStatus status, String remarks) {
        appendHistory(shipment, companyId, previous, status, remarks, null, null, null);
    }

    /**
     * @param branchId   which branch this transition happened at — null for BOOKED/CANCELLED
     * @param manifestId which manifest this transition belongs to — set from MANIFEST_CREATED onward
     * @param vehicleId  which vehicle carried it — set only on the DISPATCHED entry
     */
    /** The fields an edit can change, as people read them, for the edit's audit entry (Activity on the shipment page). */
    static Map<String, String> editSnapshot(Shipment s) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("Shipment number", s.getShipmentNumber());
        m.put("Sender", s.getSenderName());
        m.put("Sender mobile", s.getSenderContact());
        m.put("Sender address", s.getSenderAddress());
        m.put("Pickup pincode", s.getPickupPincode());
        m.put("Receiver", s.getReceiverName());
        m.put("Receiver mobile", s.getReceiverContact());
        m.put("Receiver address", s.getReceiverAddress());
        m.put("Delivery pincode", s.getDeliveryPincode());
        m.put("Booking date", s.getBookingDate() == null ? null : s.getBookingDate().toString());
        m.put("Weight (kg)", plain(s.getActualWeight()));
        m.put("Chargeable weight (kg)", plain(s.getChargeableWeight()));
        m.put("Pieces", s.getNumberOfPackages() == null ? null : s.getNumberOfPackages().toString());
        m.put("Declared value", plain(s.getDeclaredValue()));
        m.put("Invoice value", plain(s.getInvoiceValue()));
        m.put("Service type", s.getServiceTypeId() == null ? null : s.getServiceTypeId().toString());
        m.put("Package type", s.getPackageTypeId() == null ? null : s.getPackageTypeId().toString());
        m.put("Payment mode", s.getPaymentModeId() == null ? null : s.getPaymentModeId().toString());
        m.put("Delivery type", s.getDeliveryType() == null ? null : s.getDeliveryType().name());
        m.put("Remarks", s.getRemarks());
        return m;
    }

    private static String plain(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    /** "Receiver: A → B; Weight (kg): 2 → 3"; a type (an id) shows as just "Service type changed". Empty when nothing changed. */
    static String editChanges(Map<String, String> before, Map<String, String> after) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : after.entrySet()) {
            String was = before.get(e.getKey()), now = e.getValue();
            if (Objects.equals(blankToNull(was), blankToNull(now))) continue;
            if (e.getKey().endsWith(" type") && !e.getKey().startsWith("Delivery") || e.getKey().equals("Payment mode")) {
                out.add(e.getKey() + " changed");
            } else {
                out.add(e.getKey() + ": " + (blankToNull(was) == null ? "—" : was) + " → " + (blankToNull(now) == null ? "—" : now));
            }
        }
        String text = String.join("; ", out);
        return text.length() > 900 ? text.substring(0, 900) + "…" : text;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** What a DRS assignment's audit entry keeps: the DRS number and who takes it out (rider, co-loader or vendor). */
    static Map<String, Object> drsAudit(String shipmentNumber, String drsNumber, UUID deliveryUserId, UUID coLoaderId,
                                        UUID vendorBranchId) {
        Map<String, Object> d = new java.util.LinkedHashMap<>();
        d.put("shipmentNumber", shipmentNumber);
        if (drsNumber != null && !drsNumber.isBlank()) d.put("drsNumber", drsNumber);
        if (deliveryUserId != null) d.put("deliveryUserId", deliveryUserId.toString());
        if (coLoaderId != null) d.put("coLoaderId", coLoaderId.toString());
        if (vendorBranchId != null) d.put("vendorBranchId", vendorBranchId.toString());
        return d;
    }

    private void appendHistory(Shipment shipment, UUID companyId, ShipmentStatus previous,
                               ShipmentStatus status, String remarks, UUID branchId, UUID manifestId,
                               UUID vehicleId) {
        ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                .shipmentId(shipment.getId())
                .branchId(branchId)
                .manifestId(manifestId)
                .vehicleId(vehicleId)
                .status(status)
                .previousStatus(previous)
                .remarks(remarks)
                .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                .changedAt(Instant.now())
                .build();
        entry.setCompanyId(companyId);
        historyRepository.save(entry);
        // Inside this transaction (not after commit): the partner API writes its status update (outbox) from it.
        eventPublisher.publishEvent(new ShipmentEvent.StatusRecorded(shipment.getId(), companyId, status, previous, remarks,
                branchId != null ? branchId : shipment.getCurrentLocationId(), entry.getChangedAt()));
    }

    /**
     * Informational only — which lane priced this shipment, for a support desk reading
     * the charge breakup later. Resolved fresh rather than stored, so a route renamed
     * after booking still shows its current code; a route deleted since simply shows
     * none, since {@code matchedRouteId} carries no physical FK (see the migration).
     */
    private String resolveRouteCode(ShipmentCharge charge) {
        if (charge.getMatchedRouteId() == null) {
            return null;
        }
        Route route = tryResolve(() -> routeService.getById(charge.getMatchedRouteId()));
        return route == null ? null : route.getCode();
    }

    private String resolveRateCode(ShipmentCharge charge) {
        if (charge.getMatchedRateId() == null) {
            return null;
        }
        Rate rate = tryResolve(() -> rateService.getById(charge.getMatchedRateId()));
        return rate == null ? null : rate.getRateCode();
    }

    private <T> T tryResolve(java.util.function.Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (ResourceNotFoundException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ helpers

    private Shipment loadOrThrow(UUID id, UUID companyId) {
        return shipmentRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    /** Created-role callers (no built-in role) see and act on their own branch only: true when such a caller has no
     *  branch, or their branch fails {@code atOwnBranch}. Always false for anyone else, whose checks are unchanged. */
    private boolean createdRoleOutside(java.util.function.Predicate<UUID> atOwnBranch) {
        if (!createdRoleOnly()) {
            return false;
        }
        UUID own = userLookup.branchOf(SecurityUtils.requireCurrentUser().userId(), requireCompany()).orElse(null);
        return own == null || !atOwnBranch.test(own);
    }

    private static boolean createdRoleOnly() {
        return SecurityUtils.getCurrentUser().map(CreatedRoles::onlyCreatedRoles).orElse(false);
    }

    /** A created-role caller reads or changes a shipment only when it touches their own branch (booked, delivered,
     *  held or next stop there), as their search shows it; any other is "not found". */
    private boolean touchesOwnBranchIfCreatedRole(Shipment s) {
        return !createdRoleOutside(own -> ShipmentBranchGuard.touches(s, own));
    }

    /** {@link #touchesOwnBranchIfCreatedRole} for a batch: a created-role caller's branch is looked up once, not per
     *  shipment. Anyone else: always true, with no lookup, so their path is unchanged. */
    private java.util.function.Predicate<Shipment> ownBranchFilterIfCreatedRole() {
        if (!createdRoleOnly()) {
            return s -> true;
        }
        UUID own = userLookup.branchOf(SecurityUtils.requireCurrentUser().userId(), requireCompany()).orElse(null);
        return own == null ? s -> false : s -> ShipmentBranchGuard.touches(s, own);
    }

    /** The counter desk, Customer Service and created roles reach only shipments their own branch's search shows; anyone else: always true, no lookup. */
    private java.util.function.Predicate<Shipment> deskOwnBranch() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (!BookingDeskAccess.deskOnly(caller)) {
            return s -> true;
        }
        UUID own = userLookup.branchOf(caller.userId(), requireCompany()).orElse(null);
        if (own == null) {
            return s -> BookingDeskAccess.companyWideWhenUnplaced(caller);
        }
        return s -> ShipmentBranchGuard.touches(s, own);
    }

    private void requireDeskOwnBranch(Shipment s) {
        if (!deskOwnBranch().test(s)) {
            throw new ResourceNotFoundException(ENTITY, s.getId());
        }
    }

    private void requireOwnBranchIfCreatedRole(Shipment s) {
        if (!touchesOwnBranchIfCreatedRole(s)) {
            throw new ResourceNotFoundException(ENTITY, s.getId());
        }
    }

    /** As {@link #requireOwnBranchIfCreatedRole(Shipment)} for a read that does not load the shipment itself; loads it
     *  only for a created role, so nothing changes for anyone else. */
    private void requireOwnBranchIfCreatedRole(UUID shipmentId, UUID companyId) {
        if (createdRoleOnly()) {
            requireOwnBranchIfCreatedRole(loadOrThrow(shipmentId, companyId));
        }
    }

    /** Frees a number of this month's series ({@code <YYMM><serial>}) for the company's next booking and renames the
     *  cancelled row to {@code "<number>-CXL"}. Any other number (typed, an earlier month, the old branch series) stays. */
    private void releaseShipmentNumber(Shipment shipment) {
        String number = shipment.getShipmentNumber();
        java.util.regex.Matcher m = MONTHLY_SHIPMENT_NUMBER.matcher(number);
        if (!m.matches() || !m.group(1).equals(SHIPMENT_NUMBER_PERIOD.format(Instant.now())) || Long.parseLong(m.group(2)) == 0) {
            return;
        }
        shipmentRepository.renameShipmentNumber(TimeOrderedUuid.toBytes(shipment.getId()), cancelledNumber(shipment.getCompanyId(), number));
        monthlyShipmentNumberRepository.release(
                TimeOrderedUuid.toBytes(shipment.getCompanyId()), m.group(1), Long.parseLong(m.group(2)));
    }

    /**
     * {@code "<number>-CXL"}, or {@code -CXL2}, {@code -CXL3}... when that name is taken: a released number is issued again and can be
     * cancelled again, and shipment numbers are unique per company.
     */
    private String cancelledNumber(UUID companyId, String number) {
        String candidate = number + "-CXL";
        for (int n = 2; shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, candidate) && n < 1000; n++) {
            String next = number + "-CXL" + n;
            if (next.length() > 30) {
                break; // the column is 30 wide: keep the plain name rather than overflow it
            }
            candidate = next;
        }
        return candidate;
    }

    /**
     * {@code "<YYMM><4-digit serial>"}, e.g. {@code 26120001}; the serial starts again every month and grows to five
     * digits past 9999. One series for all companies, so public tracking, which is not told the company, finds one
     * shipment. A cancelled booking's number is handed out again before the counter moves, and a number someone
     * already typed by hand is skipped.
     */
    private String nextShipmentNumber(UUID companyId) {
        String period = SHIPMENT_NUMBER_PERIOD.format(Instant.now());
        byte[] companyIdBytes = TimeOrderedUuid.toBytes(companyId);
        for (int i = 0; i < 1000; i++) {
            long serial = monthlyShipmentNumberRepository.takeReleased(companyIdBytes, period)
                    .orElseGet(() -> monthlyShipmentNumberRepository.next(period));
            String candidate = "%s%04d".formatted(period, serial);
            if (!monthlyShipmentNumberRepository.isTaken(candidate)) {
                return candidate;
            }
        }
        throw new BusinessRuleException("Could not find a free shipment number. Type one, or try again.");
    }

    /**
     * {@code "<YYMM><7-digit serial>"}, 11 digits total (e.g. {@code 260800000001}) — a
     * company-wide counter (every branch of a company shares one series), on direct
     * request replacing the old dated-random AWB format. Same collision-free counter
     * contract as {@link #nextShipmentNumber}.
     */
    private String nextTrackingNumber(UUID companyId) {
        byte[] companyIdBytes = TimeOrderedUuid.toBytes(companyId);
        companyShipmentSequenceRepository.advance(companyIdBytes);
        long serial = companyShipmentSequenceRepository.nextValue();
        String yearMonth = YEAR_MONTH.format(Instant.now());
        return "%s%07d".formatted(yearMonth, serial);
    }

    /**
     * {@code "DRS" + 6-digit serial}, e.g. {@code DRS000001} — a company-wide counter, one
     * value per bulk {@link #assignOutForDelivery} call. Same collision-free counter
     * contract as {@link #nextShipmentNumber}/{@link #nextTrackingNumber}.
     */
    private String nextDrsNumber(UUID companyId) {
        byte[] companyIdBytes = TimeOrderedUuid.toBytes(companyId);
        companyDrsSequenceRepository.advance(companyIdBytes);
        long serial = companyDrsSequenceRepository.nextValue();
        return "DRS%06d".formatted(serial);
    }

    private void requireCurrentVersion(Shipment shipment, Long expectedVersion) {
        if (expectedVersion == null) {
            return;
        }
        if (!Objects.equals(shipment.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Shipment.class, shipment.getId());
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Shipments belong to a company, so this "
                        + "operation must be performed by a user of that company."));
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUser()
                .map(user -> user.email() == null ? user.userId().toString() : user.email())
                .orElse("system");
    }
}
