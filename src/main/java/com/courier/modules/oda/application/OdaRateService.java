package com.courier.modules.oda.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataSpecifications;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.oda.domain.OdaRateCard;
import com.courier.modules.oda.domain.OdaRateCardRepository;
import com.courier.modules.oda.domain.OdaRateMode;
import com.courier.modules.oda.domain.OdaRateTable;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The ODA Charges screen: the company's and the business customers' ODA rates, one by one or from an Excel sheet. */
@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
public class OdaRateService {

    private static final String ENTITY = "OdaRateCard";
    private static final BigDecimal MIN_PERCENT = new BigDecimal("-100");
    private static final BigDecimal MAX_PERCENT = new BigDecimal("500");

    private final OdaRateCardRepository cards;
    private final CustomerPortalLookup customers;
    private final ServiceTypeRepository serviceTypes;
    private final OdaRateWorkbook workbook;
    private final AuditService auditService;
    private final ObjectMapper json;

    /** One owner's rates for one service: {@code customerId} null = the company, {@code serviceTypeId} null = all services. */
    public record Card(UUID customerId, String customerCode, String customerName, UUID serviceTypeId, String serviceTypeCode,
                       String serviceTypeName, OdaRateMode mode, BigDecimal percent, OdaRateTable table, Instant updatedAt) {
    }

    public record CardInput(UUID customerId, UUID serviceTypeId, OdaRateMode mode, BigDecimal percent, OdaRateTable table) {
    }

    /** What an uploaded sheet would do, or did when {@code saved}. With errors nothing is saved. */
    public record ImportResult(boolean saved, int companyCards, int customers, int customerCards, List<String> errors) {
    }

    /** The company's cards first, then each customer's by name; all services before the single ones. */
    @Transactional(readOnly = true)
    public List<Card> list() {
        UUID companyId = requireCompany();
        Map<UUID, Customer> byId = customers.activeBusinessCustomers(companyId).stream()
                .collect(Collectors.toMap(Customer::getId, Function.identity(), (a, b) -> a));
        Map<UUID, ServiceType> services = services(companyId);
        return cards.findAllOfCompany(companyId).stream()
                .filter(c -> c.getCustomerId() == null || byId.containsKey(c.getCustomerId()))
                .filter(c -> c.getServiceTypeId() == null || services.containsKey(c.getServiceTypeId()))
                .map(c -> view(c, byId.get(c.getCustomerId()), services.get(c.getServiceTypeId())))
                .sorted(Comparator.comparing((Card c) -> c.customerId() != null)
                        .thenComparing(c -> c.customerName() == null ? "" : c.customerName().toLowerCase(Locale.ROOT))
                        .thenComparing(c -> c.customerCode() == null ? "" : c.customerCode())
                        .thenComparing(c -> c.serviceTypeName() == null ? "" : c.serviceTypeName()))
                .toList();
    }

    @Transactional
    public Card save(CardInput in) {
        UUID companyId = requireCompany();
        Customer customer = in.customerId() == null ? null : requireCustomer(companyId, in.customerId());
        ServiceType service = in.serviceTypeId() == null ? null : serviceTypes.findByIdWithinCompany(in.serviceTypeId(), companyId)
                .orElseThrow(() -> new BusinessRuleException("No such service type."));
        return view(store(companyId, cards.findFor(companyId, in.customerId()), in, "screen"), customer, service);
    }

    /** Removes one card; what applies without it applies again. */
    @Transactional
    public void remove(UUID customerId, UUID serviceTypeId) {
        UUID companyId = requireCompany();
        cards.findFor(companyId, customerId).stream().filter(c -> isFor(c, customerId, serviceTypeId)).forEach(this::delete);
    }

