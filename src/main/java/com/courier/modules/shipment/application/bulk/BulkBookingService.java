package com.courier.modules.shipment.application.bulk;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataEntity;
import com.courier.modules.master.domain.MasterDataSpecifications;
import com.courier.modules.master.domain.MasterStatus;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.bulk.BulkBookingSheet.SheetRow;
import com.courier.modules.shipment.application.command.CounterPayment;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.courier.modules.shipment.application.bulk.BulkBookingSheet.*;

/**
 * OCCPL bulk booking (owner, 2026-11-30): many counter bookings from one Excel sheet, in OCCPL Operation. A row with a
 * Customer Code is a credit booking billed to that business customer at their rates (like Credit Shipment); a row without
 * one is a cash booking (like Domestic (CASH) Shipment). Each row is booked through the very same {@link ShipmentService#create}
 * a single booking uses, so every rule (rates, ODA, FOV, fuel, Charges Master, COD, wallet, AWB) is the same.
 * <p>Check: every row is booked inside a transaction that is always rolled back, so it is checked and priced exactly as it
 * would book, and nothing is kept (no number used, no wallet moved: the money moves only after a commit). Book: each picked
 * row is checked again and booked in its own transaction; a row that fails does not stop the others.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BulkBookingService {

    private static final String WRITERS = "hasAuthority('SHIPMENT_CREATE')";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY_FIRST = DateTimeFormatter.ofPattern("d-M-uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter YEAR_FIRST = DateTimeFormatter.ofPattern("uuuu-M-d").withResolverStyle(ResolverStyle.STRICT);

    private final ShipmentService shipmentService;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final BranchService branchService;
    private final ServiceTypeRepository serviceTypes;
    private final PaymentModeRepository paymentModes;
    /** Blanks credit (To Be Billed) amounts for users below company admin; absent in plain unit tests. */
    private com.courier.modules.shipment.application.CreditAmountPolicy creditAmounts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCreditAmounts(com.courier.modules.shipment.application.CreditAmountPolicy creditAmounts) {
        this.creditAmounts = creditAmounts;
    }
    private final PackageTypeRepository packageTypes;
    private final EntityManager em;
    private final BookingChargeService bookingCharges;
    private final PlatformTransactionManager txManager;

    /** A checked row: ok with its price, or the reason it cannot be booked. {@code fields}: the row as on the sheet. */
    public record RowCheck(int row, boolean ok, String error, String customerName, boolean credit, String awb,
                           String receiverName, String deliveryPincode, BigDecimal weightKg, String serviceType,
                           String paymentMode, BigDecimal total, Map<String, String> fields) {
    }

    public record Preview(List<RowCheck> rows, int okCount, int errorCount, BigDecimal okTotal, List<String> headings) {
    }

    public record RowInput(int row, Map<String, String> fields) {
    }

    public record Booked(int row, boolean booked, String message, UUID shipmentId, String shipmentNumber,
                         String trackingNumber, BigDecimal total) {
    }

    public byte[] template() {
        return BulkBookingSheet.template();
    }

    @PreAuthorize(WRITERS)
    public Preview preview(InputStream file, UUID branchId, UUID customerId) throws IOException {
        List<SheetRow> rows = BulkBookingSheet.read(file);
        Lookups l = lookups(branchId, customerId);
        Set<String> awbs = new HashSet<>();
        List<RowCheck> out = new ArrayList<>();
        for (SheetRow r : rows) {
            String dup = duplicateAwb(r.fields(), awbs);
            out.add(dup != null ? fail(r.row(), dup, r.fields(), l) : check(r.row(), r.fields(), l));
        }
        return summary(out);
    }

    @PreAuthorize(WRITERS)
    public RowCheck checkRow(UUID branchId, UUID customerId, int row, Map<String, String> fields) {
        return check(row, BulkBookingSheet.normalise(fields), lookups(branchId, customerId));
    }

    @PreAuthorize(WRITERS)
    public List<Booked> book(UUID branchId, UUID customerId, List<RowInput> rows) {
        if (rows == null || rows.isEmpty()) throw new BusinessRuleException("Pick at least one row to book.");
        if (rows.size() > MAX_ROWS) throw new BusinessRuleException("At most " + MAX_ROWS + " shipments at a time.");
        Lookups l = lookups(branchId, customerId);
        Set<String> awbs = new HashSet<>();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        List<Booked> out = new ArrayList<>();
        for (RowInput in : rows) {
            Map<String, String> f = BulkBookingSheet.normalise(in.fields());
            String dup = duplicateAwb(f, awbs);
            if (dup != null) {
                out.add(new Booked(in.row(), false, dup, null, null, null, null));
                continue;
            }
            Booked b;
            try {
                Built built = build(f, l);
                b = tx.execute(status -> {
                    try {
                        Shipment s = shipmentService.create(built.command(), new CounterPayment(null, null));
                        if (built.forwardingNumber() != null) {
                            s.setForwarderNumber(built.forwardingNumber());
                            s = shipmentRepository.save(s);
                        }
                        return new Booked(in.row(), true, "Booked", s.getId(), s.getShipmentNumber(), s.getTrackingNumber(),
                                netAmount(s));
                    } catch (RuntimeException e) {
                        status.setRollbackOnly();
                        return new Booked(in.row(), false, message(e), null, null, null, null);
                    }
                });
            } catch (RuntimeException e) {
                b = new Booked(in.row(), false, message(e), null, null, null, null);
            }
            out.add(b);
        }
        log.info("Bulk booking at branch {}: {} of {} rows booked", branchId, out.stream().filter(Booked::booked).count(), out.size());
        return out;
    }

    // ------------------------------------------------------------------ checking

    private RowCheck check(int row, Map<String, String> f, Lookups l) {
        Built built;
        try {
            built = build(f, l);
        } catch (RuntimeException e) {
            return fail(row, message(e), f, l);
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);
        Object result = tx.execute(status -> {
            status.setRollbackOnly(); // a dry run: nothing is kept
            try {
                Shipment s = shipmentService.create(built.command(), new CounterPayment(null, null));
                return netAmount(s);
            } catch (RuntimeException e) {
                return message(e);
            }
        });
        if (result instanceof String err) return fail(row, err, f, l);
        return new RowCheck(row, true, null, built.customerName(), built.credit(), f.get(AWB), built.command().receiverName(),
                built.command().deliveryPincode(), built.command().actualWeight(), built.serviceName(), built.paymentName(),
                (BigDecimal) result, f);
    }

    private RowCheck fail(int row, String error, Map<String, String> f, Lookups l) {
        Customer c = l.chosen != null ? l.chosen
                : f.get(CUSTOMER_CODE) == null ? null : l.customers.get(norm(f.get(CUSTOMER_CODE)));
        return new RowCheck(row, false, error, c == null ? null : c.displayName(), l.chosen != null || f.get(CUSTOMER_CODE) != null, f.get(AWB),
                f.get(RECEIVER_NAME), f.get(DELIVERY_PINCODE), decimalOrNull(f.get(WEIGHT)), f.get(SERVICE), f.get(PAYMENT), null, f);
    }

    private BigDecimal netAmount(Shipment s) {
        if (creditAmounts != null && creditAmounts.hides(s.getPaymentModeId())) {
            return null; // a credit booking's amount stays with the company admin (CreditAmountPolicy)
        }
        return chargeRepository.findByShipmentIdWithinCompany(s.getId(), s.getCompanyId())
                .map(ShipmentCharge::getNetAmount).orElse(null);
    }

    private static Preview summary(List<RowCheck> rows) {
        int ok = (int) rows.stream().filter(RowCheck::ok).count();
        BigDecimal total = rows.stream().filter(RowCheck::ok).map(RowCheck::total)
                .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Preview(rows, ok, rows.size() - ok, total, BulkBookingSheet.HEADINGS);
    }

    private static String duplicateAwb(Map<String, String> f, Set<String> seen) {
        String awb = f.get(AWB);
        if (awb == null) return null;
        return seen.add(awb.trim().toUpperCase(Locale.ROOT)) ? null : "Shipment No " + awb + " is used on another row of this sheet.";
    }

    private static String message(RuntimeException e) {
        if (e instanceof org.springframework.security.access.AccessDeniedException) return "You cannot book this shipment.";
        String m = e.getMessage();
        if (e instanceof BusinessRuleException || e instanceof com.courier.shared.exception.ResourceNotFoundException) {
            return m == null ? "This row cannot be booked." : m;
        }
        if (e instanceof jakarta.validation.ConstraintViolationException cv && !cv.getConstraintViolations().isEmpty()) {
            return cv.getConstraintViolations().iterator().next().getMessage();
        }
        log.warn("Bulk booking row failed", e);
        return m == null || m.length() > 200 ? "This row cannot be booked: check its values." : m;
    }

    // ------------------------------------------------------------------ building the booking

    private record Built(CreateShipmentCommand command, boolean credit, String customerName, String serviceName,
                         String paymentName, String forwardingNumber) {
    }

    private Built build(Map<String, String> f, Lookups l) {
        Customer customer = null;
        if (l.chosen != null) {
            // The customer picked on screen: every row is billed to them; a different code on a row is a mistake.
            customer = l.chosen;
            if (f.get(CUSTOMER_CODE) != null && !norm(f.get(CUSTOMER_CODE)).equals(norm(customer.getCustomerCode()))) {
                throw new BusinessRuleException("This upload is for %s (%s), but the row's Customer Code is %s: clear it or upload it separately."
                        .formatted(customer.displayName(), customer.getCustomerCode(), f.get(CUSTOMER_CODE)));
            }
        } else if (f.get(CUSTOMER_CODE) != null) {
            customer = l.customers.get(norm(f.get(CUSTOMER_CODE)));
            if (customer == null) {
                throw new BusinessRuleException("No active business customer with code " + f.get(CUSTOMER_CODE) + ".");
            }
        }
        boolean credit = customer != null;
        Branch branch = f.get(BRANCH) == null ? l.branch : rowBranch(f.get(BRANCH), l);
        LocalDate bookingDate = bookingDate(f.get(BOOKING_DATE), LocalDate.now(INDIA));
        String forwardingNumber = f.get(FORWARDING_NO) == null ? null : f.get(FORWARDING_NO).replaceAll("\\s+", "");
        if (forwardingNumber != null && forwardingNumber.length() > 60) {
            throw new BusinessRuleException("The Forwarding Number can be at most 60 characters.");
        }

        ServiceType service = pick(l.services, f.get(SERVICE), "Service Type", null);
        PaymentMode payment = pick(l.payments, f.get(PAYMENT), "Payment Mode",
                credit ? l.payments.stream().filter(PaymentMode::isRequiresCreditAccount).findFirst().orElse(null)
                        : l.payments.stream().filter(p -> p.isCollectAtBooking() && !p.isCashOnDelivery()).findFirst().orElse(null));
        if (!credit && payment.isRequiresCreditAccount()) {
            throw new BusinessRuleException(payment.getName() + " needs a business customer: fill the Customer Code.");
        }
        PackageType pkg = pick(l.packages, f.get(PACKAGE), "Package Type",
                l.packages.stream().filter(p -> norm(p.getName()).contains("non")).findFirst()
                        .orElse(l.packages.isEmpty() ? null : l.packages.get(0)));
        boolean document = norm(pkg.getCode()).equals("document") || norm(pkg.getName()).equals("document");

        String senderName = or(f.get(SENDER_NAME), credit ? customer.displayName() : null);
        String senderMobile = or(f.get(SENDER_MOBILE), credit ? customer.getMobile() : null);
        String senderAddress = or(f.get(SENDER_ADDRESS), credit ? customerAddress(customer) : null);
        String pickupPincode = or(f.get(PICKUP_PINCODE), or(credit ? customer.bookingFromPincode() : null, branch.getPostalCode()));
        require(senderName, SENDER_NAME);
        require(senderMobile, SENDER_MOBILE);
        require(senderAddress, SENDER_ADDRESS);
        require(pickupPincode, PICKUP_PINCODE);
        require(f.get(RECEIVER_NAME), RECEIVER_NAME);
        require(f.get(RECEIVER_MOBILE), RECEIVER_MOBILE);
        require(f.get(RECEIVER_ADDRESS), RECEIVER_ADDRESS);
        String deliveryPincode = pincode(f.get(DELIVERY_PINCODE), DELIVERY_PINCODE);
        pickupPincode = pincode(pickupPincode, PICKUP_PINCODE);
        senderMobile = mobile(senderMobile, SENDER_MOBILE);
        String receiverMobile = mobile(f.get(RECEIVER_MOBILE), RECEIVER_MOBILE);

        int pieces = f.get(PIECES) == null ? 1 : wholeNumber(f.get(PIECES), PIECES);
        BigDecimal weight = positive(f.get(WEIGHT), WEIGHT, true);
        BigDecimal length = positive(f.get(LENGTH), LENGTH, false);
        BigDecimal width = positive(f.get(WIDTH), WIDTH, false);
        BigDecimal height = positive(f.get(HEIGHT), HEIGHT, false);
        BigDecimal declared = positive(f.get(DECLARED), DECLARED, false);
        BigDecimal invoice = positive(f.get(INVOICE), INVOICE, false);
        BigDecimal codAmount = positive(f.get(COD_AMOUNT), COD_AMOUNT, false);
        if (payment.isCashOnDelivery() && codAmount == null) {
            throw new BusinessRuleException("Fill the COD Amount: what the rider collects from the receiver.");
        }
        if (!payment.isCashOnDelivery() && !payment.isRequiresCreditAccount() && codAmount != null) {
            throw new BusinessRuleException("COD Amount is only for a COD or a credit (To Be Billed) payment mode.");
        }
        com.courier.modules.shipment.domain.CollectionAmount.requireReasonable(codAmount, receiverMobile, senderMobile);
        String description = or(f.get(DESCRIPTION), document ? "Document" : "Parcel");
        List<ShipmentItemCommand> items = List.of(new ShipmentItemCommand(description, pieces, weight, length, width, height,
                declared, null, null));

        List<BookingChargeService.Picked> charges = new ArrayList<>();
        for (BookingChargeCode code : CHARGE_CODES) {
            String v = f.get(code.label());
            if (v == null || yesNo(v) == Boolean.FALSE) continue;
            if (credit && (code == BookingChargeCode.REVERSE_PICKUP || code == BookingChargeCode.REVERSE_PACKING)
                    && !bookingCharges.isReversePickup(false, service.getId())) {
                throw new BusinessRuleException(code.label() + " is only for a reverse pickup: use the Reverse Pick Up service, "
                        + "or book it as a Reverse Shipment.");
            }
            if (yesNo(v) == Boolean.TRUE) {
                charges.add(new BookingChargeService.Picked(code, null));
            } else {
                BigDecimal amount = decimalOrNull(v);
                if (amount == null || amount.signum() < 0) {
                    throw new BusinessRuleException(code.label() + ": write Y, N or an amount.");
                }
                if (amount.signum() > 0) charges.add(new BookingChargeService.Picked(code, amount));
            }
        }
        // COD charge on a row with an amount to collect, as the booking screen adds it: only when COD is active in the Charges Master.
        if (codAmount != null && bookingCharges.quote(credit ? customer.getId() : null, service.getId(), pkg.getId(), BigDecimal.ZERO,
                weight, pieces, codAmount, false, null).lines().stream().anyMatch(q -> q.code() == BookingChargeCode.COD)) {
            charges.add(new BookingChargeService.Picked(BookingChargeCode.COD, null));
        }
        Boolean fov = f.get(FOV) == null ? Boolean.FALSE : yesNo(f.get(FOV));
        if (fov == null) throw new BusinessRuleException("FOV (Y/N): write Y or N.");

        String remarks = String.join(" · ", java.util.stream.Stream.of(
                f.get(REFERENCE) == null ? null : "Ref: " + f.get(REFERENCE), f.get(REMARKS), "Bulk booking")
                .filter(java.util.Objects::nonNull).toList());

        CreateShipmentCommand cmd = new CreateShipmentCommand(
                branch.getId(), f.get(AWB), pickupPincode, deliveryPincode,
                senderName, senderAddress, senderMobile, f.get(RECEIVER_NAME), f.get(RECEIVER_ADDRESS), receiverMobile,
                service.getId(), pkg.getId(), payment.getId(), document ? ShipmentType.DOCUMENT : ShipmentType.NON_DOCUMENT,
                bookingDate, declared, pieces, remarks, null, null, null, items, weight, null, null, null,
                false, null, null, invoice, null, null, null, false, null, null, null, fov,
                com.courier.modules.shipment.domain.DeliveryType.DOOR, null, null, null,
                credit ? customer.getId() : null, codAmount, null, null, charges)
                .bookedVia(com.courier.modules.shipment.domain.BookedVia.BULK);
        return new Built(cmd, credit, credit ? customer.displayName() : null, service.getName(), payment.getName(),
                forwardingNumber);
    }

    /** The row's own booking branch; a branch user may name only a branch they can book from. */
    private Branch rowBranch(String value, Lookups l) {
        Branch b = findBranch(l.branches, value);
        if (b.getId().equals(l.branch.getId())) return l.branch;
        try {
            return branchService.getById(b.getId());
        } catch (ResourceNotFoundException e) {
            throw new BusinessRuleException("You can only book from your own branch: clear the Branch (" + value + ").");
        }
    }

    /** By code, else by name; two branches with the same name need the code. */
    static Branch findBranch(List<Branch> branches, String value) {
        String v = norm(value);
        for (Branch b : branches) if (norm(b.getBranchCode()).equals(v)) return b;
        List<Branch> named = branches.stream().filter(b -> norm(b.getBranchName()).equals(v)).toList();
        if (named.size() > 1) throw new BusinessRuleException("More than one branch is called " + value + ": write the branch code.");
        if (named.isEmpty()) throw new BusinessRuleException("Branch \"" + value + "\" is not an active booking branch.");
        return named.get(0);
    }

    /** DD-MM-YYYY (also with / or .) or YYYY-MM-DD; null when empty (today). */
    static LocalDate bookingDate(String value, LocalDate today) {
        if (value == null) return null;
        String v = value.trim().replace('/', '-').replace('.', '-');
        LocalDate d;
        try {
            d = LocalDate.parse(v, v.matches("[0-9]{4}-.*") ? YEAR_FIRST : DAY_FIRST);
        } catch (DateTimeParseException e) {
            throw new BusinessRuleException("Booking Date \"" + value + "\" is not a date: write it as DD-MM-YYYY.");
        }
        if (d.isAfter(today)) throw new BusinessRuleException("The Booking Date cannot be in the future.");
        return d;
    }

    private static String customerAddress(Customer c) {
        String a = java.util.stream.Stream.of(c.getBillingAddressLine1(), c.getBillingAddressLine2(), c.getBillingCity())
                .filter(s -> s != null && !s.isBlank()).map(String::trim).reduce((x, y) -> x + ", " + y).orElse(null);
        return a;
    }

    private static <E extends MasterDataEntity> E pick(List<E> list, String value, String column, E fallback) {
        if (value == null) {
            if (fallback == null) throw new BusinessRuleException("Fill the " + column + ".");
            return fallback;
        }
        String v = norm(value);
        for (E e : list) if (norm(e.getCode()).equals(v) || norm(e.getName()).equals(v)) return e;
        for (E e : list) if (norm(e.getName()).startsWith(v) || norm(e.getCode()).startsWith(v)) return e;
        throw new BusinessRuleException(column + " \"" + value + "\" is not in Masters.");
    }

    private static void require(String v, String column) {
        if (v == null || v.isBlank()) throw new BusinessRuleException("Fill the " + column + ".");
    }

    private static String pincode(String v, String column) {
        String p = v.replaceAll("\\s", "");
        if (!p.matches("[1-9][0-9]{5}")) throw new BusinessRuleException(column + " must be 6 digits.");
        return p;
    }

    private static String mobile(String v, String column) {
        String m = v.replaceAll("[\\s-]", "");
        if (m.startsWith("+91")) m = m.substring(3);
        if (m.length() == 11 && m.startsWith("0")) m = m.substring(1);
        if (!m.matches("[6-9][0-9]{9}")) throw new BusinessRuleException(column + " must be a 10-digit mobile number.");
        return m;
    }

    private static int wholeNumber(String v, String column) {
        BigDecimal d = decimalOrNull(v);
        if (d == null || d.signum() <= 0 || d.stripTrailingZeros().scale() > 0 || d.compareTo(BigDecimal.valueOf(999)) > 0) {
            throw new BusinessRuleException(column + " must be a whole number from 1 to 999.");
        }
        return d.intValue();
    }

    private static BigDecimal positive(String v, String column, boolean required) {
        if (v == null) {
            if (required) throw new BusinessRuleException("Fill the " + column + ".");
            return null;
        }
        BigDecimal d = decimalOrNull(v);
        if (d == null || d.signum() <= 0) throw new BusinessRuleException(column + " must be a number above 0.");
        return d;
    }

    static BigDecimal decimalOrNull(String v) {
        if (v == null) return null;
        try {
            return new BigDecimal(v.replace(",", "").replace("₹", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Y/Yes/True/1 → true, N/No/False/0 → false, anything else → null. */
    static Boolean yesNo(String v) {
        String s = v.trim().toLowerCase(Locale.ROOT);
        if (List.of("y", "yes", "true", "1").contains(s)) return Boolean.TRUE;
        if (List.of("n", "no", "false", "0").contains(s)) return Boolean.FALSE;
        return null;
    }

    private static String or(String a, String b) {
        return a != null && !a.isBlank() ? a.trim() : b;
    }

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    // ------------------------------------------------------------------ lookups

    private static final class Lookups {
        /** The branch picked on screen: used when a row names none. */
        Branch branch;
        List<Branch> branches;
        Map<String, Customer> customers;
        /** The business customer picked for the whole upload; null = cash, or each row's Customer Code. */
        Customer chosen;
        List<ServiceType> services;
        List<PaymentMode> payments;
        List<PackageType> packages;
    }

    private Lookups lookups(UUID branchId, UUID customerId) {
        if (branchId == null) throw new BusinessRuleException("Pick the booking branch.");
        UUID companyId = CompanyContext.requireCompanyId();
        Lookups l = new Lookups();
        l.branch = branchService.getById(branchId); // scoped to the caller's own branch for a branch user
        l.branches = em.createQuery("select b from Branch b where b.companyId = :c and b.status = :s and b.branchType <> :partner",
                        Branch.class).setParameter("c", companyId).setParameter("s", BranchStatus.ACTIVE)
                .setParameter("partner", BranchType.PICKUP_DELIVERY_PARTNER).getResultList();
        MasterDataCriteria mine = MasterDataCriteria.none().withCompanyId(companyId);
        l.services = active(serviceTypes.findAll(MasterDataSpecifications.matching(mine)));
        l.payments = active(paymentModes.findAll(MasterDataSpecifications.matching(mine)));
        l.packages = active(packageTypes.findAll(MasterDataSpecifications.matching(mine)));
        l.customers = new HashMap<>();
        em.createQuery("select c from Customer c where c.companyId = :c and c.customerType = :t and c.status = :s", Customer.class)
                .setParameter("c", companyId).setParameter("t", CustomerType.BUSINESS).setParameter("s", CustomerStatus.ACTIVE)
                .getResultList().forEach(c -> {
                    if (c.getCustomerCode() != null) l.customers.put(norm(c.getCustomerCode()), c);
                    if (c.getId().equals(customerId)) l.chosen = c;
                });
        if (customerId != null && l.chosen == null) {
            throw new BusinessRuleException("The business customer picked is not an active business customer.");
        }
        return l;
    }

    private static <E extends MasterDataEntity> List<E> active(List<E> list) {
        return list.stream().filter(e -> e.getStatus() == MasterStatus.ACTIVE)
                .sorted(java.util.Comparator.comparing(e -> e.getDisplayOrder() == null ? 0 : e.getDisplayOrder())).toList();
    }
}
