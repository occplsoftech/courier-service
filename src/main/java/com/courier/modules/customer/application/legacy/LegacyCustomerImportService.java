package com.courier.modules.customer.application.legacy;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.charge.application.BookingChargeService.CodSlab;
import com.courier.modules.charge.application.BookingChargeService.RateInput;
import com.courier.modules.charge.application.BookingChargeService.Settings;
import com.courier.modules.charge.application.BookingChargeServiceImpl;
import com.courier.modules.charge.domain.BookingChargeCalc;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.legacy.LegacyCustomerSheets.ChargeRow;
import com.courier.modules.customer.application.legacy.LegacyCustomerSheets.Charges;
import com.courier.modules.customer.application.legacy.LegacyCustomerSheets.CodSlabRow;
import com.courier.modules.customer.application.legacy.LegacyCustomerSheets.CustomerRow;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Import old business customers (owner, 2026-11-29): the old software's customer master, and its Fuel Master charges.
 * <ul>
 *   <li>Customers become business customers, credit, billed monthly. The old code (OCCPL0190) is kept as the customer
 *       code and the old name exactly as the company name (the old-shipment import links shipments to customers by
 *       name). One already here (same code, else same GST and name, else same name) is updated: only its empty fields
 *       are filled, its code and name are kept.</li>
 *   <li>GST optional; PAN taken from the GST. A phone that is missing or a placeholder (9999999999) is left out; one
 *       already used by another customer goes to the alternate mobile. An e-mail column holding a login ID is not kept.
 *       The Password column is never read; no portal logins are made.</li>
 *   <li>"Wallet Customer" rows are the branches' cash accounts: skipped (they come with the branch import).</li>
 *   <li>Fuel Master: per customer and mode ("All Mode" = All Modes, else the service type of that name; "BY AIR" = Air and
 *       "Cargo" = Surface Cargo; or the one the admin picks), the row valid today (else the latest): fuel %, FOV, CFT and COD slabs into the customer's
 *       automatic settings; docket, pickup, delivery, handling, insurance, reverse pickup, appointment, To-Pay and a
 *       fixed COD into their charge overrides.</li>
 *   <li>Running it again changes nothing twice: customers are matched again, settings and overrides replaced.</li>
 *   <li>The Fuel Master alone (no customer master): each row goes to the business customer already here of that name
 *       (or code), or to the one the admin picks (owner, 2026-12-09).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LegacyCustomerImportService {

    private static final String COMPANY_ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern GST = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    public enum Action { CREATE, UPDATE, UNCHANGED, SKIPPED, ERROR }

    public record CustomerLine(int row, String code, String name, Action action, String message, List<String> warnings) {
    }

    public record ChargeLine(int row, String customer, String mode, Action action, String message) {
    }

    public record NameCount(String name, int rows) {
    }

    public record Option(String id, String code, String name) {
    }

    public record Report(boolean applied, int customers, int create, int update, int unchanged, int skipped, int errors,
                         int warnings, int chargeRows, int chargesApplied, int chargesSkipped,
                         List<NameCount> unmatchedChargeCustomers, List<NameCount> unmatchedModes,
                         List<Option> serviceTypes, List<CustomerLine> customerLines, List<ChargeLine> chargeLines,
                         List<Option> businessCustomers) {
    }

    /** The admin's picks: an old charges customer name → a customer code, an old mode → a service type id. */
    public record Choices(Map<String, String> customers, Map<String, UUID> modes) {
        public static final Choices NONE = new Choices(Map.of(), Map.of());
    }

    private final EntityManager em;
    private final CustomerService customerService;
    private final CustomerRepository customerRepository;
    private final ServiceTypeRepository serviceTypes;
    private final BookingChargeService charges;

    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN)
    public Report preview(InputStream customers, InputStream chargesFile, Choices choices) throws IOException {
        return report(plan(customers, chargesFile, choices), false);
    }

    @Transactional
    @PreAuthorize(COMPANY_ADMIN)
    public Report apply(InputStream customers, InputStream chargesFile, Choices choices) throws IOException {
        Ctx ctx = plan(customers, chargesFile, choices);
        for (CPlan p : ctx.customers) {
            if (p.action == Action.CREATE) {
                p.customerId = customerService.create(p.command()).getId();
            } else if (p.action == Action.UPDATE) {
                fill(p);
            }
        }
        for (CPlan p : ctx.customers) {
            if (p.parentName == null || p.customerId == null) {
                continue;
            }
            UUID parent = ctx.idByName(p.parentName);
            if (parent != null && !parent.equals(p.customerId)) {
                // parent_customer_id is insert-only on the entity (set by the portal at registration): fill an empty one here.
                em.flush();
                em.createNativeQuery("update customers set parent_customer_id = :parent where id = :id and company_id = :company"
                                + " and parent_customer_id is null")
                        .setParameter("parent", bytes(parent)).setParameter("id", bytes(p.customerId))
                        .setParameter("company", bytes(ctx.companyId)).executeUpdate();
            }
        }
        for (GPlan g : ctx.charges) {
            if (g.action != Action.CREATE) {
                continue;
            }
            UUID customerId = g.customer.customerId;
            if (g.settings != null) {
                charges.saveCustomerSettings(customerId, g.serviceTypeId, null, g.settings);
            }
            for (Map.Entry<BookingChargeCode, RateInput> e : g.overrides.entrySet()) {
                charges.saveCustomerRate(customerId, g.serviceTypeId, null, e.getKey(), e.getValue());
            }
        }
        Report r = report(ctx, true);
        log.info("Old customer import in company {}: {} added, {} updated, {} unchanged, {} skipped, {} errors; {} charge rows",
                ctx.companyId, r.create(), r.update(), r.unchanged(), r.skipped(), r.errors(), r.chargesApplied());
        return r;
    }

    // ------------------------------------------------------------------------------------------------ planning

    /** One customer row, worked out. */
    static final class CPlan {
        final CustomerRow r;
        Action action;
        String message;
        final List<String> warnings = new ArrayList<>();
        UUID customerId;
        Customer existing;
        String code;
        String name;
        String mobile;
        String alternateMobile;
        String email;
        String gst;
        String pan;
        String address;
        String city;
        String state;
        String pincode;
        String parentName;

        CPlan(CustomerRow r) {
            this.r = r;
        }

        /** A business customer already here, for charges rows whose customer is not in the customer sheet. */
        static CPlan existing(Customer c) {
            CPlan p = new CPlan(null);
            p.existing = c;
            p.customerId = c.getId();
            p.code = c.getCustomerCode();
            p.name = c.displayName();
            p.action = Action.UNCHANGED;
            return p;
        }

        CreateCustomerCommand command() {
            String[] parts = splitName(name);
            return new CreateCustomerCommand(code, CustomerType.BUSINESS, name, parts[0], null, parts[1], mobile,
                    alternateMobile, email, gst, pan, null, null, null, null, null, CustomerPaymentMode.CREDIT,
                    BillingFrequency.MONTHLY, address, null, city, state, pincode);
        }
    }

    /** One customer + mode of the charges sheet, worked out. */
    static final class GPlan {
        final ChargeRow r;
        final String customerName;
        final String mode;
        Action action;
        String message;
        CPlan customer;
        UUID serviceTypeId;
        Settings settings;
        final Map<BookingChargeCode, RateInput> overrides = new LinkedHashMap<>();

        GPlan(ChargeRow r) {
            this.r = r;
            this.customerName = r.get("customer_id");
            this.mode = r.get("mode_id") == null ? "All Mode" : r.get("mode_id");
        }
    }

    final class Ctx {
        UUID companyId;
        final List<CPlan> customers = new ArrayList<>();
        final List<GPlan> charges = new ArrayList<>();
        final Map<String, CPlan> planByName = new HashMap<>();
        final Map<String, CPlan> planByCode = new HashMap<>();
        final Map<String, Integer> unmatchedCustomers = new LinkedHashMap<>();
        final Map<String, Integer> unmatchedModes = new LinkedHashMap<>();
        List<ServiceType> types = List.of();
        /** Business customers already here (id, code, name), to pick for an unmatched Fuel Master name. */
        List<Option> businessCustomers = List.of();

        UUID idByName(String name) {
            CPlan p = planByName.get(norm(name));
            return p == null ? null : p.customerId;
        }
    }

    private Ctx plan(InputStream customersFile, InputStream chargesFile, Choices choices) throws IOException {
        Ctx ctx = new Ctx();
        ctx.companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        Choices pick = choices == null ? Choices.NONE : choices;
        if (customersFile == null && chargesFile == null) {
            throw new BusinessRuleException("Choose the customer master, the Fuel Master, or both.");
        }
        List<CustomerRow> rows = customersFile == null ? List.of() : LegacyCustomerSheets.customers(customersFile);
        Charges chargeSheet = chargesFile == null ? Charges.NONE : LegacyCustomerSheets.charges(chargesFile);
        ctx.types = serviceTypes.findAll().stream()
                .filter(t -> ctx.companyId.equals(t.getCompanyId()) && t.isActive())
                .sorted(Comparator.comparing(ServiceType::getCode)).toList();

        List<Customer> existing = em.createQuery("select c from Customer c where c.companyId = :c", Customer.class)
                .setParameter("c", ctx.companyId).getResultList();
        Map<String, Customer> byCode = new HashMap<>();
        Map<String, Customer> byGstName = new HashMap<>();
        Map<String, Customer> byName = new HashMap<>();
        Set<String> mobiles = new HashSet<>();
        for (Customer c : existing) {
            byCode.put(c.getCustomerCode(), c);
            if (c.getMobile() != null) {
                mobiles.add(c.getMobile());
            }
            if (c.getCustomerType() == CustomerType.BUSINESS) {
                byName.putIfAbsent(norm(c.displayName()), c);
                if (c.getGstNumber() != null) {
                    byGstName.putIfAbsent(c.getGstNumber() + "|" + norm(c.displayName()), c);
                }
            }
        }

        Map<String, Integer> codeRow = new HashMap<>();
        for (CustomerRow r : rows) {
            CPlan p = new CPlan(r);
            ctx.customers.add(p);
            planCustomer(p, ctx, byCode, byGstName, byName, mobiles, codeRow);
        }
        for (CPlan p : ctx.customers) {
            if (p.parentName != null && ctx.planByName.get(norm(p.parentName)) == null) {
                p.warnings.add("Parent \"" + p.parentName + "\" is not in the sheet: not linked.");
                p.parentName = null;
            }
        }
        // Charges rows whose customer is not in the customer sheet (or with no customer sheet at all) go to the business
        // customer already here of that name or code; the sheet's own customers win.
        for (Customer c : existing) {
            if (c.getCustomerType() == CustomerType.BUSINESS) {
                CPlan p = CPlan.existing(c);
                ctx.planByName.putIfAbsent(norm(c.displayName()), p);
                ctx.planByCode.putIfAbsent(c.getCustomerCode(), p);
            }
        }
        ctx.businessCustomers = existing.stream().filter(c -> c.getCustomerType() == CustomerType.BUSINESS)
                .map(c -> new Option(c.getId() == null ? null : c.getId().toString(), c.getCustomerCode(), c.displayName()))
                .sorted(Comparator.comparing(Option::name, String.CASE_INSENSITIVE_ORDER)).toList();
        planCharges(ctx, chargeSheet, pick);
        return ctx;
    }

    private void planCustomer(CPlan p, Ctx ctx, Map<String, Customer> byCode, Map<String, Customer> byGstName,
                              Map<String, Customer> byName, Set<String> mobiles, Map<String, Integer> codeRow) {
        CustomerRow r = p.r;
        p.code = Customer.normaliseCode(r.code());
        p.name = r.name() == null ? null : cut(r.name().replaceAll("\\s+", " ").trim(), 150);
        if (r.type() != null && r.type().toLowerCase(Locale.ROOT).contains("wallet")) {
            skip(p, "Branch cash account (Wallet Customer): comes with the branch import.");
            return;
        }
        if (p.code == null || p.name == null) {
            error(p, p.code == null ? "No customer code (C.Code)." : "No customer name.");
            return;
        }
        if (codeRow.containsKey(p.code)) {
            skip(p, "Same code as row " + codeRow.get(p.code) + ": imported once.");
            return;
        }
        codeRow.put(p.code, r.row());

        p.gst = upper(r.gst());
        if (p.gst != null && !GST.matcher(p.gst).matches()) {
            p.warnings.add("GST \"" + r.gst() + "\" is not a valid GSTIN: left out.");
            p.gst = null;
        }
        if (p.gst == null) {
            p.warnings.add("No GST number.");
        } else {
            p.pan = p.gst.substring(2, 12);
        }
        String email = r.email() == null ? null : r.email().trim().toLowerCase(Locale.ROOT);
        if (email != null && EMAIL.matcher(email).matches() && email.length() <= 255) {
            p.email = email;
        } else if (email != null) {
            p.warnings.add("E-mail column holds \"" + r.email() + "\" (a login ID?): not kept.");
        }
        p.address = cut(clean(r.address()), 255);
        p.city = cut(clean(r.city()), 100);
        p.state = cut(clean(r.state()), 100);
        String pin = r.pincode() == null ? null : r.pincode().replaceAll("\\D", "");
        p.pincode = pin != null && pin.length() == 6 ? pin : null;
        if (r.pincode() != null && p.pincode == null) {
            p.warnings.add("Pincode \"" + r.pincode() + "\" is not 6 digits: left out.");
        }
        if (r.parent() != null && !r.parent().isBlank()) {
            p.parentName = r.parent().trim();
        }
        if (r.oldCompany() != null && !r.oldCompany().toLowerCase(Locale.ROOT).contains("logistics")) {
            p.warnings.add("Old company: " + r.oldCompany() + ".");
        }

        Customer match = byCode.get(p.code);
        if (match != null && match.getCustomerType() != CustomerType.BUSINESS) {
            error(p, "Code " + p.code + " belongs to a non-business customer here.");
            return;
        }
        if (match == null && p.gst != null) {
            match = byGstName.get(p.gst + "|" + norm(p.name));
        }
        if (match == null) {
            match = byName.get(norm(p.name));
        }

        String phone = mobile(r.phone());
        if (r.phone() != null && phone == null) {
            p.warnings.add("Phone \"" + r.phone() + "\" is missing or a placeholder: left out.");
        }
        if (match != null) {
            p.existing = match;
            p.customerId = match.getId();
            p.code = match.getCustomerCode();
            p.name = match.displayName();
            boolean changes = blank(match.getGstNumber()) && p.gst != null
                    || blank(match.getEmail()) && p.email != null
                    || blank(match.getBillingAddressLine1()) && p.address != null
                    || blank(match.getBillingCity()) && p.city != null
                    || blank(match.getBillingState()) && p.state != null
                    || blank(match.getBillingPincode()) && p.pincode != null
                    || blank(match.getMobile()) && phone != null && !mobiles.contains(phone);
            if (blank(match.getMobile()) && phone != null && !mobiles.contains(phone)) {
                p.mobile = phone;
                mobiles.add(phone);
            }
            p.action = changes ? Action.UPDATE : Action.UNCHANGED;
            p.message = (changes ? "Already here as " : "Already here, nothing to fill: ") + match.getCustomerCode()
                    + (changes ? ": empty fields filled." : ".");
        } else {
            if (phone != null && mobiles.contains(phone)) {
                p.alternateMobile = phone;
                p.warnings.add("Phone " + phone + " is used by another customer: kept as the alternate mobile.");
            } else if (phone != null) {
                p.mobile = phone;
                mobiles.add(phone);
            }
            p.action = Action.CREATE;
            p.message = "New business customer.";
        }
        ctx.planByName.putIfAbsent(norm(r.name()), p);
        ctx.planByName.putIfAbsent(norm(p.name), p);
        ctx.planByCode.put(p.code, p);
    }

    private void fill(CPlan p) {
        Customer c = p.existing;
        if (blank(c.getGstNumber()) && p.gst != null) {
            c.setGstNumber(p.gst);
            if (blank(c.getPanNumber())) {
                c.setPanNumber(p.pan);
            }
        }
        if (blank(c.getEmail()) && p.email != null) c.setEmail(p.email);
        if (blank(c.getBillingAddressLine1()) && p.address != null) c.setBillingAddressLine1(p.address);
        if (blank(c.getBillingCity()) && p.city != null) c.setBillingCity(p.city);
        if (blank(c.getBillingState()) && p.state != null) c.setBillingState(p.state);
        if (blank(c.getBillingPincode()) && p.pincode != null) c.setBillingPincode(p.pincode);
        if (blank(c.getMobile()) && p.mobile != null) c.setMobile(p.mobile);
        c.applyInvariants();
        customerRepository.save(c);
    }

    private void planCharges(Ctx ctx, Charges sheet, Choices pick) {
        Map<Integer, List<CodSlabRow>> slabsByRecord = new HashMap<>();
        sheet.codSlabs().forEach(s -> slabsByRecord.computeIfAbsent(s.record(), k -> new ArrayList<>()).add(s));
        Map<String, String> customerPicks = new HashMap<>();
        pick.customers().forEach((k, v) -> { if (k != null && v != null) customerPicks.put(norm(k), Customer.normaliseCode(v)); });
        Map<String, UUID> modePicks = new HashMap<>();
        pick.modes().forEach((k, v) -> { if (k != null && v != null) modePicks.put(norm(k), v); });
        LocalDate today = LocalDate.now(INDIA);

        Map<String, List<GPlan>> groups = new LinkedHashMap<>();
        for (ChargeRow r : sheet.rows()) {
            GPlan g = new GPlan(r);
            ctx.charges.add(g);
            String pickedCode = customerPicks.get(norm(g.customerName));
            CPlan c = pickedCode != null ? ctx.planByCode.get(pickedCode) : ctx.planByName.get(norm(g.customerName));
            if (c == null && pickedCode == null) {
                c = ctx.planByCode.get(Customer.normaliseCode(g.customerName));
            }
            if (c == null || c.action == Action.SKIPPED || c.action == Action.ERROR) {
                ctx.unmatchedCustomers.merge(g.customerName, 1, Integer::sum);
                g.action = Action.SKIPPED;
                g.message = c == null ? "No business customer of this name: pick one." : "Its customer is not imported.";
                continue;
            }
            g.customer = c;
            if (!norm(g.mode).equals("allmode") && !norm(g.mode).equals("allmodes")) {
                UUID chosen = modePicks.get(norm(g.mode));
                ServiceType t = chosen != null
                        ? ctx.types.stream().filter(x -> x.getId().equals(chosen)).findFirst().orElse(null)
                        : serviceType(ctx.types, g.mode);
                if (t == null) {
                    ctx.unmatchedModes.merge(g.mode, 1, Integer::sum);
                    g.action = Action.SKIPPED;
                    g.message = "No service type \"" + g.mode + "\": pick one.";
                    continue;
                }
                g.serviceTypeId = t.getId();
            }
            groups.computeIfAbsent(c.code + "|" + g.serviceTypeId, k -> new ArrayList<>()).add(g);
        }
        for (List<GPlan> group : groups.values()) {
            GPlan chosen = group.stream().filter(g -> valid(g, today)).max(Comparator.comparing(g -> date(g.r.get("fuel_from"))))
                    .orElseGet(() -> group.stream().max(Comparator.comparing(g -> date(g.r.get("fuel_from")))).orElseThrow());
            for (GPlan g : group) {
                if (g != chosen) {
                    g.action = Action.SKIPPED;
                    g.message = "Row " + chosen.r.row() + " is the one valid today for this customer and mode.";
                }
            }
            buildCharges(chosen, slabsByRecord.getOrDefault(chosen.r.record(), List.of()));
        }
    }

    /** Settings and overrides from one Fuel Master row. */
    private static void buildCharges(GPlan g, List<CodSlabRow> slabRows) {
        List<String> notes = new ArrayList<>();
        BigDecimal fuel = positive(g.r.get("fuel_price"));
        String fuelOn = "freight".equalsIgnoreCase(g.r.get("fc_type")) ? "FREIGHT" : "TOTAL";
        BigDecimal fovBelow = positive(g.r.get("fov_below"));
        BigDecimal fovAbove = positive(g.r.get("fov_above"));
        BigDecimal fovBase = positive(g.r.get("fov_base"));
        BigDecimal fovMin = positive(g.r.get("fov_min"));
        Fov fov = fov(fovBelow, fovAbove, fovBase, notes);
        BigDecimal fovPct = fov.percent();
        fovAbove = fov.above();
        fovBase = fov.limit();
        Integer cftSurface = cft(g.r.get("cft"), notes, "CFT");
        Integer cftAir = cft(g.r.get("air_cft"), notes, "Air CFT");
        List<CodSlab> slabs = new ArrayList<>();
        for (CodSlabRow s : slabRows) {
            BigDecimal from = num(s.from());
            BigDecimal to = num(s.to());
            BigDecimal pct = num(s.percent());
            if (from != null && to != null && pct != null) {
                slabs.add(new CodSlab(from, to, pct));
            }
        }
        Settings s = new Settings(fuel, fuel == null ? null : fuelOn, fovPct, fovPct == null ? null : fovBase,
                fovPct == null ? null : fovAbove, fovPct == null ? null : fovMin, cftSurface, cftAir,
                slabs.isEmpty() ? null : slabs, null);
        try {
            s = BookingChargeServiceImpl.check(s);
        } catch (BusinessRuleException e) {
            notes.add("COD slabs: " + e.getMessage() + " left out");
            s = new Settings(s.fuelPercent(), s.fuelOn(), s.fovPercent(), s.fovValueLimit(), s.fovPercentAbove(), s.fovMin(),
                    s.cftSurface(), s.cftAir(), null, null);
        }
        boolean anySetting = s.fuelPercent() != null || s.fovPercent() != null || s.cftSurface() != null
                || s.cftAir() != null || s.codSlabs() != null;
        g.settings = anySetting ? s : null;

        fixed(g, BookingChargeCode.AWB, g.r.get("docket_charge"));
        // The export's column labels are shifted ("ODA Charge [pickup_charges]"): the bracketed field name is the truth.
        fixed(g, BookingChargeCode.PICKUP, g.r.get("pickup_charges"));
        fixed(g, BookingChargeCode.DELIVERY, g.r.get("delivery_charge"));
        fixed(g, BookingChargeCode.HANDLING, g.r.get("handling_charges"));
        fixed(g, BookingChargeCode.INSURANCE, g.r.get("insurance_charges"));
        fixed(g, BookingChargeCode.REVERSE_PICKUP, g.r.get("reverse_pickup_ch"));
        fixed(g, BookingChargeCode.TO_PAY, g.r.get("to_pay_charges"));
        BigDecimal apptMin = positive(g.r.get("appointment_min"));
        BigDecimal apptKg = positive(g.r.get("appointment_perkg"));
        if (apptKg != null) {
            g.overrides.put(BookingChargeCode.APPOINTMENT, new RateInput(BookingChargeCalc.PER_KG, apptKg, apptMin, true));
        } else if (apptMin != null) {
            g.overrides.put(BookingChargeCode.APPOINTMENT, new RateInput(BookingChargeCalc.FIXED, apptMin, null, true));
        }
        BigDecimal codFixed = positive(g.r.get("cod"));
        if (codFixed != null) {
            // A fixed COD charge: 0% of the COD amount with this as the minimum (slabs, when set, still apply above it).
            g.overrides.put(BookingChargeCode.COD, new RateInput(BookingChargeCalc.PERCENT_OF_COD, BigDecimal.ZERO, codFixed, true));
        }
        if (g.settings == null && g.overrides.isEmpty()) {
            g.action = Action.UNCHANGED;
            g.message = "Nothing set on this row (all zero)." + (notes.isEmpty() ? "" : " (" + String.join("; ", notes) + ")");
            return;
        }
        g.action = Action.CREATE;
        List<String> parts = new ArrayList<>();
        if (s.fuelPercent() != null) parts.add("fuel " + s.fuelPercent().stripTrailingZeros().toPlainString() + "% on " + s.fuelOn().toLowerCase(Locale.ROOT));
        if (s.fovPercent() != null) parts.add("FOV " + plain(s.fovPercent()) + "%"
                + (s.fovValueLimit() == null ? "" : " up to ₹" + plain(s.fovValueLimit())
                + (s.fovPercentAbove() == null ? "" : ", " + plain(s.fovPercentAbove()) + "% above"))
                + (s.fovMin() == null ? "" : ", min ₹" + plain(s.fovMin())));
        if (s.cftSurface() != null || s.cftAir() != null) parts.add("CFT " + s.cftSurface() + "/" + s.cftAir());
        if (s.codSlabs() != null) parts.add(s.codSlabs().size() + " COD slabs");
        g.overrides.forEach((k, v) -> parts.add(k.label() + " " + (v.calc() == BookingChargeCalc.PERCENT_OF_COD
                ? "min ₹" + v.minAmount().stripTrailingZeros().toPlainString() : "₹" + v.value().stripTrailingZeros().toPlainString())));
        g.message = String.join(" · ", parts) + (notes.isEmpty() ? "" : " (" + String.join("; ", notes) + ")");
    }

    /** The FOV rule read from the old columns: % up to the limit, % above it. */
    record Fov(BigDecimal percent, BigDecimal limit, BigDecimal above) {
    }

    /**
     * The old Fuel Master's FOV columns: "Fov Below" % (value up to the base), "Fov Above" % (value above it), "Fov Base"
     * (the amount). Rows typed into the wrong columns are read for what they plainly mean:
     * <ul>
     *   <li>no "below" %, an "above" % and a base: no FOV up to the base, the "above" % on the value above it;</li>
     *   <li>a % in the base column (below 1) and no % in the % columns (empty, or amounts): that % on the whole value.</li>
     * </ul>
     */
    static Fov fov(BigDecimal below, BigDecimal above, BigDecimal base, List<String> notes) {
        boolean belowPct = below != null && below.compareTo(HUNDRED) <= 0;
        boolean abovePct = above != null && above.compareTo(HUNDRED) <= 0;
        if (below != null && !belowPct || above != null && !abovePct) {
            notes.add("FOV % columns hold " + plain(below) + " / " + plain(above) + " (amounts, not %): ignored");
            below = belowPct ? below : null;
            above = abovePct ? above : null;
        }
        if (base != null && base.compareTo(BigDecimal.ONE) < 0) {
            if (below == null && above == null) {
                notes.add("FOV " + plain(base) + "% read from the Fov Base column");
                return new Fov(base, null, null);
            }
            notes.add("FOV base " + plain(base) + " is not an amount: no value limit");
            base = null;
        }
        if (below == null && above == null) {
            return new Fov(null, null, null);
        }
        if (below == null && base != null) {
            return new Fov(BigDecimal.ZERO, base, above);
        }
        BigDecimal pct = below != null ? below : above;
        return new Fov(pct, base, above == null || above.compareTo(pct) == 0 ? null : above);
    }

    private static String plain(BigDecimal v) {
        return v == null ? "-" : v.stripTrailingZeros().toPlainString();
    }

    private static void fixed(GPlan g, BookingChargeCode code, String text) {
        BigDecimal v = positive(text);
        if (v != null) {
            g.overrides.put(code, new RateInput(BookingChargeCalc.FIXED, v, null, true));
        }
    }

    private static Integer cft(String text, List<String> notes, String what) {
        BigDecimal v = positive(text);
        if (v == null) {
            return null;
        }
        if (v.compareTo(new BigDecimal("500")) < 0 || v.compareTo(new BigDecimal("100000")) > 0) {
            notes.add(what + " " + text + " is not a cm divisor: left out");
            return null;
        }
        return v.intValue();
    }

    private static boolean valid(GPlan g, LocalDate today) {
        LocalDate from = date(g.r.get("fuel_from"));
        LocalDate to = date(g.r.get("fuel_to"));
        return !from.isAfter(today) && (to == null || to.equals(LocalDate.MIN) || !to.isBefore(today));
    }

    private static LocalDate date(String s) {
        if (s == null) {
            return LocalDate.MIN;
        }
        try {
            return LocalDate.parse(s.trim().substring(0, Math.min(10, s.trim().length())));
        } catch (DateTimeParseException e) {
            return LocalDate.MIN;
        }
    }

    // ------------------------------------------------------------------------------------------------ report

    private Report report(Ctx ctx, boolean applied) {
        List<CustomerLine> lines = ctx.customers.stream().map(p -> new CustomerLine(p.r.row(), p.code, p.name == null ? p.r.name() : p.name,
                p.action, p.message, List.copyOf(p.warnings))).toList();
        List<ChargeLine> chargeLines = ctx.charges.stream().map(g -> new ChargeLine(g.r.row(), g.customerName, g.mode, g.action,
                g.message)).toList();
        int create = count(lines, Action.CREATE);
        int update = count(lines, Action.UPDATE);
        int unchanged = count(lines, Action.UNCHANGED);
        int skipped = count(lines, Action.SKIPPED);
        int errors = count(lines, Action.ERROR);
        int warnings = lines.stream().mapToInt(l -> l.warnings().size()).sum();
        int applyCharges = (int) chargeLines.stream().filter(l -> l.action() == Action.CREATE).count();
        int skipCharges = (int) chargeLines.stream().filter(l -> l.action() == Action.SKIPPED).count();
        return new Report(applied, lines.size(), create, update, unchanged, skipped, errors, warnings, chargeLines.size(),
                applyCharges, skipCharges, names(ctx.unmatchedCustomers), names(ctx.unmatchedModes),
                ctx.types.stream().map(t -> new Option(t.getId().toString(), t.getCode(), t.getName())).toList(),
                lines, chargeLines, ctx.businessCustomers);
    }

    private static int count(List<CustomerLine> lines, Action a) {
        return (int) lines.stream().filter(l -> l.action() == a).count();
    }

    private static List<NameCount> names(Map<String, Integer> m) {
        return m.entrySet().stream().map(e -> new NameCount(e.getKey(), e.getValue())).toList();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static byte[] bytes(UUID id) {
        return java.nio.ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static void skip(CPlan p, String m) {
        p.action = Action.SKIPPED;
        p.message = m;
    }

    private static void error(CPlan p, String m) {
        p.action = Action.ERROR;
        p.message = m;
    }

    /** A 10-digit Indian mobile/phone, or null for none or a placeholder (one digit repeated, 1234567890). */
    static String mobile(String text) {
        if (text == null) {
            return null;
        }
        String d = text.replaceAll("\\D", "");
        if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
        if (d.length() == 11 && d.startsWith("0")) d = d.substring(1);
        if (d.length() == 13 && d.startsWith("091")) d = d.substring(3);
        if (d.length() != 10 || d.chars().distinct().count() == 1 || d.equals("1234567890") || d.equals("9898989898")) {
            return null;
        }
        return d;
    }

    static String[] splitName(String name) {
        String n = name == null ? "Customer" : name.trim();
        int space = n.indexOf(' ');
        String first = space < 0 ? n : n.substring(0, space);
        String last = space < 0 ? "-" : n.substring(space + 1).trim();
        return new String[]{cut(first, 100), cut(last.isEmpty() ? "-" : last, 100)};
    }

    /** Old software mode names that are a different service type here (owner, 2026-12-10). */
    private static final Map<String, String> OLD_MODES = Map.of(
            "byair", "air",
            "cargo", "surfacecargo");

    /** The service type of this code or name, else the one the old mode name stands for. */
    private static ServiceType serviceType(List<ServiceType> types, String mode) {
        String m = norm(mode);
        for (String wanted : new String[]{m, OLD_MODES.get(m)}) {
            if (wanted == null) continue;
            for (ServiceType t : types) {
                if (norm(t.getCode()).equals(wanted) || norm(t.getName()).equals(wanted)) return t;
            }
        }
        return null;
    }

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.replaceAll("\\s+", " ").trim();
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static BigDecimal num(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal positive(String s) {
        BigDecimal v = num(s);
        return v == null || v.signum() <= 0 ? null : v;
    }
}