    /** Each of {@code to} gets exactly {@code from}'s ODA cards; what they had before goes. */
    @Transactional
    public int copy(UUID from, List<UUID> to) {
        UUID companyId = requireCompany();
        requireCustomer(companyId, from);
        List<UUID> targets = to == null ? List.of() : to.stream().filter(Objects::nonNull).distinct().filter(id -> !id.equals(from)).toList();
        if (targets.isEmpty()) {
            throw new BusinessRuleException("Choose the customers to copy to.");
        }
        List<OdaRateCard> source = cards.findFor(companyId, from).stream().filter(c -> from.equals(c.getCustomerId())).toList();
        if (source.isEmpty()) {
            throw new BusinessRuleException("This customer has no ODA rates of their own to copy.");
        }
        for (UUID target : targets) {
            requireCustomer(companyId, target);
            List<OdaRateCard> had = cards.findFor(companyId, target).stream().filter(c -> target.equals(c.getCustomerId())).toList();
            had.stream().filter(c -> source.stream().noneMatch(s -> Objects.equals(s.getServiceTypeId(), c.getServiceTypeId())))
                    .forEach(this::delete);
            for (OdaRateCard s : source) {
                store(companyId, had, new CardInput(target, s.getServiceTypeId(), s.getMode(), s.getPercent(), table(s)), "copied from " + from);
            }
        }
        return targets.size();
    }

    // ---- Excel ---------------------------------------------------------------------------------------------------------

    /**
     * Every card in the upload's own layout, and a "Same as company" row for each active business customer with no all-services
     * card, so the file lists all of them. With no table at all, sample slabs with empty amounts for the company.
     */
    @Transactional(readOnly = true)
    public byte[] export() {
        List<Card> all = new ArrayList<>(list());
        Set<UUID> set = all.stream().filter(c -> c.customerId() != null && c.serviceTypeId() == null).map(Card::customerId)
                .collect(Collectors.toSet());
        byName().stream().filter(c -> !set.contains(c.getId()))
                .forEach(c -> all.add(new Card(c.getId(), c.getCustomerCode(), c.displayName(), null, null, null, OdaRateMode.COMPANY,
                        null, null, null)));
        return workbook.write(all);
    }

    /** An empty sheet to fill: the company and every active business customer, each with the company's slabs and no amounts. */
    @Transactional(readOnly = true)
    public byte[] template() {
        OdaRateTable slabs = list().stream().filter(c -> c.customerId() == null && c.table() != null).map(Card::table).findFirst()
                .orElse(OdaRateWorkbook.SAMPLE);
        OdaRateTable empty = new OdaRateTable(slabs.distances(), slabs.weights(), null);
        List<Card> all = new ArrayList<>();
        all.add(new Card(null, null, null, null, null, null, OdaRateMode.TABLE, null, empty, null));
        byName().forEach(c -> all.add(new Card(c.getId(), c.getCustomerCode(), c.displayName(), null, null, null, OdaRateMode.TABLE,
                null, empty, null)));
        return workbook.write(all);
    }

    /** The active business customers an Excel row can name. */
    private List<Customer> byName() {
        return customers.activeBusinessCustomers(requireCompany()).stream().filter(c -> !key(c.getCustomerCode()).isEmpty())
                .sorted(Comparator.comparing((Customer c) -> c.displayName() == null ? "" : c.displayName().toLowerCase(Locale.ROOT)))
                .toList();
    }

