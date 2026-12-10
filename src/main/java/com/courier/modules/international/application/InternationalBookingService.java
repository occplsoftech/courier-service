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
import com.courier.modules.international.domain.IntlEnums.Status;
import com.courier.modules.international.domain.IntlShipment;
import com.courier.modules.international.domain.IntlShipmentPackage;
import com.courier.modules.international.domain.IntlShipmentPackageRepository;
import com.courier.modules.international.domain.IntlShipmentRepository;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * International export / import booking (V249), as the old software's international form. The courier's airway
 * number is the shipment number. Charges and GST are typed by hand; the server adds them up again so a total can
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
    private static final Pattern AWB = Pattern.compile("[A-Z0-9-]{4,40}");
    private static final Pattern PHONE = Pattern.compile("\\+?[0-9][0-9 -]{5,22}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final Pattern PINCODE = Pattern.compile("[0-9]{6}");

    private final IntlCourierRepository couriers;
    private final IntlShipmentRepository shipments;
    private final IntlShipmentPackageRepository packages;
    private final CustomerRepository customers;
    private final FinanceBranchScope scope;
    private final Clock clock;

    @Autowired
    public InternationalBookingService(IntlCourierRepository couriers, IntlShipmentRepository shipments,
                                       IntlShipmentPackageRepository packages, CustomerRepository customers,
                                       FinanceBranchScope scope) {
        this(couriers, shipments, packages, customers, scope, Clock.systemUTC());
    }

    InternationalBookingService(IntlCourierRepository couriers, IntlShipmentRepository shipments,
                                IntlShipmentPackageRepository packages, CustomerRepository customers,
                                FinanceBranchScope scope, Clock clock) {
        this.couriers = couriers;
        this.shipments = shipments;
        this.packages = packages;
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

    public record Booked(IntlShipment shipment, List<IntlShipmentPackage> packages) {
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
            throw new BusinessRuleException("The airway number can only have letters, digits and '-' (4 to 40).");
        }
        if (shipments.awbTaken(companyId, awb)) {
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

        IntlShipment s = new IntlShipment();
        s.setBranchId(branchId);
        s.setBookingDate(date);
        s.setDirection(c.direction());
        s.setBillType(c.billType());
        s.setProduct(c.product());
        s.setCourierId(courier.getId());
        s.setCourierName(courier.getName());
        s.setForwarder(courier.getForwarder());
        s.setAwbNo(awb);
        s.setForwardNo(optional(c.forwardNo(), "the forward number", 60));
        s.setDescription(optional(c.description(), "the description", 500));
        s.setCustomerId(c.customerId());

        s.setConsignerName(required(c.consignerName(), "the consigner name", 150));
        s.setConsignerContact(phone(required(c.consignerContact(), "the consigner contact", 20), "consigner"));
        s.setConsignerAddress(required(c.consignerAddress(), "the consigner address", 500));
        String pin = optional(c.consignerPincode(), "the pincode", 10);
        if (pin != null && !PINCODE.matcher(pin).matches()) {
            throw new BusinessRuleException("The consigner pincode has 6 digits.");
        }
        s.setConsignerPincode(pin);
        s.setConsignerState(optional(c.consignerState(), "the state", 100));
        s.setConsignerCity(optional(c.consignerCity(), "the city", 100));
        String kycNumber = optional(c.kycNumber(), "the KYC number", 40);
        if (c.kycType() != null && kycNumber == null) {
            throw new BusinessRuleException("Enter the " + c.kycType().name() + " number.");
        }
        if (c.kycType() == null && kycNumber != null) {
            throw new BusinessRuleException("Choose the KYC type.");
        }
        s.setKycType(c.kycType());
        s.setKycNumber(kycNumber == null ? null : kycNumber.toUpperCase(Locale.ROOT));

        s.setConsigneeName(required(c.consigneeName(), "the consignee name", 150));
        s.setConsigneeCompany(optional(c.consigneeCompany(), "the consignee company", 150));
        s.setConsigneeAddress(required(c.consigneeAddress(), "the consignee address", 500));
        s.setConsigneeCity(optional(c.consigneeCity(), "the consignee city", 100));
        s.setConsigneeZipcode(optional(c.consigneeZipcode(), "the zip code", 20));
        String country = required(c.countryCode(), "the destination country", 3).toUpperCase(Locale.ROOT);
        if (!country.matches("[A-Z]{2,3}")) {
            throw new BusinessRuleException("Choose the destination country.");
        }
        s.setCountryCode(country);
        s.setCountryName(required(c.countryName(), "the destination country", 100));
        String consigneeContact = optional(c.consigneeContact(), "the consignee contact", 25);
        s.setConsigneeContact(consigneeContact == null ? null : phone(consigneeContact, "consignee"));
        String email = optional(c.consigneeEmail(), "the consignee email", 150);
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("Enter a valid consignee email.");
        }
        s.setConsigneeEmail(email);

        List<IntlShipmentPackage> lines = packageLines(c.packages());
        s.setTotalBoxes(lines.stream().mapToInt(IntlShipmentPackage::getBoxes).sum());
        s.setActualWeight(lines.stream().map(IntlShipmentPackage::getActualWeight).reduce(BigDecimal.ZERO, BigDecimal::add));
        s.setChargeableWeight(lines.stream().map(IntlShipmentPackage::getChargeableWeight).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (s.getActualWeight().compareTo(MAX_WEIGHT) > 0 || s.getChargeableWeight().compareTo(MAX_WEIGHT) > 0) {
            throw new BusinessRuleException("The total weight is too large.");
        }

        applyCharges(s, c.charges(), courier.getFuelSurchargePercent());
        s.setPayBy(c.payBy());
        s.setRefNo(optional(c.refNo(), "the reference number", 60));
        s.setStatus(Status.BOOKED);

        IntlShipment saved = shipments.save(s);
        for (IntlShipmentPackage p : lines) {
            p.setIntlShipmentId(saved.getId());
        }
        return new Booked(saved, packages.saveAll(lines));
    }

    static List<IntlShipmentPackage> packageLines(List<PackageLine> input) {
        if (input == null || input.isEmpty()) {
            throw new BusinessRuleException("Add at least one box row.");
        }
        if (input.size() > 100) {
            throw new BusinessRuleException("At most 100 box rows.");
        }
        List<IntlShipmentPackage> out = new ArrayList<>();
        int n = 0;
        for (PackageLine l : input) {
            n++;
            if (l == null || l.boxes() == null || l.boxes() < 1 || l.boxes() > 9999) {
                throw new BusinessRuleException("Row " + n + ": enter the number of boxes (1 or more).");
            }
            if (l.weightPerBox() == null || l.weightPerBox().signum() <= 0 || l.weightPerBox().compareTo(MAX_WEIGHT) > 0) {
                throw new BusinessRuleException("Row " + n + ": enter the weight per box in kg.");
            }
            BigDecimal boxes = BigDecimal.valueOf(l.boxes());
            BigDecimal actual = l.weightPerBox().multiply(boxes).setScale(3, RoundingMode.HALF_UP);
            BigDecimal len = dimension(l.lengthCm(), n, "length");
            BigDecimal wid = dimension(l.widthCm(), n, "width");
            BigDecimal hei = dimension(l.heightCm(), n, "height");
            int given = (len == null ? 0 : 1) + (wid == null ? 0 : 1) + (hei == null ? 0 : 1);
            if (given != 0 && given != 3) {
                throw new BusinessRuleException("Row " + n + ": enter all of length, width and height, or none.");
            }
            BigDecimal chargeable = actual;
            if (given == 3) {
                BigDecimal volumetric = len.multiply(wid).multiply(hei).multiply(boxes)
                        .divide(VOLUMETRIC_DIVISOR, 3, RoundingMode.HALF_UP);
                chargeable = chargeable.max(volumetric);
            }
            if (l.chargeableWeight() != null) {
                if (l.chargeableWeight().signum() < 0 || l.chargeableWeight().compareTo(MAX_WEIGHT) > 0) {
                    throw new BusinessRuleException("Row " + n + ": the chargeable weight is not valid.");
                }
                // A courier may bill more than the actual / volumetric weight (e.g. rounded up): keep the larger.
                chargeable = chargeable.max(l.chargeableWeight().setScale(3, RoundingMode.HALF_UP));
            }
            out.add(IntlShipmentPackage.builder().lineNo(n).boxes(l.boxes())
                    .weightPerBox(l.weightPerBox().setScale(3, RoundingMode.HALF_UP)).actualWeight(actual)
                    .lengthCm(len).widthCm(wid).heightCm(hei).chargeableWeight(chargeable).build());
        }
        return out;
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

    static void applyCharges(IntlShipment s, Charges c, BigDecimal fuelPercent) {
        if (c == null) {
            throw new BusinessRuleException("Enter the charges.");
        }
        s.setFreightCharge(money(c.freight(), "freight"));
        s.setDestinationCharge(money(c.destination(), "destination charge"));
        s.setEssCharge(money(c.ess(), "ESS"));
        s.setTransportCharge(money(c.transport(), "transport charge"));
        s.setClearanceCharge(money(c.clearance(), "clearance charge"));
        s.setOtherCharge(money(c.other(), "other charge"));
        BigDecimal total = s.getFreightCharge().add(s.getDestinationCharge()).add(s.getEssCharge())
                .add(s.getTransportCharge()).add(s.getClearanceCharge()).add(s.getOtherCharge());
        if (total.signum() <= 0) {
            throw new BusinessRuleException("Enter the freight or another charge.");
        }
        BigDecimal pct = fuelPercent == null ? BigDecimal.ZERO : fuelPercent.setScale(2, RoundingMode.HALF_UP);
        BigDecimal fuel = total.multiply(pct).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        BigDecimal sub = total.add(fuel);
        s.setTotalCharge(total);
        s.setFuelPercent(pct);
        s.setFuelAmount(fuel);
        s.setSubTotal(sub);
        s.setCgstAmount(money(c.cgst(), "CGST"));
        s.setSgstAmount(money(c.sgst(), "SGST"));
        s.setIgstAmount(money(c.igst(), "IGST"));
        BigDecimal grand = sub.add(s.getCgstAmount()).add(s.getSgstAmount()).add(s.getIgstAmount());
        if (grand.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessRuleException("The grand total is too large.");
        }
        s.setGrandTotal(grand);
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
    public List<IntlShipment> search(UUID branchId, LocalDate from, LocalDate to, String q) {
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
        return shipments.search(companyId, branch, start, end, like);
    }

    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public Booked get(UUID id) {
        IntlShipment s = loadVisible(id);
        return new Booked(s, packages.findByShipment(s.getId()));
    }

    @Transactional
    @PreAuthorize(WRITERS)
    public IntlShipment cancel(UUID id, String reason) {
        IntlShipment s = loadVisible(id);
        if (s.isCancelled()) {
            throw new BusinessRuleException("This booking is already cancelled.");
        }
        String why = required(reason, "the reason for cancelling", 255);
        s.setStatus(Status.CANCELLED);
        s.setCancelledAt(Instant.now(clock));
        s.setCancelledBy(scope.caller().userId());
        s.setCancelReason(why);
        return shipments.save(s);
    }

    private IntlShipment loadVisible(UUID id) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        IntlShipment s = shipments.findWithinCompany(companyId, id)
                .orElseThrow(() -> new ResourceNotFoundException("International shipment", id));
        if (!scope.companyWide(caller)) {
            UUID own = scope.ownBranch(caller.userId(), companyId).orElse(null);
            if (!s.getBranchId().equals(own)) {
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
