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
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.regex.Pattern;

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
    private static final Pattern AWB = Pattern.compile("[A-Z0-9-]{4,30}");
    private static final Pattern PHONE = Pattern.compile("\\+?[0-9][0-9 -]{5,22}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final Pattern PINCODE = Pattern.compile("[0-9]{6}");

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

    public record PackageLine(Integer boxes, BigDecimal weightPerBox, BigDecimal lengthCm, BigDecimal widthCm,
                              BigDecimal heightCm, BigDecimal chargeableWeight) {
    }

    public record Charges(BigDecimal freight, BigDecimal destination, BigDecimal ess, BigDecimal transport,
                          BigDecimal clearance, BigDecimal other, BigDecimal cgst, BigDecimal sgst, BigDecimal igst) {
    }

    public record BookCommand(UUID branchId, LocalDate bookingDate, Direction direction, BillType billType,
                              Product product, UUID courierId, String awbNo, String forwardNo, String description,
                              UUID customerId, String consignerName, String consignerContact, String consignerAddress,
                              String consignerPincode, String consignerState, String consignerCity,
                              KycType kycType, String kycNumber,
                              String consigneeName, String consigneeCompany, String consigneeAddress,
                              String consigneeCity, String consigneeZipcode, String countryCode, String countryName,
                              String consigneeContact, String consigneeEmail,
                              List<PackageLine> packages, Charges charges, PayBy payBy, String refNo) {
    }

    /** A box row: boxes x weight per box = its actual weight; its chargeable weight is worked out, not stored. */
    public record Box(int lineNo, int boxes, BigDecimal weightPerBox, BigDecimal actualWeight, BigDecimal lengthCm,
                      BigDecimal widthCm, BigDecimal heightCm, BigDecimal chargeableWeight) {
    }

    /** An international booking: the shipment, its charges (null only on a row without one) and its box rows. */
    public record Booked(Shipment shipment, ShipmentCharge charge, List<Box> boxes) {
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
        LocalDate today = LocalDate.now(clock.withZone(INDIA));
        LocalDate date = c.bookingDate() == null ? today : c.bookingDate();
        if (date.isAfter(today)) {
            throw new BusinessRuleException("The booking date cannot be in the future.");
        }
        if (c.direction() == null || c.billType() == null || c.product() == null || c.payBy() == null) {
            throw new BusinessRuleException("Choose export / import, the bill type, the product and how it is paid.");
        }
        if (c.courierId() == null) {
            throw new BusinessRuleException("Choose the courier.");
        }
        IntlCourier courier = loadCourier(c.courierId(), companyId);
        if (!courier.isActive()) {
            throw new BusinessRuleException(courier.getName() + " is inactive: choose another courier.");
        }
        String awb = required(c.awbNo(), "the airway number", 40).toUpperCase(Locale.ROOT).replace(" ", "");
        if (!AWB.matcher(awb).matches()) {
            throw new BusinessRuleException("The airway number can only have letters, digits and '-' (4 to 30).");
        }
        if (shipments.existsByCompanyIdAndShipmentNumber(companyId, awb)
                || shipments.existsByCompanyIdAndTrackingNumber(companyId, awb)) {
            throw new DuplicateResourceException("Airway number " + awb + " is already booked.");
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
        s.setShipmentNumber(awb);
        s.setBookingDate(date);
        s.setBookingBranchId(branchId);
        s.setIntlDirection(c.direction().name());
        s.setIntlBillType(c.billType().name());
        s.setShipmentType(c.product() == Product.DOCUMENT ? ShipmentType.DOCUMENT : ShipmentType.NON_DOCUMENT);
        s.setIntlCourierId(courier.getId());
        s.setIntlCourierName(courier.getName());
        s.setIntlForwarder(courier.getForwarder());
        s.setForwarderNumber(optional(c.forwardNo(), "the forward number", 60));
        s.setRemarks(optional(c.description(), "the description", 500));
        s.setBusinessCustomerId(c.customerId());

        s.setSenderName(required(c.consignerName(), "the consigner name", 150));
        s.setSenderContact(phone(required(c.consignerContact(), "the consigner contact", 20), "consigner"));
        s.setSenderAddress(required(c.consignerAddress(), "the consigner address", 500));
        String pin = optional(c.consignerPincode(), "the pincode", 10);
        if (pin != null && !PINCODE.matcher(pin).matches()) {
            throw new BusinessRuleException("The consigner pincode has 6 digits.");
        }
        s.setPickupPincode(pin == null ? NO_PINCODE : pin);
        s.setSenderState(optional(c.consignerState(), "the state", 100));
        s.setFromCity(optional(c.consignerCity(), "the city", 100));
        String kycNumber = optional(c.kycNumber(), "the KYC number", 40);
        if (c.kycType() != null && kycNumber == null) {
            throw new BusinessRuleException("Enter the " + c.kycType().name() + " number.");
        }
        if (c.kycType() == null && kycNumber != null) {
            throw new BusinessRuleException("Choose the KYC type.");
        }
        s.setKycType(c.kycType() == null ? null : c.kycType().name());
        s.setKycNumber(kycNumber == null ? null : kycNumber.toUpperCase(Locale.ROOT));

        s.setReceiverName(required(c.consigneeName(), "the consignee name", 150));
        s.setReceiverCompany(optional(c.consigneeCompany(), "the consignee company", 150));
        s.setReceiverAddress(required(c.consigneeAddress(), "the consignee address", 500));
        String consigneeCity = optional(c.consigneeCity(), "the consignee city", 100);
        String zip = optional(c.consigneeZipcode(), "the zip code", 20);
        s.setReceiverZipcode(zip);
        String country = required(c.countryCode(), "the destination country", 3).toUpperCase(Locale.ROOT);
        if (!country.matches("[A-Z]{2,3}")) {
            throw new BusinessRuleException("Choose the destination country.");
        }
        String countryName = required(c.countryName(), "the destination country", 100);
        s.setDestinationCountryCode(country);
        s.setDestinationCountryName(countryName);
        s.setToCity(consigneeCity == null ? countryName : consigneeCity + ", " + countryName);
        // A domestic shipment's delivery pincode: the zip code (cut to the column), else the country code.
        s.setDeliveryPincode(zip == null ? country : zip.length() > 10 ? zip.substring(0, 10) : zip);
        String consigneeContact = optional(c.consigneeContact(), "the consignee contact", 25);
        if (consigneeContact != null) {
            phone(consigneeContact, "consignee");
            if (consigneeContact.length() > 20) {
                throw new BusinessRuleException("The consignee contact can be at most 20 characters.");
            }
        }
        // A shipment needs a receiver contact: the consigner's when the consignee has none.
        s.setReceiverContact(consigneeContact == null ? s.getSenderContact() : consigneeContact);
        String email = optional(c.consigneeEmail(), "the consignee email", 150);
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("Enter a valid consignee email.");
        }
        s.setReceiverEmail(email);

        List<Box> boxes = packageLines(c.packages());
        BigDecimal actual = boxes.stream().map(Box::actualWeight).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal chargeable = boxes.stream().map(Box::chargeableWeight).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (actual.compareTo(MAX_WEIGHT) > 0 || chargeable.compareTo(MAX_WEIGHT) > 0) {
            throw new BusinessRuleException("The total weight is too large.");
        }
        s.setNumberOfPackages(boxes.stream().mapToInt(Box::boxes).sum());
        s.setActualWeight(actual);
        s.setVolumetricWeight(BigDecimal.ZERO);
        s.setChargeableWeight(chargeable);

        ShipmentCharge charge = charges(c.charges(), courier.getFuelSurchargePercent());
        // A shipment needs a declared value: the bill's grand total.
        s.setDeclaredValue(charge.getNetAmount());
        s.setIntlPayBy(c.payBy().name());
        s.setIntlRefNo(optional(c.refNo(), "the reference number", 60));

        String itemName = s.getRemarks() == null ? null : s.getRemarks().length() > 150 ? s.getRemarks().substring(0, 150) : s.getRemarks();
        List<ShipmentItem> rows = boxes.stream().map(b -> ShipmentItem.builder()
                .itemName(itemName == null ? "Box row " + b.lineNo() : itemName)
                .quantity(b.boxes()).weight(b.actualWeight())
                .lengthCm(b.lengthCm()).widthCm(b.widthCm()).heightCm(b.heightCm())
                .build()).toList();
        Shipment saved = shipmentService.createInternational(s, charge, new ArrayList<>(rows), c.billType() == BillType.CREDIT,
                "International " + c.direction().name().toLowerCase(Locale.ROOT) + " booked with " + courier.getName());
        return new Booked(saved, charge, boxes);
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
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toUpperCase(Locale.ROOT) + "%";
        List<Shipment> found = shipments.searchInternational(companyId, branch, start, end, like);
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
        return new Booked(s, charge, boxes);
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

    private static String phone(String v, String who) {
        if (!PHONE.matcher(v).matches()) {
            throw new BusinessRuleException("Enter a valid " + who + " contact number.");
        }
        return v;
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