    /**
     * Reads a sheet in the export's layout. A customer and service named in it get exactly what it says; the rest stays.
     * Rows that say what is already so are left alone and not counted. All or nothing: with any error, or {@code apply} false,
     * nothing is saved.
     */
    @Transactional
    public ImportResult importSheet(byte[] file, boolean apply) {
        UUID companyId = requireCompany();
        OdaRateWorkbook.Read read = workbook.read(file);
        List<String> errors = new ArrayList<>(read.errors());
        Map<String, Customer> byCode = customers.activeBusinessCustomers(companyId).stream()
                .collect(Collectors.toMap(c -> key(c.getCustomerCode()), Function.identity(), (a, b) -> a));
        Map<String, ServiceType> byService = new LinkedHashMap<>();
        services(companyId).values().forEach(s -> byService.put(key(s.getName()), s));
        services(companyId).values().forEach(s -> byService.put(key(s.getCode()), s));

        List<CardInput> inputs = new ArrayList<>();
        for (OdaRateWorkbook.Entry e : read.entries()) {
            UUID customerId = null;
            UUID serviceId = null;
            if (e.customerCode() != null) {
                Customer c = byCode.get(key(e.customerCode()));
                if (c == null) {
                    errors.add("%s: no active business customer has the code %s.".formatted(e.where(), e.customerCode()));
                    continue;
                }
                customerId = c.getId();
            }
            if (e.service() != null) {
                ServiceType s = byService.get(key(e.service()));
                if (s == null) {
                    errors.add("%s: no service is called %s.".formatted(e.where(), e.service()));
                    continue;
                }
                serviceId = s.getId();
            }
            CardInput in = new CardInput(customerId, serviceId, e.mode(), e.percent(), e.table());
            if (inputs.stream().anyMatch(x -> Objects.equals(x.customerId(), in.customerId()) && Objects.equals(x.serviceTypeId(), in.serviceTypeId()))) {
                errors.add("%s: this customer and service are in the file twice.".formatted(e.where()));
                continue;
            }
            try {
                inputs.add(check(in));
            } catch (BusinessRuleException x) {
                errors.add(e.where() + ": " + x.getMessage());
            }
        }
        if (inputs.isEmpty() && errors.isEmpty()) {
            errors.add("The file has no ODA rates.");
        }
        List<OdaRateCard> existing = cards.findAllOfCompany(companyId);
        inputs.removeIf(in -> unchanged(existing, in));
        boolean save = apply && errors.isEmpty();
        if (save) {
            for (CardInput in : inputs) {
                if (isDefault(in)) {
                    existing.stream().filter(c -> isFor(c, in.customerId(), null)).forEach(this::delete);
                } else {
                    store(companyId, existing, in, "Excel");
                }
            }
        }
        return new ImportResult(save, (int) inputs.stream().filter(i -> i.customerId() == null).count(),
                inputs.stream().map(CardInput::customerId).filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new)).size(),
                (int) inputs.stream().filter(i -> i.customerId() != null).count(),
                errors.size() > 50 ? java.util.stream.Stream.concat(errors.stream().limit(50),
                        java.util.stream.Stream.of("… and %d more.".formatted(errors.size() - 50))).toList() : errors);
    }

    // ---- shared --------------------------------------------------------------------------------------------------------

    /** A customer the same as the company for all services: what applies with no card. */
    private static boolean isDefault(CardInput in) {
        return in.customerId() != null && in.serviceTypeId() == null && in.mode() == OdaRateMode.COMPANY;
    }

    private boolean unchanged(List<OdaRateCard> existing, CardInput in) {
        return existing.stream().filter(c -> isFor(c, in.customerId(), in.serviceTypeId())).findFirst()
                .map(c -> c.getMode() == in.mode() && Objects.equals(table(c), in.table())
                        && (in.mode() != OdaRateMode.PERCENT || c.getPercent().compareTo(in.percent()) == 0))
                .orElseGet(() -> isDefault(in));
    }

    /** The input checked and in its stored form. */
    private static CardInput check(CardInput in) {
        if (in.mode() == null) {
            throw new BusinessRuleException("Choose how ODA is charged.");
        }
        if (in.customerId() == null && in.mode() != OdaRateMode.TABLE) {
            throw new BusinessRuleException("The company's ODA rates are a table.");
        }
        if (in.mode() == OdaRateMode.TABLE) {
            if (in.table() == null) {
                throw new BusinessRuleException("Fill the ODA table.");
            }
            return new CardInput(in.customerId(), in.serviceTypeId(), in.mode(), null, in.table().checked());
        }
        if (in.mode() == OdaRateMode.PERCENT) {
            BigDecimal p = in.percent();
            if (p == null || p.signum() == 0) {
                throw new BusinessRuleException("Enter the percentage, such as -20 or 10.");
            }
            if (p.compareTo(MIN_PERCENT) < 0 || p.compareTo(MAX_PERCENT) > 0 || p.stripTrailingZeros().scale() > 2) {
                throw new BusinessRuleException("The percentage must be from -100 to 500, with at most 2 decimals.");
            }
        }
        return new CardInput(in.customerId(), in.serviceTypeId(), in.mode(), in.percent(), null);
    }

    private OdaRateCard store(UUID companyId, List<OdaRateCard> existing, CardInput raw, String how) {
        CardInput in = check(raw);
        OdaRateCard row = existing.stream().filter(c -> isFor(c, in.customerId(), in.serviceTypeId())).findFirst()
                .orElseGet(() -> OdaRateCard.of(in.customerId(), in.serviceTypeId()));
        String before = describe(row);
        row.set(in.mode(), in.percent(), in.table() == null ? null : write(in.table()));
        OdaRateCard saved = cards.save(row);
        Map<String, Object> d = scope(saved);
        d.put("before", before);
        d.put("after", describe(saved));
        d.put("how", how);
        auditService.record(AuditAction.ODA_RATES_SAVED, ENTITY, saved.getId(), d);
        return saved;
    }

    private void delete(OdaRateCard c) {
        c.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
        cards.saveAndFlush(c);
        Map<String, Object> d = scope(c);
        d.put("before", describe(c));
        auditService.record(AuditAction.ODA_RATES_REMOVED, ENTITY, c.getId(), d);
    }

    private static Map<String, Object> scope(OdaRateCard c) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("customerId", c.getCustomerId() == null ? "COMPANY" : c.getCustomerId().toString());
        d.put("serviceTypeId", c.getServiceTypeId() == null ? "ALL" : c.getServiceTypeId().toString());
        return d;
    }

    private static String describe(OdaRateCard c) {
        return c.getMode() == null ? "" : c.getMode() + (c.getPercent() == null ? "" : " " + c.getPercent().toPlainString())
                + (c.getRates() == null ? "" : " " + c.getRates());
    }

    private static boolean isFor(OdaRateCard c, UUID customerId, UUID serviceTypeId) {
        return Objects.equals(c.getCustomerId(), customerId) && Objects.equals(c.getServiceTypeId(), serviceTypeId);
    }

    private Card view(OdaRateCard c, Customer customer, ServiceType service) {
        return new Card(c.getCustomerId(), customer == null ? null : customer.getCustomerCode(),
                customer == null ? null : customer.displayName(), c.getServiceTypeId(), service == null ? null : service.getCode(),
                service == null ? null : service.getName(), c.getMode(), c.getPercent(), table(c), c.getUpdatedAt());
    }

    private OdaRateTable table(OdaRateCard c) {
        if (c.getRates() == null) {
            return null;
        }
        try {
            return json.readValue(c.getRates(), OdaRateTable.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("ODA rate card " + c.getId() + " is not readable", e);
        }
    }

    private String write(OdaRateTable t) {
        try {
            return json.writeValueAsString(t);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<UUID, ServiceType> services(UUID companyId) {
        return serviceTypes.findAll(MasterDataSpecifications.matching(MasterDataCriteria.none().withCompanyId(companyId))).stream()
                .filter(ServiceType::isActive)
                .collect(Collectors.toMap(ServiceType::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    private Customer requireCustomer(UUID companyId, UUID customerId) {
        return (customerId == null ? java.util.Optional.<Customer>empty() : customers.findActiveBusinessCustomer(companyId, customerId))
                .orElseThrow(() -> new BusinessRuleException("No such active business customer."));
    }

    private static String key(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. ODA rates belong to a company."));
    }
}
