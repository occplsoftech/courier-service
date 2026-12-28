package com.courier.modules.international.application;

import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.finance.application.FinanceBranchScope;
import com.courier.modules.international.domain.IntlCourier;
import com.courier.modules.international.domain.IntlCourierRepository;
import com.courier.modules.international.domain.IntlEnums.BillType;
import com.courier.modules.international.domain.IntlEnums.Direction;
import com.courier.modules.international.domain.IntlEnums.KycType;
import com.courier.modules.international.domain.IntlEnums.PayBy;
import com.courier.modules.international.domain.IntlEnums.Product;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Locale;
import java.util.UUID;

/**
 * International export / import booking (V249), as the old software's international form. Since V261 a booking is a
 * shipment like any other ({@code bookedVia} INTERNATIONAL), so tracking, out-scan, manifests and DRS see it; the courier's
 * airway number is its shipment and tracking number. Charges and GST are typed by hand; the server adds them up again so a total can
 * never disagree with its parts. The fuel % comes from the courier master and is copied onto the booking.
 */
@Service
public class InternationalBookingService {

    static final String WRITERS = "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'BOOKING_OPERATOR')";
    static final String ADMIN = "hasRole('COMPANY_ADMIN')";
    static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999.99");
    static final BigDecimal MAX_WEIGHT = new BigDecimal("99999.999");
    /** Volumetric weight in kg = L x W x H (cm) / 5000, the international air courier divisor. */
    static final BigDecimal VOLUMETRIC_DIVISOR = new BigDecimal("5000");
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    /** At most 30: the length of a shipment / tracking number. */
    private static final java.util.regex.Pattern AWB = java.util.regex.Pattern.compile("[A-Z0-9-]{4,30}");

    private final IntlCourierRepository couriers;
    private final ShipmentService shipmentService;
    private final ShipmentRepository shipments;
    private final ShipmentChargeRepository charges;
    private final ShipmentItemRepository items;
    private final CustomerRepository customers;
    private final FinanceBranchScope scope;
    private final Clock clock;

    @Autowired
    public InternationalBookingService(IntlCourierRepository couriers, ShipmentService shipmentService,
                                       ShipmentRepository shipments, ShipmentChargeRepository charges,
                                       ShipmentItemRepository items, CustomerRepository customers, FinanceBranchScope scope) {
        this(couriers, shipmentService, shipments, charges, items, customers, scope, Clock.systemUTC());
    }

