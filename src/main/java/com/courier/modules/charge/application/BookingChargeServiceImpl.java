package com.courier.modules.charge.application;

import com.courier.modules.charge.domain.BookingChargeCalc;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.charge.domain.BookingChargeRate;
import com.courier.modules.charge.domain.BookingChargeRateRepository;
import com.courier.modules.charge.domain.CustomerBookingSetting;
import com.courier.modules.charge.domain.CustomerBookingSettingRepository;
import com.courier.modules.charge.domain.ShipmentBookingCharge;
import com.courier.modules.charge.domain.ShipmentBookingChargeRepository;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class BookingChargeServiceImpl implements BookingChargeService {

    private static final String ENTITY = "BookingCharge";
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String READ = "isAuthenticated()";
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_MIN_WEIGHT = new BigDecimal("10000");
    /** A typed amount above this is a typo, not a charge. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("100000");

    private final BookingChargeRateRepository rates;
    private final ShipmentBookingChargeRepository lines;
    private final CustomerBookingSettingRepository settings;
    private final CustomerPortalLookup customers;
    private final AuditService auditService;
    private final ObjectMapper json;

    public BookingChargeServiceImpl(BookingChargeRateRepository rates, ShipmentBookingChargeRepository lines,
                                    CustomerBookingSettingRepository settings, CustomerPortalLookup customers,
                                    AuditService auditService, ObjectMapper json) {
        this.rates = rates;
        this.lines = lines;
        this.settings = settings;
        this.customers = customers;
        this.auditService = auditService;
        this.json = json;
    }

    /** The charges of a reverse pickup: never on a customer's ordinary (forward) booking. */
    private static final Set<BookingChargeCode> REVERSE_ONLY = Set.of(BookingChargeCode.REVERSE_PICKUP, BookingChargeCode.REVERSE_PACKING);

    /** Tells the Reverse Pick Up service type. Absent in tests built by hand. */
    private com.courier.modules.master.domain.ServiceTypeRepository serviceTypes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setServiceTypes(com.courier.modules.master.domain.ServiceTypeRepository serviceTypes) {
        this.serviceTypes = serviceTypes;
    }

    /** Tells a document package type, which has no FOV. Absent in tests built by hand. */
    private com.courier.modules.master.domain.PackageTypeRepository packageTypes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPackageTypes(com.courier.modules.master.domain.PackageTypeRepository packageTypes) {
        this.packageTypes = packageTypes;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isReversePickup(boolean returnPickup, UUID serviceTypeId) {
        return returnPickup || serviceTypes != null && serviceTypeId != null
                && serviceTypes.findByIdWithinCompany(serviceTypeId, requireCompany())
                        .filter(t -> "RVSP".equalsIgnoreCase(t.getCode())
                                || t.getName() != null && t.getName().trim().toLowerCase().startsWith("reverse")).isPresent();
    }

    /** A company with no row for a charge (created after V192 / V195): off at 0, COD as before (2%, min ₹100). */
    static Rate defaultRate(BookingChargeCode code) {
        return code == BookingChargeCode.COD
                ? new Rate(code, code.label(), BookingChargeCalc.PERCENT_OF_COD, new BigDecimal("2"), new BigDecimal("100"), true)
                : new Rate(code, code.label(), BookingChargeCalc.FIXED, BigDecimal.ZERO, null, false);
    }

    private static Rate toRate(BookingChargeRate r) {
        return new Rate(r.getCode(), r.getCode().label(), r.getCalcMethod(), r.getValue(), r.getMinAmount(), r.isActive(),
                r.getValueLimit(), r.getPercentAbove());
    }

    // ---- company rates --------------------------------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<Rate> companyRates() {
        Map<BookingChargeCode, Rate> found = companyMap(requireCompany());
        return BookingChargeCode.clerkCodes().stream().map(found::get).toList();
    }

    private Map<BookingChargeCode, Rate> companyMap(UUID companyId) {
        Map<BookingChargeCode, Rate> map = new EnumMap<>(BookingChargeCode.class);
        for (BookingChargeCode c : BookingChargeCode.clerkCodes()) {
            map.put(c, defaultRate(c));
        }
        rates.findCompanyRates(companyId).forEach(r -> map.put(r.getCode(), toRate(r)));
        return map;
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public Rate saveCompanyRate(BookingChargeCode code, RateInput input) {
        requireClerk(code);
        UUID companyId = requireCompany();
        BookingChargeRate row = rates.findCompanyRates(companyId).stream().filter(r -> r.getCode() == code).findFirst()
                .orElseGet(() -> BookingChargeRate.of(null, code));
        apply(row, input);
        BookingChargeRate saved = rates.save(row);
        auditService.record(AuditAction.BOOKING_CHARGE_SAVED, ENTITY, saved.getId(), details(code, null, null, null, saved));
        return toRate(saved);
    }

    // ---- customer overrides -----------------------------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<CustomerRate> customerRates(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, customerId);
        Map<BookingChargeCode, Rate> company = companyMap(companyId);
        List<BookingChargeRate> rows = rates.findCustomerRates(companyId, customerId);
        Scope here = new Scope(serviceTypeId, packageTypeId);
        Map<BookingChargeCode, Rate> base = new EnumMap<>(company);
        here.widestFirst().stream().filter(s -> !s.equals(here)).forEach(s -> base.putAll(scope(rows, s)));
        Map<BookingChargeCode, Rate> own = scope(rows, here);
        return BookingChargeCode.clerkCodes().stream().map(c -> new CustomerRate(c, c.label(), base.get(c), own.get(c))).toList();
    }

    /** Where a customer's value is set: a service type (null = All Modes) and a package type (null = every one). */
    private record Scope(UUID serviceTypeId, UUID packageTypeId) {

        static Scope of(BookingChargeRate r) {
            return new Scope(r.getServiceTypeId(), r.getPackageTypeId());
        }

        static Scope of(CustomerBookingSetting s) {
            return new Scope(s.getServiceTypeId(), s.getPackageTypeId());
        }

        /** Every scope that applies to a booking of this service and package type; a later one wins over an earlier one. */
        Set<Scope> widestFirst() {
            Set<Scope> out = new LinkedHashSet<>();
            out.add(new Scope(null, null));
            out.add(new Scope(null, packageTypeId));
            out.add(new Scope(serviceTypeId, null));
            out.add(this);
            return out;
        }
    }

    private static Map<BookingChargeCode, Rate> scope(List<BookingChargeRate> rows, Scope scope) {
        Map<BookingChargeCode, Rate> map = new EnumMap<>(BookingChargeCode.class);
        rows.stream().filter(r -> scope.equals(Scope.of(r))).forEach(r -> map.put(r.getCode(), toRate(r)));
        return map;
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public Rate saveCustomerRate(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BookingChargeCode code, RateInput input) {
        requireClerk(code);
        UUID companyId = requireCompany();
        requireCustomer(companyId, customerId);
        BookingChargeRate row = rates.findCustomerRates(companyId, customerId).stream()
                .filter(r -> r.getCode() == code && new Scope(serviceTypeId, packageTypeId).equals(Scope.of(r)))
                .findFirst().orElseGet(() -> BookingChargeRate.of(customerId, serviceTypeId, packageTypeId, code));
        apply(row, input);
        BookingChargeRate saved = rates.save(row);
        auditService.record(AuditAction.BOOKING_CHARGE_OVERRIDE_SAVED, ENTITY, saved.getId(),
                details(code, customerId, serviceTypeId, packageTypeId, saved));
        return toRate(saved);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public void resetCustomerRate(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BookingChargeCode code) {
        UUID companyId = requireCompany();
        rates.findCustomerRates(companyId, customerId).stream()
                .filter(r -> r.getCode() == code && new Scope(serviceTypeId, packageTypeId).equals(Scope.of(r))).forEach(r -> {
                    r.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
                    rates.save(r);
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("code", code.name());
                    d.put("customerId", customerId.toString());
                    d.put("serviceTypeId", serviceTypeId == null ? "ALL" : serviceTypeId.toString());
                    d.put("packageTypeId", packageTypeId == null ? "ALL" : packageTypeId.toString());
                    auditService.record(AuditAction.BOOKING_CHARGE_OVERRIDE_RESET, ENTITY, r.getId(), d);
                });
    }

    // ---- customer settings (fuel, FOV, CFT, COD slabs) ---------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Settings customerSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, customerId);
        return row(companyId, customerId, serviceTypeId, packageTypeId).map(this::toSettings).orElse(Settings.NONE);
    }

    private Optional<CustomerBookingSetting> row(UUID companyId, UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        if (customerId == null) {
            return Optional.empty();
        }
        return settings.findForCustomer(companyId, customerId).stream()
                .filter(s -> new Scope(serviceTypeId, packageTypeId).equals(Scope.of(s))).findFirst();
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public Settings saveCustomerSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId, Settings in) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, customerId);
        Settings s = check(in == null ? Settings.NONE : in);
        CustomerBookingSetting row = row(companyId, customerId, serviceTypeId, packageTypeId)
                .orElseGet(() -> CustomerBookingSetting.of(customerId, serviceTypeId, packageTypeId));
        row.setFuelPercent(s.fuelPercent());
        row.setFuelOn(s.fuelPercent() == null ? null : s.fuelOn() == null ? "TOTAL" : s.fuelOn());
        row.setFovPercent(s.fovPercent());
        row.setFovValueLimit(s.fovValueLimit());
        row.setFovPercentAbove(s.fovPercentAbove());
        row.setFovMin(s.fovMin());
        row.setCftSurface(s.cftSurface());
        row.setCftAir(s.cftAir());
        row.setMinChargeableWeight(s.minChargeableWeight());
        row.setCodSlabs(s.codSlabs() == null || s.codSlabs().isEmpty() ? null : write(s.codSlabs()));
        CustomerBookingSetting saved = settings.save(row);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("customerId", customerId.toString());
        d.put("serviceTypeId", serviceTypeId == null ? "ALL" : serviceTypeId.toString());
        d.put("packageTypeId", packageTypeId == null ? "ALL" : packageTypeId.toString());
        d.put("settings", s.toString());
        auditService.record(AuditAction.BOOKING_CHARGE_SETTINGS_SAVED, ENTITY, saved.getId(), d);
        return toSettings(saved);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public void resetCustomerSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        UUID companyId = requireCompany();
        row(companyId, customerId, serviceTypeId, packageTypeId).ifPresent(r -> {
            r.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
            settings.save(r);
            auditService.record(AuditAction.BOOKING_CHARGE_SETTINGS_RESET, ENTITY, r.getId(),
                    Map.of("customerId", customerId.toString(), "serviceTypeId", serviceTypeId == null ? "ALL" : serviceTypeId.toString(),
                            "packageTypeId", packageTypeId == null ? "ALL" : packageTypeId.toString()));
        });
    }

    // ---- all customers in one table ------------------------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<ChargeRow> customerChargeRows() {
        UUID companyId = requireCompany();
        Map<UUID, List<BookingChargeRate>> ratesOf = rates.findAllCustomerRates(companyId).stream()
                .collect(Collectors.groupingBy(BookingChargeRate::getCustomerId));
        Map<UUID, List<CustomerBookingSetting>> settingsOf = settings.findAllOfCompany(companyId).stream()
                .collect(Collectors.groupingBy(CustomerBookingSetting::getCustomerId));
        List<ChargeRow> out = new ArrayList<>();
        for (Customer c : customers.activeBusinessCustomers(companyId)) {
            out.addAll(chargeRows(c, ratesOf.getOrDefault(c.getId(), List.of()), settingsOf.getOrDefault(c.getId(), List.of())));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<ChargeRow> customerChargeRows(UUID customerId) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, customerId);
        Customer c = customers.findActiveBusinessCustomer(companyId, customerId).orElseThrow();
        return chargeRows(c, rates.findCustomerRates(companyId, customerId), settings.findForCustomer(companyId, customerId));
    }

    private List<ChargeRow> chargeRows(Customer c, List<BookingChargeRate> own, List<CustomerBookingSetting> ownSettings) {
        Set<Scope> scopes = new LinkedHashSet<>();
        scopes.add(new Scope(null, null));   // All Modes first, even with nothing set
        ownSettings.forEach(s -> scopes.add(Scope.of(s)));
        own.forEach(r -> scopes.add(Scope.of(r)));
        return scopes.stream().map(scope -> chargeRow(c, scope, own, ownSettings)).toList();
    }

    private ChargeRow chargeRow(Customer c, Scope scope, List<BookingChargeRate> own, List<CustomerBookingSetting> ownSettings) {
        Settings s = ownSettings.stream().filter(x -> scope.equals(Scope.of(x))).findFirst()
                .map(this::toSettings).orElse(Settings.NONE);
        return new ChargeRow(c.getId(), c.getCustomerCode(), c.displayName(), scope.serviceTypeId(),
                scope.packageTypeId(), s, List.copyOf(scope(own, scope).values()));
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public ChargeRow saveCustomerChargeRow(UUID customerId, UUID serviceTypeId, UUID packageTypeId, ChargeRowInput input) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, customerId);
        if (input == null || (input.settings() == null && (input.charges() == null || input.charges().isEmpty()))) {
            throw new BusinessRuleException("Nothing to save.");
        }
        if (input.settings() != null) {
            Settings s = check(input.settings());
            if (Settings.NONE.equals(new Settings(s.fuelPercent(), null, s.fovPercent(), s.fovValueLimit(), s.fovPercentAbove(),
                    s.fovMin(), s.cftSurface(), s.cftAir(), s.codSlabs(), s.minChargeableWeight()))) {
                resetCustomerSettings(customerId, serviceTypeId, packageTypeId);
            } else {
                saveCustomerSettings(customerId, serviceTypeId, packageTypeId, s);
            }
        }
        if (input.charges() != null) {
            input.charges().forEach((code, rate) -> {
                if (rate == null) {
                    resetCustomerRate(customerId, serviceTypeId, packageTypeId, code);
                } else {
                    saveCustomerRate(customerId, serviceTypeId, packageTypeId, code, rate);
                }
            });
        }
        Customer c = customers.findActiveBusinessCustomer(companyId, customerId).orElseThrow();
        return chargeRow(c, new Scope(serviceTypeId, packageTypeId), rates.findCustomerRates(companyId, customerId),
                settings.findForCustomer(companyId, customerId));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public int customerChargeCount(UUID customerId) {
        UUID companyId = requireCompany();
        return rates.findCustomerRates(companyId, customerId).size() + settings.findForCustomer(companyId, customerId).size();
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public void copyCustomerCharges(UUID from, UUID to) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, from);
        requireCustomer(companyId, to);
        UUID actor = SecurityUtils.getCurrentUserId().orElse(null);
        List<BookingChargeRate> oldRates = rates.findCustomerRates(companyId, to);
        oldRates.forEach(r -> r.softDelete(actor));
        rates.saveAllAndFlush(oldRates);
        List<CustomerBookingSetting> oldSettings = settings.findForCustomer(companyId, to);
        oldSettings.forEach(s -> s.softDelete(actor));
        settings.saveAllAndFlush(oldSettings);
        rates.saveAllAndFlush(rates.findCustomerRates(companyId, from).stream().map(r -> {
            BookingChargeRate n = BookingChargeRate.of(to, r.getServiceTypeId(), r.getPackageTypeId(), r.getCode());
            n.set(r.getCalcMethod(), r.getValue(), r.getMinAmount(), r.getValueLimit(), r.getPercentAbove(), r.isActive());
            return n;
        }).toList());
        settings.saveAllAndFlush(settings.findForCustomer(companyId, from).stream().map(s -> {
            CustomerBookingSetting n = CustomerBookingSetting.of(to, s.getServiceTypeId(), s.getPackageTypeId());
            n.setFuelPercent(s.getFuelPercent());
            n.setFuelOn(s.getFuelOn());
            n.setFovPercent(s.getFovPercent());
            n.setFovValueLimit(s.getFovValueLimit());
            n.setFovPercentAbove(s.getFovPercentAbove());
            n.setFovMin(s.getFovMin());
            n.setCftSurface(s.getCftSurface());
            n.setCftAir(s.getCftAir());
            n.setMinChargeableWeight(s.getMinChargeableWeight());
            n.setCodSlabs(s.getCodSlabs());
            return n;
        }).toList());
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public int copyCustomerCharges(UUID from, java.util.Collection<UUID> to, boolean replace) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, from);
        java.util.Set<UUID> targets = to == null ? java.util.Set.of() : new java.util.LinkedHashSet<>(to);
        if (targets.isEmpty()) {
            throw new BusinessRuleException("Choose at least one customer to copy the charges to.");
        }
        if (targets.contains(from)) {
            throw new BusinessRuleException("Choose a different customer to copy the charges to.");
        }
        if (customerChargeCount(from) == 0) {
            throw new BusinessRuleException("This customer has no charges of their own to copy.");
        }
        List<String> taken = new ArrayList<>();
        for (UUID id : targets) {
            requireCustomer(companyId, id);
            if (!replace && customerChargeCount(id) > 0) {
                taken.add(customers.findActiveBusinessCustomer(companyId, id).orElseThrow().displayName());
            }
        }
        if (!taken.isEmpty()) {
            throw new BusinessRuleException("Already have their own charges: %s. Confirm to replace them."
                    .formatted(String.join(", ", taken)));
        }
        for (UUID id : targets) {
            copyCustomerCharges(from, id);
            auditService.record(AuditAction.CUSTOMER_CHARGES_COPIED, ENTITY, id,
                    Map.of("fromCustomerId", from.toString(), "customerId", id.toString()));
        }
        return targets.size();
    }

    @Override
    @Transactional(readOnly = true)
    public Settings effectiveSettings(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        if (customerId == null) {
            return Settings.NONE;
        }
        UUID companyId = requireCompany();
        List<CustomerBookingSetting> rows = settings.findForCustomer(companyId, customerId);
        Settings out = Settings.NONE;
        for (Scope scope : new Scope(serviceTypeId, packageTypeId).widestFirst()) {
            Settings own = rows.stream().filter(s -> scope.equals(Scope.of(s))).findFirst().map(this::toSettings).orElse(null);
            out = own == null ? out : over(own, out);
        }
        return isDocument(packageTypeId) ? withoutFov(out) : out;
    }

    /** Documents have no FOV (owner, 2026-12-31), whatever the customer's settings say. */
    private static Settings withoutFov(Settings s) {
        return new Settings(s.fuelPercent(), s.fuelOn(), null, null, null, null, s.cftSurface(), s.cftAir(), s.codSlabs(), s.minChargeableWeight());
    }

    private boolean isDocument(UUID packageTypeId) {
        return packageTypes != null && packageTypeId != null
                && packageTypes.findByIdWithinCompany(packageTypeId, requireCompany()).filter(p -> p.isDocumentType()).isPresent();
    }

    /** {@code own} where it sets a field, else {@code all}; fuel and FOV are each taken whole, not field by field. */
    private static Settings over(Settings own, Settings all) {
        boolean ownFuel = own.fuelPercent() != null;
        boolean ownFov = own.fovPercent() != null;
        return new Settings(
                ownFuel ? own.fuelPercent() : all.fuelPercent(), ownFuel ? own.fuelOn() : all.fuelOn(),
                ownFov ? own.fovPercent() : all.fovPercent(), ownFov ? own.fovValueLimit() : all.fovValueLimit(),
                ownFov ? own.fovPercentAbove() : all.fovPercentAbove(), ownFov ? own.fovMin() : all.fovMin(),
                own.cftSurface() != null ? own.cftSurface() : all.cftSurface(),
                own.cftAir() != null ? own.cftAir() : all.cftAir(),
                own.codSlabs() != null && !own.codSlabs().isEmpty() ? own.codSlabs() : all.codSlabs(),
                own.minChargeableWeight() != null ? own.minChargeableWeight() : all.minChargeableWeight());
    }

    private Settings toSettings(CustomerBookingSetting s) {
        return new Settings(s.getFuelPercent(), s.getFuelOn(), s.getFovPercent(), s.getFovValueLimit(), s.getFovPercentAbove(),
                s.getFovMin(), s.getCftSurface(), s.getCftAir(), read(s.getCodSlabs()), s.getMinChargeableWeight());
    }

    /** Refuses settings that cannot be applied; returns them with blank fields as null. */
    public static Settings check(Settings s) {
        percent("Fuel surcharge", s.fuelPercent());
        if (s.fuelOn() != null && !s.fuelOn().equals("FREIGHT") && !s.fuelOn().equals("TOTAL")) {
            throw new BusinessRuleException("Fuel surcharge is on FREIGHT or on TOTAL.");
        }
        percent("FOV", s.fovPercent());
        percent("FOV above the limit", s.fovPercentAbove());
        notNegative("FOV value limit", s.fovValueLimit());
        notNegative("FOV minimum", s.fovMin());
        if (s.fovPercent() == null && (s.fovPercentAbove() != null || s.fovValueLimit() != null || s.fovMin() != null)) {
            throw new BusinessRuleException("Set the FOV % first.");
        }
        for (Integer cft : new Integer[]{s.cftSurface(), s.cftAir()}) {
            if (cft != null && (cft <= 0 || cft > 100000)) {
                throw new BusinessRuleException("CFT is a divisor above 0 (e.g. 2700 surface, 5000 air).");
            }
        }
        if (s.minChargeableWeight() != null && (s.minChargeableWeight().signum() < 0
                || s.minChargeableWeight().compareTo(MAX_MIN_WEIGHT) > 0)) {
            throw new BusinessRuleException("The minimum chargeable weight must be between 0 and 10000 kg.");
        }
        List<CodSlab> slabs = s.codSlabs() == null ? List.of() : s.codSlabs().stream().filter(Objects::nonNull)
                .sorted(Comparator.comparing(CodSlab::from, Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
        BigDecimal lastTo = null;
        for (CodSlab slab : slabs) {
            if (slab.from() == null || slab.to() == null || slab.percent() == null || slab.from().signum() < 0
                    || slab.to().compareTo(slab.from()) <= 0) {
                throw new BusinessRuleException("Each COD slab needs From below To and a %.");
            }
            percent("COD slab", slab.percent());
            if (lastTo != null && slab.from().compareTo(lastTo) < 0) {
                throw new BusinessRuleException("COD slabs overlap: %s starts before %s.".formatted(
                        slab.from().toPlainString(), lastTo.toPlainString()));
            }
            lastTo = slab.to();
        }
        return new Settings(s.fuelPercent(), s.fuelOn(), s.fovPercent(), s.fovValueLimit(), s.fovPercentAbove(), s.fovMin(),
                s.cftSurface(), s.cftAir(), slabs.isEmpty() ? null : slabs, s.minChargeableWeight());
    }

    private static void percent(String what, BigDecimal v) {
        if (v != null && (v.signum() < 0 || v.compareTo(HUNDRED) > 0)) {
            throw new BusinessRuleException("%s must be between 0 and 100%%.".formatted(what));
        }
    }

    private static void notNegative(String what, BigDecimal v) {
        if (v != null && v.signum() < 0) {
            throw new BusinessRuleException("%s cannot be negative.".formatted(what));
        }
    }

    private String write(List<CodSlab> slabs) {
        try {
            return json.writeValueAsString(slabs);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<CodSlab> read(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return json.readValue(text, new TypeReference<List<CodSlab>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable COD slabs", e);
        }
    }

    // ---- a booking -------------------------------------------------------------------------------------------------

    /** The rate a booking uses: the customer's most specific override ({@link Scope#widestFirst}), else the company's. */
    private Map<BookingChargeCode, Rate> effectiveRates(UUID companyId, UUID customerId, UUID serviceTypeId, UUID packageTypeId,
                                                       Set<BookingChargeCode> customerOwned) {
        Map<BookingChargeCode, Rate> map = companyMap(companyId);
        if (customerId == null) {
            return map;
        }
        List<BookingChargeRate> rows = rates.findCustomerRates(companyId, customerId);
        for (Scope scope : new Scope(serviceTypeId, packageTypeId).widestFirst()) {
            Map<BookingChargeCode, Rate> own = scope(rows, scope);
            map.putAll(own);
            customerOwned.addAll(own.keySet());
        }
        return map;
    }

    /** A charge's amount; COD by the customer's COD slabs when they have them. */
    private static BigDecimal amount(Rate r, Settings s, BigDecimal freight, BigDecimal kg, int pieces, BigDecimal codAmount,
                                     BigDecimal shipmentValue) {
        if (r.calc() == BookingChargeCalc.PERCENT_OF_VALUE) {
            return BookingChargeRate.percentOfValue(r.value(), r.valueLimit(), r.percentAbove(), r.minAmount(), shipmentValue);
        }
        if (r.code() == BookingChargeCode.COD && s.codSlabs() != null && !s.codSlabs().isEmpty()) {
            if (codAmount == null || codAmount.signum() <= 0) {
                return BigDecimal.ZERO.setScale(2);
            }
            CodSlab slab = s.codSlabs().stream().filter(x -> codAmount.compareTo(x.from()) >= 0 && codAmount.compareTo(x.to()) <= 0)
                    .findFirst().orElse(s.codSlabs().get(s.codSlabs().size() - 1));
            return BookingChargeRate.amount(BookingChargeCalc.PERCENT_OF_COD, slab.percent(), r.minAmount(), freight, kg, pieces, codAmount);
        }
        return BookingChargeRate.amount(r.calc(), r.value(), r.minAmount(), freight, kg, pieces, codAmount);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Quote quote(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal freight, BigDecimal chargeableKg, int pieces,
                       BigDecimal codAmount, boolean returnPickup, BigDecimal shipmentValue) {
        UUID companyId = requireCompany();
        boolean reverse = isReversePickup(returnPickup, serviceTypeId);
        Set<BookingChargeCode> owned = new HashSet<>();
        Map<BookingChargeCode, Rate> effective = effectiveRates(companyId, customerId, serviceTypeId, packageTypeId, owned);
        Settings s = effectiveSettings(customerId, serviceTypeId, packageTypeId);
        List<QuoteLine> out = new ArrayList<>();
        for (BookingChargeCode c : BookingChargeCode.clerkCodes()) {
            Rate r = effective.get(c);
            if (!r.active() && !ALWAYS_OFFERED.contains(c)) {
                continue;
            }
            // A cash booking has no Reverse Shipment switch, so its clerk may still tick the pick up charge.
            if (!reverse && REVERSE_ONLY.contains(c) && (customerId != null || c == BookingChargeCode.REVERSE_PACKING)) {
                continue;
            }
            out.add(new QuoteLine(c, c.label(), r.calc(), r.value(), r.minAmount(),
                    r.active() ? amount(r, s, freight, chargeableKg, pieces, codAmount, shipmentValue) : BigDecimal.ZERO,
                    owned.contains(c) && r.active(), r.active(), r.valueLimit(), r.percentAbove()));
        }
        return new Quote(out, s);
    }

    @Override
    @Transactional(readOnly = true)
    public Resolved resolve(UUID customerId, UUID serviceTypeId, UUID packageTypeId, List<Picked> picked, BigDecimal freight,
                            BigDecimal chargeableKg, int pieces, BigDecimal codAmount, BigDecimal shipmentValue) {
        return resolveOnEdit(customerId, serviceTypeId, packageTypeId, picked, freight, chargeableKg, pieces, codAmount, List.of(), shipmentValue);
    }

    @Override
    @Transactional(readOnly = true)
    public Resolved resolveOnEdit(UUID customerId, UUID serviceTypeId, UUID packageTypeId, List<Picked> picked, BigDecimal freight,
                                  BigDecimal chargeableKg, int pieces, BigDecimal codAmount, List<Line> booked,
                                  BigDecimal shipmentValue) {
        UUID companyId = requireCompany();
        Map<BookingChargeCode, Rate> effective = effectiveRates(companyId, customerId, serviceTypeId, packageTypeId, new HashSet<>());
        Settings s = effectiveSettings(customerId, serviceTypeId, packageTypeId);
        Rate cod = effective.get(BookingChargeCode.COD);
        if (picked == null) {
            BigDecimal codCharge = cod.active() ? amount(cod, s, freight, chargeableKg, pieces, codAmount, shipmentValue) : BigDecimal.ZERO;
            return new Resolved(codCharge, BigDecimal.ZERO, List.of());
        }
        Set<BookingChargeCode> seen = new HashSet<>();
        Map<BookingChargeCode, Line> out = new LinkedHashMap<>();
        BigDecimal codCharge = BigDecimal.ZERO;
        BigDecimal others = BigDecimal.ZERO;
        for (Picked p : picked) {
            if (p == null || p.code() == null) {
                continue;
            }
            requireClerk(p.code());
            if (!seen.add(p.code())) {
                throw new BusinessRuleException("%s is added twice.".formatted(p.code().label()));
            }
            Rate r = effective.get(p.code());
            boolean typedOnly = !r.active() && booked.stream().noneMatch(l -> l.code() == p.code());
            if (typedOnly && !ALWAYS_OFFERED.contains(p.code())) {
                throw new BusinessRuleException("%s is not active in the Charges Master.".formatted(p.code().label()));
            }
            // Not set in the Charges Master: the clerk's typed amount is the charge (owner, 2026-12-19).
            if (typedOnly && p.amount() == null) {
                throw new BusinessRuleException("Type the amount for %s: it is not set in the Charges Master.".formatted(p.code().label()));
            }
            BigDecimal calculated = typedOnly ? p.amount().setScale(2, RoundingMode.HALF_UP)
                    : amount(r, s, freight, chargeableKg, pieces, codAmount, shipmentValue);
            if (p.code() == BookingChargeCode.COD) {
                if (codAmount == null || codAmount.signum() <= 0) {
                    throw new BusinessRuleException("The COD charge needs a Cash on Delivery booking with its COD amount.");
                }
                codCharge = calculated;
                out.put(p.code(), new Line(p.code(), p.code().label(), calculated));
                continue;
            }
            BigDecimal amount = p.amount() == null ? calculated : p.amount().setScale(2, RoundingMode.HALF_UP);
            if (amount.signum() < 0 || amount.compareTo(MAX_AMOUNT) > 0) {
                throw new BusinessRuleException("%s must be between 0 and %s.".formatted(p.code().label(), MAX_AMOUNT.toPlainString()));
            }
            if (amount.signum() == 0) {
                continue;
            }
            others = others.add(amount);
            out.put(p.code(), new Line(p.code(), p.code().label(), amount));
        }
        return new Resolved(codCharge, others, List.copyOf(out.values()));
    }

    /** The charges Cash / Credit Booking always offers (owner, 2026-12-19): one not set in the Charges Master is typed. */
    static final Set<BookingChargeCode> ALWAYS_OFFERED = Set.of(BookingChargeCode.HANDLING, BookingChargeCode.PICKUP,
            BookingChargeCode.DELIVERY, BookingChargeCode.AWB, BookingChargeCode.GREEN_TAX, BookingChargeCode.REVERSE_PICKUP,
            BookingChargeCode.REVERSE_PACKING,
            BookingChargeCode.COD, BookingChargeCode.OTHER);

    /**
     * Charges a credit booking never takes from the customer's rates on its own: each has its own rule. Appointment is
     * only for a booking the clerk ticks it on (the customer asked for an appointment delivery).
     */
    private static final Set<BookingChargeCode> NOT_AUTOMATIC = Set.of(BookingChargeCode.COD, BookingChargeCode.TO_PAY,
            BookingChargeCode.INSTALLATION, BookingChargeCode.APPOINTMENT);

    @Override
    @Transactional(readOnly = true)
    public List<Picked> withCustomerCharges(UUID customerId, UUID serviceTypeId, UUID packageTypeId, List<Picked> picked, BigDecimal codAmount,
                                            boolean returnPickup) {
        if (customerId == null) {
            return picked;
        }
        boolean reverse = isReversePickup(returnPickup, serviceTypeId);
        UUID companyId = requireCompany();
        Set<BookingChargeCode> owned = new HashSet<>();
        Map<BookingChargeCode, Rate> effective = effectiveRates(companyId, customerId, serviceTypeId, packageTypeId, owned);
        List<Picked> out = new ArrayList<>();
        if (picked != null) {
            picked.stream().filter(p -> reverse || p == null || !REVERSE_ONLY.contains(p.code())).forEach(out::add);
        } else if (codAmount != null && codAmount.signum() > 0 && effective.get(BookingChargeCode.COD).active()) {
            out.add(new Picked(BookingChargeCode.COD, null));
        }
        for (BookingChargeCode c : BookingChargeCode.clerkCodes()) {
            Rate r = effective.get(c);
            boolean already = out.stream().anyMatch(p -> p != null && p.code() == c);
            if (owned.contains(c) && r.active() && !NOT_AUTOMATIC.contains(c) && (reverse || !REVERSE_ONLY.contains(c)) && !already) {
                out.add(new Picked(c, null));
            }
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasCustomerFov(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        return customerId != null && effectiveSettings(customerId, serviceTypeId, packageTypeId).fovPercent() != null;
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal fov(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal value) {
        if (isDocument(packageTypeId)) {
            return BigDecimal.ZERO.setScale(2);
        }
        return fovAmount(effectiveSettings(customerId, serviceTypeId, packageTypeId), value);
    }

    /** Tiered FOV: % of the value up to the limit, the "above" % on the rest, at least the minimum; null without a rule. */
    static BigDecimal fovAmount(Settings s, BigDecimal value) {
        if (s.fovPercent() == null) {
            return null;
        }
        return BookingChargeRate.percentOfValue(s.fovPercent(), s.fovValueLimit(), s.fovPercentAbove(), s.fovMin(), value);
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal fuel(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal freight, BigDecimal total) {
        return fuelAmount(effectiveSettings(customerId, serviceTypeId, packageTypeId), freight, total);
    }

    static BigDecimal fuelAmount(Settings s, BigDecimal freight, BigDecimal total) {
        if (s.fuelPercent() == null || s.fuelPercent().signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal base = "FREIGHT".equals(s.fuelOn()) ? freight : total;
        return pct(base == null ? BigDecimal.ZERO : base, s.fuelPercent()).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    @Transactional(readOnly = true)
    public Integer cft(UUID customerId, UUID serviceTypeId, UUID packageTypeId, boolean air) {
        Settings s = effectiveSettings(customerId, serviceTypeId, packageTypeId);
        return air ? s.cftAir() : s.cftSurface();
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal minWeight(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        BigDecimal kg = effectiveSettings(customerId, serviceTypeId, packageTypeId).minChargeableWeight();
        return kg == null || kg.signum() <= 0 ? null : kg;
    }

    private static BigDecimal pct(BigDecimal amount, BigDecimal percent) {
        return amount.multiply(percent).divide(HUNDRED, 4, RoundingMode.HALF_UP);
    }

    @Override
    @Transactional
    public void record(UUID shipmentId, List<Line> picked) {
        if (picked == null || picked.isEmpty()) {
            return;
        }
        picked.forEach(l -> lines.save(ShipmentBookingCharge.of(shipmentId, l.code(), l.amount())));
    }

    @Override
    @Transactional
    public void replace(UUID shipmentId, List<Line> wanted) {
        Map<BookingChargeCode, Line> left = new LinkedHashMap<>();
        wanted.forEach(l -> left.put(l.code(), l));
        for (ShipmentBookingCharge row : lines.findForShipment(requireCompany(), shipmentId)) {
            Line same = left.get(row.getCode());
            if (same != null && same.amount().compareTo(row.getAmount()) == 0) {
                left.remove(row.getCode());
            } else {
                lines.delete(row);
            }
        }
        lines.flush();   // before the new rows go in
        record(shipmentId, List.copyOf(left.values()));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<Line> linesFor(UUID shipmentId) {
        return lines.findForShipment(requireCompany(), shipmentId).stream()
                .map(l -> new Line(l.getCode(), l.getName(), l.getAmount())).toList();
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private static void requireClerk(BookingChargeCode code) {
        if (code == null || !code.clerk()) {
            throw new BusinessRuleException("Not a Charges Master charge.");
        }
    }

    private static void apply(BookingChargeRate row, RateInput input) {
        if (input == null) {
            throw new BusinessRuleException("Nothing to save.");
        }
        BookingChargeCalc calc = row.getCode() == BookingChargeCode.COD && input.calc() == null
                ? BookingChargeCalc.PERCENT_OF_COD : input.calc();
        row.set(calc, input.value(), input.minAmount(), input.valueLimit(), input.percentAbove(), input.active() == null || input.active());
    }

    private static Map<String, Object> details(BookingChargeCode code, UUID customerId, UUID serviceTypeId, UUID packageTypeId, BookingChargeRate r) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("code", code.name());
        if (customerId != null) {
            d.put("customerId", customerId.toString());
            d.put("serviceTypeId", serviceTypeId == null ? "ALL" : serviceTypeId.toString());
            d.put("packageTypeId", packageTypeId == null ? "ALL" : packageTypeId.toString());
        }
        d.put("calc", r.getCalcMethod().name());
        d.put("value", r.getValue().toPlainString());
        d.put("minAmount", r.getMinAmount() == null ? "" : r.getMinAmount().toPlainString());
        if (r.getCalcMethod() == BookingChargeCalc.PERCENT_OF_VALUE) {
            d.put("valueLimit", r.getValueLimit() == null ? "" : r.getValueLimit().toPlainString());
            d.put("percentAbove", r.getPercentAbove() == null ? "" : r.getPercentAbove().toPlainString());
        }
        d.put("active", r.isActive());
        return d;
    }

    private void requireCustomer(UUID companyId, UUID customerId) {
        if (customerId == null || customers.findActiveBusinessCustomer(companyId, customerId).isEmpty()) {
            throw new BusinessRuleException("Pick an active business customer.");
        }
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Charges belong to a company."));
    }
}