    InternationalBookingService(IntlCourierRepository couriers, ShipmentService shipmentService,
                                ShipmentRepository shipments, ShipmentChargeRepository charges,
                                ShipmentItemRepository items, CustomerRepository customers, FinanceBranchScope scope,
                                Clock clock) {
        this.couriers = couriers;
        this.shipmentService = shipmentService;
        this.shipments = shipments;
        this.charges = charges;
        this.items = items;
        this.customers = customers;
        this.scope = scope;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- courier master

    public record CourierCommand(String name, String forwarder, BigDecimal fuelSurchargePercent, Boolean active) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<IntlCourier> couriers(boolean activeOnly) {
        return couriers.findAllOfCompany(scope.requireCompany()).stream()
                .filter(c -> !activeOnly || c.isActive()).toList();
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public IntlCourier createCourier(CourierCommand command) {
        UUID companyId = scope.requireCompany();
        IntlCourier c = new IntlCourier();
        applyCourier(c, command, companyId, null);
        return couriers.save(c);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public IntlCourier updateCourier(UUID id, CourierCommand command) {
        UUID companyId = scope.requireCompany();
        IntlCourier c = loadCourier(id, companyId);
        applyCourier(c, command, companyId, id);
        return couriers.save(c);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public void deleteCourier(UUID id) {
        UUID companyId = scope.requireCompany();
        IntlCourier c = loadCourier(id, companyId);
        c.softDelete(scope.caller().userId());
        couriers.save(c);
    }

    private void applyCourier(IntlCourier c, CourierCommand command, UUID companyId, UUID exceptId) {
        if (command == null) {
            throw new BusinessRuleException("Enter the courier's details.");
        }
        String name = required(command.name(), "the courier name", 100);
        if (couriers.nameTaken(companyId, name, exceptId)) {
            throw new DuplicateResourceException("A courier named " + name + " already exists.");
        }
        BigDecimal fuel = command.fuelSurchargePercent() == null ? BigDecimal.ZERO : command.fuelSurchargePercent();
        if (fuel.signum() < 0 || fuel.compareTo(new BigDecimal("100")) > 0) {
            throw new BusinessRuleException("The fuel surcharge must be between 0 and 100 %.");
        }
        c.setName(name);
        c.setForwarder(optional(command.forwarder(), "the forwarder", 100));
        c.setFuelSurchargePercent(fuel.setScale(2, RoundingMode.HALF_UP));
        if (command.active() != null) {
            c.setActive(command.active());
        } else if (exceptId == null) {
            c.setActive(true);
        }
    }

    private IntlCourier loadCourier(UUID id, UUID companyId) {
        return couriers.findById(id)
                .filter(c -> companyId.equals(c.getCompanyId()) && !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Courier", id));
    }

    // ---------------------------------------------------------------- booking

    public record PackageLine(
            @NotNull(message = "Enter the number of boxes.") @Min(value = 1, message = "The number of boxes must be 1 or more.")
            @Max(value = 9999, message = "At most 9999 boxes in a row.") Integer boxes,
            @NotNull(message = "Enter the weight per box.") @Positive(message = "The weight per box must be more than 0 kg.")
            BigDecimal weightPerBox,
            @Positive(message = "The length must be more than 0 cm.") BigDecimal lengthCm,
            @Positive(message = "The width must be more than 0 cm.") BigDecimal widthCm,
            @Positive(message = "The height must be more than 0 cm.") BigDecimal heightCm,
            @PositiveOrZero(message = "The chargeable weight cannot be negative.") BigDecimal chargeableWeight) {
    }

    public record Charges(@PositiveOrZero(message = "The freight cannot be negative.") BigDecimal freight,
                          @PositiveOrZero(message = "The destination charge cannot be negative.") BigDecimal destination,
                          @PositiveOrZero(message = "The ESS cannot be negative.") BigDecimal ess,
                          @PositiveOrZero(message = "The transport charge cannot be negative.") BigDecimal transport,
                          @PositiveOrZero(message = "The clearance charge cannot be negative.") BigDecimal clearance,
                          @PositiveOrZero(message = "The other charge cannot be negative.") BigDecimal other,
                          @PositiveOrZero(message = "The CGST cannot be negative.") BigDecimal cgst,
                          @PositiveOrZero(message = "The SGST cannot be negative.") BigDecimal sgst,
                          @PositiveOrZero(message = "The IGST cannot be negative.") BigDecimal igst) {
    }

    /**
     * The booking request. Bean Validation (IS027) checks what can be checked field by field, so the API refuses a bad
     * booking with a clear message even when the form is bypassed; {@link #book} checks the same rules again.
     */
    public record BookCommand(UUID branchId, LocalDate bookingDate,
                              @NotNull(message = "Choose export or import.") Direction direction,
                              @NotNull(message = "Choose the bill type.") BillType billType,
                              @NotNull(message = "Choose document or non-document.") Product product,
                              @NotNull(message = "Choose the courier.") UUID courierId,
                              @NotBlank(message = "Enter the airway number.") @Size(max = 40, message = "The airway number can be at most 40 characters.")
                              String awbNo,
                              @Size(max = 60, message = "The forward number can be at most 60 characters.") String forwardNo,
                              @NotBlank(message = "Enter the content description.") @Size(max = 500, message = "The description can be at most 500 characters.")
                              String description,
                              UUID customerId,
                              @NotBlank(message = "Enter the consigner name.") @Size(max = 150, message = "The consigner name can be at most 150 characters.")
                              String consignerName,
                              @NotBlank(message = "Enter the consigner mobile number.") String consignerContact,
                              @NotBlank(message = "Enter the consigner address.") @Size(max = 500, message = "The consigner address can be at most 500 characters.")
                              String consignerAddress,
                              @NotBlank(message = "Enter the consigner pincode.") @Pattern(regexp = "\\s*[1-9][0-9]{5}\\s*", message = "The consigner pincode has 6 digits.")
                              String consignerPincode,
                              @Size(max = 100, message = "The state can be at most 100 characters.") String consignerState,
                              @NotBlank(message = "Enter the consigner city.") @Size(max = 100, message = "The consigner city can be at most 100 characters.")
                              String consignerCity,
                              KycType kycType,
                              @Size(max = 40, message = "The KYC number can be at most 40 characters.") String kycNumber,
                              @NotBlank(message = "Enter the consignee name.") @Size(max = 150, message = "The consignee name can be at most 150 characters.")
                              String consigneeName,
                              @Size(max = 150, message = "The consignee company can be at most 150 characters.") String consigneeCompany,
                              @NotBlank(message = "Enter the consignee address.") @Size(max = 500, message = "The consignee address can be at most 500 characters.")
                              String consigneeAddress,
                              @NotBlank(message = "Enter the consignee city.") @Size(max = 100, message = "The consignee city can be at most 100 characters.")
                              String consigneeCity,
                              @Size(max = 20, message = "The zip code can be at most 20 characters.") String consigneeZipcode,
                              @NotBlank(message = "Choose the destination country.") @Pattern(regexp = "[A-Za-z]{2}", message = "Choose the destination country.")
                              String countryCode,
                              @NotBlank(message = "Choose the destination country.") @Size(max = 100, message = "The country name can be at most 100 characters.")
                              String countryName,
                              @NotBlank(message = "Enter the consignee phone number.") @Size(max = 20, message = "The consignee phone can be at most 20 characters.")
                              String consigneeContact,
                              @Size(max = 150, message = "The consignee email can be at most 150 characters.") String consigneeEmail,
                              @NotEmpty(message = "Add at least one box row.") @Size(max = 100, message = "At most 100 box rows.")
                              List<@Valid @NotNull(message = "A box row is empty.") PackageLine> packages,
                              @NotNull(message = "Enter the charges.") @Valid Charges charges,
                              @NotNull(message = "Choose how it is paid.") PayBy payBy,
                              @Size(max = 60, message = "The reference number can be at most 60 characters.") String refNo,
                              @PositiveOrZero(message = "The declared value cannot be negative.") BigDecimal declaredValue) {

        @JsonIgnore
        @AssertTrue(message = "Enter a 10-digit Indian mobile number for the consigner.")
        public boolean isConsignerMobileValid() {
            return consignerContact == null || consignerContact.isBlank() || IntlBookingRules.indianMobile(consignerContact) != null;
        }

        @JsonIgnore
        @AssertTrue(message = "Enter the consignee phone number with 7 to 15 digits.")
        public boolean isConsigneePhoneValid() {
            return consigneeContact == null || consigneeContact.isBlank() || IntlBookingRules.intlPhone(consigneeContact);
        }

        @JsonIgnore
        @AssertTrue(message = "Enter a valid consignee email.")
        public boolean isConsigneeEmailValid() {
            return consigneeEmail == null || consigneeEmail.isBlank() || IntlBookingRules.email(consigneeEmail);
        }

        @JsonIgnore
        @AssertTrue(message = "Enter the consignee zip code (letters, digits, space or dash).")
        public boolean isConsigneeZipcodeValid() {
            boolean blank = consigneeZipcode == null || consigneeZipcode.isBlank();
            return blank ? !IntlBookingRules.needsPostcode(countryCode) : IntlBookingRules.zip(consigneeZipcode);
        }

        @JsonIgnore
        @AssertTrue(message = "Enter the KYC number in the right format for its type, or choose the KYC type.")
        public boolean isKycValid() {
            boolean blank = kycNumber == null || kycNumber.isBlank();
            if (kycType == null) {
                return blank;
            }
            return !blank && IntlBookingRules.kycProblem(kycType, kycNumber) == null;
        }

        @JsonIgnore
        @AssertTrue(message = "Enter the declared value of a non-document shipment.")
        public boolean isDeclaredValueGiven() {
            return product != Product.NON_DOCUMENT || declaredValue != null && declaredValue.signum() > 0;
        }
    }

    /** A box row: boxes x weight per box = its actual weight; its chargeable weight is worked out, not stored. */
    public record Box(int lineNo, int boxes, BigDecimal weightPerBox, BigDecimal actualWeight, BigDecimal lengthCm,
                      BigDecimal widthCm, BigDecimal heightCm, BigDecimal chargeableWeight) {
    }

    /** An international booking: the shipment, its charges (null only on a row without one) and its box rows. */
    public record Booked(Shipment shipment, ShipmentCharge charge, List<Box> boxes, String invoiceNumber) {
        public Booked(Shipment shipment, ShipmentCharge charge, List<Box> boxes) {
            this(shipment, charge, boxes, null);
        }
    }

    /** The courier as a booking keeps it: its fuel % is that of the booking day. */
    private record CourierUsed(UUID id, String name, String forwarder, BigDecimal fuelPercent) {
        static CourierUsed of(IntlCourier c) {
            return new CourierUsed(c.getId(), c.getName(), c.getForwarder(), c.getFuelSurchargePercent());
        }
    }

    /** A checked booking request: the shipment's details (without number and branch), its charges and box rows. */
    private record Prepared(Shipment shipment, ShipmentCharge charge, List<Box> boxes, List<ShipmentItem> items) {
    }

    @Transactional
    @PreAuthorize(WRITERS)
    public Booked book(BookCommand c) {
        if (c == null) {
            throw new BusinessRuleException("Enter the booking.");
        }
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        UUID branchId = scope.resolveBranch(c.branchId(), companyId, caller);
        requireChoices(c);
        CourierUsed courier = CourierUsed.of(activeCourier(c.courierId(), companyId));
        String awb = required(c.awbNo(), "the airway number", 40).toUpperCase(Locale.ROOT).replace(" ", "");
        if (!AWB.matcher(awb).matches()) {
            throw new BusinessRuleException("The airway number can only have letters, digits and '-' (4 to 30).");
        }
        if (shipments.existsByCompanyIdAndShipmentNumber(companyId, awb)
                || shipments.existsByCompanyIdAndTrackingNumber(companyId, awb)) {
            throw new DuplicateResourceException("Airway number " + awb + " is already booked.");
        }
        Prepared p = prepare(c, companyId, courier, LocalDate.now(clock.withZone(INDIA)));
        p.shipment().setShipmentNumber(awb);
        p.shipment().setBookingBranchId(branchId);
        Shipment saved = shipmentService.createInternational(p.shipment(), p.charge(), p.items(), c.billType() == BillType.CREDIT,
                "International " + c.direction().name().toLowerCase(Locale.ROOT) + " booked with " + courier.name());
        return new Booked(saved, p.charge(), p.boxes());
    }

    /**
     * Corrects a booking that is still BOOKED, checked as {@link #book}. The airway number and the branch stay; a request
     * naming another is refused rather than ignored. The booked courier keeps the fuel % of the booking day (also when it
     * is inactive or removed by now); another courier brings its own.
     */
    @Transactional
    @PreAuthorize(WRITERS)
    public Booked update(UUID id, Long version, BookCommand c) {
        if (c == null) {
            throw new BusinessRuleException("Enter the booking.");
        }
        Shipment current = loadVisible(id);
        UUID companyId = current.getCompanyId();
        if (!current.isEditable()) {
            throw new BusinessRuleException("Shipment " + current.getShipmentNumber() + " can only be edited while BOOKED.");
        }
        if (c.awbNo() == null || !current.getShipmentNumber().equals(c.awbNo().toUpperCase(Locale.ROOT).replace(" ", ""))) {
            throw new BusinessRuleException("The airway number cannot be changed. Cancel this booking and book it with the right number.");
        }
        if (c.branchId() != null && !c.branchId().equals(current.getBookingBranchId())) {
            throw new BusinessRuleException("The branch of a booking cannot be changed.");
        }
        requireChoices(c);
        CourierUsed courier;
        if (c.courierId().equals(current.getIntlCourierId())) {
            BigDecimal fuel = charges.findByShipmentIdWithinCompany(id, companyId).map(ShipmentCharge::getIntlFuelPercent)
                    .orElse(null);
            courier = new CourierUsed(current.getIntlCourierId(), current.getIntlCourierName(), current.getIntlForwarder(), fuel);
        } else {
            courier = CourierUsed.of(activeCourier(c.courierId(), companyId));
        }
        Prepared p = prepare(c, companyId, courier, current.getBookingDate());
        Shipment saved = shipmentService.updateInternational(id, version, p.shipment(), p.charge(), p.items(),
                c.billType() == BillType.CREDIT);
        return new Booked(saved, p.charge(), p.boxes(), shipmentService.internationalInvoiceNumber(id));
    }

    private static void requireChoices(BookCommand c) {
        if (c.direction() == null || c.billType() == null || c.product() == null || c.payBy() == null) {
            throw new BusinessRuleException("Choose export / import, the bill type, the product and how it is paid.");
        }
        if (c.courierId() == null) {
            throw new BusinessRuleException("Choose the courier.");
        }
    }

    private IntlCourier activeCourier(UUID courierId, UUID companyId) {
        IntlCourier courier = loadCourier(courierId, companyId);
        if (!courier.isActive()) {
            throw new BusinessRuleException(courier.getName() + " is inactive: choose another courier.");
        }
        return courier;
    }

    /** Checks the request and works out its weights and charges; {@code defaultDate} when it gives no booking date. */
    private Prepared prepare(BookCommand c, UUID companyId, CourierUsed courier, LocalDate defaultDate) {
        LocalDate date = c.bookingDate() == null ? defaultDate : c.bookingDate();
        if (date.isAfter(LocalDate.now(clock.withZone(INDIA)))) {
            throw new BusinessRuleException("The booking date cannot be in the future.");
        }
        if (c.billType() == BillType.CREDIT) {
            if (c.customerId() == null) {
                throw new BusinessRuleException("A credit booking needs the customer.");
            }
            if (c.payBy() != PayBy.CREDIT) {
                throw new BusinessRuleException("A credit booking is paid by credit.");
            }
        } else if (c.payBy() == PayBy.CREDIT) {
            throw new BusinessRuleException("A cash bill is paid by cash, UPI, card or bank transfer, not credit.");
        }
        if (c.customerId() != null && customers.findByIdWithinCompany(c.customerId(), companyId).isEmpty()) {
            throw new ResourceNotFoundException("Customer", c.customerId());
        }

        Shipment s = Shipment.builder().build();
        s.setBookingDate(date);
        s.setIntlDirection(c.direction().name());
        s.setIntlBillType(c.billType().name());
        s.setShipmentType(c.product() == Product.DOCUMENT ? ShipmentType.DOCUMENT : ShipmentType.NON_DOCUMENT);
        s.setIntlCourierId(courier.id());
        s.setIntlCourierName(courier.name());
        s.setIntlForwarder(courier.forwarder());
        s.setForwarderNumber(optional(c.forwardNo(), "the forward number", 60));
        s.setRemarks(required(c.description(), "the content description", 500));
        s.setBusinessCustomerId(c.customerId());

        s.setSenderName(required(c.consignerName(), "the consigner name", 150));
        String mobile = IntlBookingRules.indianMobile(required(c.consignerContact(), "the consigner mobile number", 20));
        if (mobile == null) {
            throw new BusinessRuleException("Enter a 10-digit Indian mobile number for the consigner.");
        }
        s.setSenderContact(mobile);
        s.setSenderAddress(required(c.consignerAddress(), "the consigner address", 500));
        String pin = required(c.consignerPincode(), "the consigner pincode", 10);
        if (!IntlBookingRules.pincode(pin)) {
            throw new BusinessRuleException("The consigner pincode has 6 digits.");
        }
        s.setPickupPincode(pin);
        s.setSenderState(optional(c.consignerState(), "the state", 100));
        s.setFromCity(required(c.consignerCity(), "the consigner city", 100));
        String kycNumber = optional(c.kycNumber(), "the KYC number", 40);
        if (c.kycType() != null && kycNumber == null) {
            throw new BusinessRuleException("Enter the " + c.kycType().name() + " number.");
        }
        if (c.kycType() == null && kycNumber != null) {
            throw new BusinessRuleException("Choose the KYC type.");
        }
        String kycProblem = IntlBookingRules.kycProblem(c.kycType(), kycNumber);
        if (kycProblem != null) {
            throw new BusinessRuleException(kycProblem);
        }
        s.setKycType(c.kycType() == null ? null : c.kycType().name());
        s.setKycNumber(kycNumber == null ? null : kycNumber.toUpperCase(Locale.ROOT));

        s.setReceiverName(required(c.consigneeName(), "the consignee name", 150));
        s.setReceiverCompany(optional(c.consigneeCompany(), "the consignee company", 150));
        s.setReceiverAddress(required(c.consigneeAddress(), "the consignee address", 500));
        String consigneeCity = required(c.consigneeCity(), "the consignee city", 100);
        String country = required(c.countryCode(), "the destination country", 3).toUpperCase(Locale.ROOT);
        if (!country.matches("[A-Z]{2,3}")) {
            throw new BusinessRuleException("Choose the destination country.");
        }
        String zip = optional(c.consigneeZipcode(), "the zip code", 20);
        if (zip == null ? IntlBookingRules.needsPostcode(country) : !IntlBookingRules.zip(zip)) {
            throw new BusinessRuleException("Enter the consignee zip code (letters, digits, space or dash).");
        }
        s.setReceiverZipcode(zip);
        String countryName = required(c.countryName(), "the destination country", 100);
        s.setDestinationCountryCode(country);
        s.setDestinationCountryName(countryName);
        s.setToCity(consigneeCity + ", " + countryName);
        // A domestic shipment's delivery pincode: the zip code (cut to the column), else the country code.
        s.setDeliveryPincode(zip == null ? country : zip.length() > 10 ? zip.substring(0, 10) : zip);
        String consigneeContact = required(c.consigneeContact(), "the consignee phone number", 20);
        if (!IntlBookingRules.intlPhone(consigneeContact)) {
            throw new BusinessRuleException("Enter the consignee phone number with 7 to 15 digits.");
        }
        s.setReceiverContact(consigneeContact);
        String email = optional(c.consigneeEmail(), "the consignee email", 150);
        if (email != null && !IntlBookingRules.email(email)) {
            throw new BusinessRuleException("Enter a valid consignee email.");
        }
        s.setReceiverEmail(email);

        List<Box> boxes = packageLines(c.packages());
        BigDecimal actual = boxes.stream().map(Box::actualWeight).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal chargeable = com.courier.modules.pricing.domain.ChargeableWeightCalculator.charged(
                boxes.stream().map(Box::chargeableWeight).reduce(BigDecimal.ZERO, BigDecimal::add), c.product() == Product.DOCUMENT);
        if (actual.compareTo(MAX_WEIGHT) > 0 || chargeable.compareTo(MAX_WEIGHT) > 0) {
            throw new BusinessRuleException("The total weight is too large.");
        }
        s.setNumberOfPackages(boxes.stream().mapToInt(Box::boxes).sum());
        s.setActualWeight(actual);
        s.setVolumetricWeight(BigDecimal.ZERO);
        s.setChargeableWeight(chargeable);

        ShipmentCharge charge = charges(c.charges(), courier.fuelPercent());
        // The declared (customs) value in rupees; a non-document shipment must have one. A document without one keeps
        // the bill's grand total, as a shipment needs a declared value.
        BigDecimal declared = c.declaredValue();
        if (declared != null && (declared.signum() < 0 || declared.compareTo(MAX_AMOUNT) > 0)) {
            throw new BusinessRuleException("The declared value is not valid.");
        }
        if (c.product() == Product.NON_DOCUMENT && (declared == null || declared.signum() <= 0)) {
            throw new BusinessRuleException("Enter the declared value of a non-document shipment.");
        }
        s.setDeclaredValue(declared == null || declared.signum() <= 0 ? charge.getNetAmount()
                : declared.setScale(2, RoundingMode.HALF_UP));
        s.setIntlPayBy(c.payBy().name());
        s.setIntlRefNo(optional(c.refNo(), "the reference number", 60));

        String itemName = s.getRemarks() == null ? null : s.getRemarks().length() > 150 ? s.getRemarks().substring(0, 150) : s.getRemarks();
        List<ShipmentItem> rows = boxes.stream().map(b -> ShipmentItem.builder()
                .itemName(itemName == null ? "Box row " + b.lineNo() : itemName)
                .quantity(b.boxes()).weight(b.actualWeight())
                .lengthCm(b.lengthCm()).widthCm(b.widthCm()).heightCm(b.heightCm())
                .build()).toList();
        return new Prepared(s, charge, boxes, new ArrayList<>(rows));
    }

    /** The pickup pincode of a booking whose consigner has none (a shipment needs one). */
    public static final String NO_PINCODE = "000000";

    static List<Box> packageLines(List<PackageLine> input) {
        if (input == null || input.isEmpty()) {
            throw new BusinessRuleException("Add at least one box row.");
        }
        if (input.size() > 100) {
            throw new BusinessRuleException("At most 100 box rows.");
        }
        List<Box> out = new ArrayList<>();
        int n = 0;
        for (PackageLine l : input) {
            n++;
            if (l == null || l.boxes() == null || l.boxes() < 1 || l.boxes() > 9999) {
                throw new BusinessRuleException("Row " + n + ": enter the number of boxes (1 or more).");
            }
            if (l.weightPerBox() == null || l.weightPerBox().signum() <= 0 || l.weightPerBox().compareTo(MAX_WEIGHT) > 0) {
                throw new BusinessRuleException("Row " + n + ": enter the weight per box in kg.");
            }
            BigDecimal actual = l.weightPerBox().multiply(BigDecimal.valueOf(l.boxes())).setScale(3, RoundingMode.HALF_UP);
            BigDecimal len = dimension(l.lengthCm(), n, "length");
            BigDecimal wid = dimension(l.widthCm(), n, "width");
            BigDecimal hei = dimension(l.heightCm(), n, "height");
            int given = (len == null ? 0 : 1) + (wid == null ? 0 : 1) + (hei == null ? 0 : 1);
            if (given != 0 && given != 3) {
                throw new BusinessRuleException("Row " + n + ": enter all of length, width and height, or none.");
            }
            BigDecimal chargeable = chargeable(l.boxes(), actual, len, wid, hei);
            if (l.chargeableWeight() != null) {
                if (l.chargeableWeight().signum() < 0 || l.chargeableWeight().compareTo(MAX_WEIGHT) > 0) {
                    throw new BusinessRuleException("Row " + n + ": the chargeable weight is not valid.");
                }
                // A courier may bill more than the actual / volumetric weight (e.g. rounded up): keep the larger.
                chargeable = chargeable.max(l.chargeableWeight().setScale(3, RoundingMode.HALF_UP));
            }
            out.add(new Box(n, l.boxes(), l.weightPerBox().setScale(3, RoundingMode.HALF_UP), actual, len, wid, hei,
                    chargeable));
        }
        return out;
    }

    /** The larger of the actual and the volumetric weight (L x W x H / 5000 per box) of a box row. */
    static BigDecimal chargeable(int boxes, BigDecimal actual, BigDecimal len, BigDecimal wid, BigDecimal hei) {
        if (len == null || wid == null || hei == null) {
            return actual;
        }
        BigDecimal volumetric = len.multiply(wid).multiply(hei).multiply(BigDecimal.valueOf(boxes))
                .divide(VOLUMETRIC_DIVISOR, 3, RoundingMode.HALF_UP);
        return actual.max(volumetric);
    }

    /** A saved shipment item as a box row (its chargeable weight worked out again from its size). */
    static Box box(int lineNo, ShipmentItem i) {
        int boxes = i.getQuantity() == null || i.getQuantity() < 1 ? 1 : i.getQuantity();
        BigDecimal actual = i.getWeight() == null ? BigDecimal.ZERO : i.getWeight();
        return new Box(lineNo, boxes, actual.divide(BigDecimal.valueOf(boxes), 3, RoundingMode.HALF_UP), actual,
                i.getLengthCm(), i.getWidthCm(), i.getHeightCm(),
                chargeable(boxes, actual, i.getLengthCm(), i.getWidthCm(), i.getHeightCm()));
    }

    private static BigDecimal dimension(BigDecimal v, int row, String what) {
        if (v == null || v.signum() == 0) {
            return null;
        }
        if (v.signum() < 0 || v.compareTo(new BigDecimal("999999.99")) > 0) {
            throw new BusinessRuleException("Row " + row + ": the " + what + " is not valid.");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * The booking's charges: total = freight + destination + ESS + transport + clearance + other; fuel = total x fuel %;
     * sub total = total + fuel; grand total (the shipment's net amount) = sub total + CGST + SGST + IGST.
     */
    static ShipmentCharge charges(Charges c, BigDecimal fuelPercent) {
        if (c == null) {
            throw new BusinessRuleException("Enter the charges.");
        }
        BigDecimal freight = money(c.freight(), "freight");
        BigDecimal destination = money(c.destination(), "destination charge");
        BigDecimal ess = money(c.ess(), "ESS");
        BigDecimal transport = money(c.transport(), "transport charge");
        BigDecimal clearance = money(c.clearance(), "clearance charge");
        BigDecimal other = money(c.other(), "other charge");
        BigDecimal others = destination.add(ess).add(transport).add(clearance).add(other);
        BigDecimal total = freight.add(others);
        if (total.signum() <= 0) {
            throw new BusinessRuleException("Enter the freight or another charge.");
        }
        BigDecimal pct = fuelPercent == null ? BigDecimal.ZERO.setScale(2) : fuelPercent.setScale(2, RoundingMode.HALF_UP);
        BigDecimal fuel = total.multiply(pct).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        BigDecimal cgst = money(c.cgst(), "CGST");
        BigDecimal sgst = money(c.sgst(), "SGST");
        BigDecimal igst = money(c.igst(), "IGST");
        BigDecimal grand = total.add(fuel).add(cgst).add(sgst).add(igst);
        if (grand.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessRuleException("The grand total is too large.");
        }
        ShipmentCharge charge = ShipmentCharge.builder().build();
        charge.setFreight(freight);
        charge.setFuelCharge(fuel);
        charge.setOtherCharges(others);
        charge.setGstAmount(cgst.add(sgst).add(igst));
        charge.setNetAmount(grand);
        charge.setIntlDestinationCharge(destination);
        charge.setIntlEssCharge(ess);
        charge.setIntlTransportCharge(transport);
        charge.setIntlClearanceCharge(clearance);
        charge.setIntlOtherCharge(other);
        charge.setIntlFuelPercent(pct);
        charge.setIntlCgstAmount(cgst);
        charge.setIntlSgstAmount(sgst);
        charge.setIntlIgstAmount(igst);
        return charge;
    }

    private static BigDecimal money(BigDecimal v, String what) {
        if (v == null) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (v.signum() < 0) {
            throw new BusinessRuleException("The " + what + " cannot be negative.");
        }
        if (v.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessRuleException("The " + what + " is too large.");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    // ---------------------------------------------------------------- list / get / cancel

    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<Booked> search(UUID branchId, LocalDate from, LocalDate to, String q) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        LocalDate today = LocalDate.now(clock.withZone(INDIA));
        LocalDate end = to == null ? today : to;
        LocalDate start = from == null ? end.minusDays(30) : from;
        if (start.isAfter(end)) {
            throw new BusinessRuleException("The from date is after the to date.");
        }
        if (start.plusDays(366).isBefore(end)) {
            throw new BusinessRuleException("Choose at most one year.");
        }
        UUID branch = scope.companyWide(caller) && branchId == null ? null : scope.resolveBranch(branchId, companyId, caller);
        String term = q == null ? "" : q.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        List<Shipment> found;
        if (term.isEmpty()) {
            found = shipments.searchInternational(companyId, branch, start, end, null, null, null, Pageable.unpaged());
        } else {
            // A search finds a booking of any date (a shipment number is looked up, not browsed), newest first.
            String number = term.replace(" ", "");
            found = shipments.searchInternational(companyId, branch, SEARCH_FROM, today, "%" + likeEscape(term) + "%",
                    "%" + likeEscape(number) + "%", term, PageRequest.of(0, SEARCH_LIMIT));
        }
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, ShipmentCharge> byShipment = charges.findByShipmentIdIn(found.stream().map(Shipment::getId).toList())
                .stream().collect(Collectors.toMap(ShipmentCharge::getShipmentId, Function.identity(), (a, b) -> a));
        return found.stream().map(s -> new Booked(s, byShipment.get(s.getId()), null)).toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public Booked get(UUID id) {
        return withDetails(loadVisible(id));
    }

    @Transactional
    @PreAuthorize(WRITERS)
    public Booked cancel(UUID id, String reason) {
        Shipment s = loadVisible(id);
        if (s.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("This booking is already cancelled.");
        }
        String why = required(reason, "the reason for cancelling", 255);
        return withDetails(shipmentService.cancel(s.getId(), why));
    }

    private Booked withDetails(Shipment s) {
        UUID companyId = s.getCompanyId();
        ShipmentCharge charge = charges.findByShipmentIdWithinCompany(s.getId(), companyId).orElse(null);
        List<ShipmentItem> rows = items.findAllByShipmentIdWithinCompany(s.getId(), companyId);
        List<Box> boxes = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            boxes.add(box(i + 1, rows.get(i)));
        }
        return new Booked(s, charge, boxes, shipmentService.internationalInvoiceNumber(s.getId()));
    }

    private Shipment loadVisible(UUID id) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        Shipment s = shipments.findByIdWithinCompany(id, companyId)
                .filter(Shipment::isInternational)
                .orElseThrow(() -> new ResourceNotFoundException("International shipment", id));
        if (!scope.companyWide(caller)) {
            UUID own = scope.ownBranch(caller.userId(), companyId).orElse(null);
            if (!s.getBookingBranchId().equals(own)) {
                throw new ResourceNotFoundException("International shipment", id);
            }
        }
        return s;
    }

    // ---------------------------------------------------------------- helpers

    /** The earliest booking date a search looks at, and the most rows it returns. */
    static final LocalDate SEARCH_FROM = LocalDate.of(2000, 1, 1);
    static final int SEARCH_LIMIT = 500;

    /** A search term with LIKE's wildcards (and the escape character {@code !}) taken literally. */
    static String likeEscape(String term) {
        return term.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    static String required(String v, String what, int max) {
        String t = v == null ? "" : v.trim();
        if (t.isEmpty()) {
            throw new BusinessRuleException("Enter " + what + ".");
        }
        if (t.length() > max) {
            throw new BusinessRuleException("The " + what.replaceFirst("^the ", "") + " can be at most " + max + " characters.");
        }
        return t;
    }

    static String optional(String v, String what, int max) {
        String t = v == null ? "" : v.trim();
        if (t.isEmpty()) {
            return null;
        }
        if (t.length() > max) {
            throw new BusinessRuleException("The " + what.replaceFirst("^the ", "") + " can be at most " + max + " characters.");
        }
        return t;
    }
}
