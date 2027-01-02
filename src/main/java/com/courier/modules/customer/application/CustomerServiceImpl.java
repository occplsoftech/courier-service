package com.courier.modules.customer.application;

import com.courier.modules.shipment.application.BookingDeskAccess;
import static com.courier.shared.security.SecurityUtils.denyDeliveryPerson;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.UpdateCustomerCommand;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerCodeGenerator;
import com.courier.modules.customer.domain.CustomerCriteria;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerSpecifications;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.shipment.application.OpsMenuAccess;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.CreatedRoles;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Customer use cases. Per-method {@code @PreAuthorize} gates by JWT role tier — see
 * {@link CustomerService} for the audiences. Company isolation is the project's two
 * layers: the Hibernate filter, plus {@code findByIdWithinCompany} on every single-row
 * load, so a foreign customer id returns 404.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerServiceImpl implements CustomerService {

    private static final String ENTITY = "Customer";
    private static final String COMPANY_ADMIN_ONLY = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "')";
    private static final String LIFECYCLE = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "')";
    private static final String READERS = "isAuthenticated()";

    private static final int CODE_ATTEMPTS = 5;

    private final CustomerRepository repository;
    private final AuditService auditService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    // ------------------------------------------------------------------- create

    @Override
    @Transactional
    @PreAuthorize(WRITERS + BookingDeskAccess.OR_DESK_CUSTOMER_CREATE)
    public Customer create(CreateCustomerCommand command) {
        requireDeskKeepsToIndividuals(command.customerType());
        UUID companyId = requireCompany();

        String code = Customer.normaliseCode(command.customerCode());
        if (code == null) {
            code = command.customerType() == CustomerType.BUSINESS
                    ? CustomerCodeGenerator.business(repository.lockAndFindLastSeriesNumber(companyId) + 1)
                    : nextCustomerCode(companyId);
        } else {
            requireCodeAvailable(companyId, code, null);
        }
        requireMobileAvailable(companyId, trimOrNull(command.mobile()), null);

        requireMayChangeGst(null, command.gstPercentage());
        Customer customer = Customer.builder()
                .customerCode(code)
                .customerType(command.customerType())
                .companyName(command.companyName())
                .firstName(command.firstName())
                .middleName(command.middleName())
                .lastName(command.lastName())
                .mobile(command.mobile())
                .alternateMobile(command.alternateMobile())
                .email(command.email())
                .gstNumber(command.gstNumber())
                .panNumber(command.panNumber())
                .website(command.website())
                .whatsappEnabled(command.whatsappEnabled() == null || command.whatsappEnabled())
                .smsEnabled(command.smsEnabled() == null || command.smsEnabled())
                .emailEnabled(command.emailEnabled() == null || command.emailEnabled())
                .contactPerson(command.contactPerson())
                .defaultPaymentMode(command.defaultPaymentMode())
                .billingFrequency(command.billingFrequency())
                .billingAddressLine1(command.billingAddressLine1())
                .billingAddressLine2(command.billingAddressLine2())
                .billingCity(command.billingCity())
                .billingState(command.billingState())
                .billingPincode(command.billingPincode())
                .fromPincode(command.fromPincode())
                .billingName(command.billingName())
                .fromAddress(command.fromAddress())
                .gstPercentage(command.gstPercentage())
                .status(CustomerStatus.ACTIVE)
                .build();

        customer.applyInvariants();
        Customer saved = repository.save(customer);

        log.info("Customer {} ({}) created in company {} by {}",
                saved.getCustomerCode(), saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.CUSTOMER_CREATED, ENTITY, saved.getId(),
                Map.of("customerCode", saved.getCustomerCode(), "customerType", saved.getCustomerType().name()));
        eventPublisher.publishEvent(new com.courier.modules.customer.application.event.CustomerEvent.CustomerCreated(
                saved.getId(), companyId, saved.getCustomerCode(), saved.getCustomerType(), java.time.Instant.now()));

        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + OpsMenuAccess.BOOK + BookingDeskAccess.OR_MAY_BOOK)
    public Customer findOrCreateForBooking(String fullName, String mobile) {
        String trimmedMobile = trimOrNull(mobile);
        // No number, or the "no number" placeholder (e.g. a credit client's): no customer is found or created from it.
        if (trimmedMobile == null || trimmedMobile.isBlank() || Customer.isPlaceholderMobile(trimmedMobile)) {
            return null;
        }
        UUID companyId = requireCompany();
        return repository.findByCompanyIdAndMobile(companyId, trimmedMobile)
                .orElseGet(() -> create(quickCreateCommand(fullName, trimmedMobile)));
    }

    /** Splits a single free-text booking name into first/last on the first space — the
     *  best a counter-typed "Ramesh Kadam" string offers; {@code lastName} stays blank
     *  (the column is {@code NOT NULL}, not "required non-empty") rather than guessed. */
    private CreateCustomerCommand quickCreateCommand(String fullName, String mobile) {
        String name = trimOrNull(fullName);
        String firstName = name == null ? mobile : name;
        String lastName = "";
        if (name != null) {
            int space = name.indexOf(' ');
            if (space > 0) {
                firstName = name.substring(0, space);
                lastName = name.substring(space + 1).trim();
            }
        }
        return new CreateCustomerCommand(null, CustomerType.INDIVIDUAL, null,
                firstName, null, lastName, mobile, null, null, null, null, null,
                null, null, null,
                null, null, null, null, null, null, null, null);
    }

    /** An individual's random code. Retries on collision, same shape as {@code WalletServiceImpl.nextWalletNumber()}. */
    private String nextCustomerCode(UUID companyId) {
        for (int attempt = 0; attempt < CODE_ATTEMPTS; attempt++) {
            String candidate = CustomerCodeGenerator.generate();
            if (!repository.isCodeTaken(companyId, candidate, null)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not generate a unique customer code in " + CODE_ATTEMPTS + " attempts");
    }

    // ------------------------------------------------------------------- update

    @Override
    @Transactional
    @PreAuthorize(WRITERS + BookingDeskAccess.OR_DESK_CUSTOMER_UPDATE)
    public Customer update(UUID id, UpdateCustomerCommand command) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        requireDeskKeepsToIndividuals(customer.getCustomerType());
        requireDeskKeepsToIndividuals(command.customerType());
        requireCurrentVersion(customer, command.expectedVersion());

        String mobile = trimOrNull(command.mobile());
        requireMobileAvailable(companyId, mobile, id);

        requireMayChangeGst(customer.getGstPercentage(), command.gstPercentage());

        Map<String, Object> before = snapshot(customer);

        String code = Customer.normaliseCode(command.customerCode());
        if (code != null && !code.equals(customer.getCustomerCode())) {
            requireCodeAvailable(companyId, code, id);
            customer.setCustomerCode(code);
        }

        customer.setCustomerType(command.customerType());
        customer.setCompanyName(command.companyName());
        customer.setFirstName(command.firstName());
        customer.setMiddleName(command.middleName());
        customer.setLastName(command.lastName());
        customer.setMobile(command.mobile());
        customer.setAlternateMobile(command.alternateMobile());
        customer.setEmail(command.email());
        customer.setGstNumber(command.gstNumber());
        customer.setPanNumber(command.panNumber());
        customer.setWebsite(command.website());
        customer.setWhatsappEnabled(command.whatsappEnabled());
        customer.setSmsEnabled(command.smsEnabled());
        customer.setEmailEnabled(command.emailEnabled());
        customer.setContactPerson(command.contactPerson());
        customer.setDefaultPaymentMode(command.defaultPaymentMode());
        customer.setBillingFrequency(command.billingFrequency());
        customer.setBillingAddressLine1(command.billingAddressLine1());
        customer.setBillingAddressLine2(command.billingAddressLine2());
        customer.setBillingCity(command.billingCity());
        customer.setBillingState(command.billingState());
        customer.setBillingPincode(command.billingPincode());
        if (command.fromPincode() != null) { // a screen that does not know the field leaves it as it is
            customer.setFromPincode(command.fromPincode());
        }
        if (command.billingName() != null) {
            customer.setBillingName(command.billingName());
        }
        if (command.fromAddress() != null) {
            customer.setFromAddress(command.fromAddress());
        }
        customer.setGstPercentage(command.gstPercentage());

        customer.applyInvariants();
        Customer saved = repository.save(customer);

        Map<String, Object> changes = changeDetails(before, snapshot(saved));
        log.info("Customer {} updated in company {} by {} ({} field(s))",
                saved.getCustomerCode(), companyId, currentActor(), changes.size());
        auditService.record(AuditAction.CUSTOMER_UPDATED, ENTITY, saved.getId(), changes);
        // The portal login (if any) follows the customer's email; see CustomerEmailSaved.
        eventPublisher.publishEvent(new com.courier.modules.customer.application.event.CustomerEvent.CustomerEmailSaved(
                saved.getId(), companyId, saved.getEmail(), java.time.Instant.now()));

        return saved;
    }

    // -------------------------------------------------------------------- reads

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Customer getById(UUID id) {
        boolean rider = bookingRider();
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        // A branch user sees only the business customers assigned to their branch (V229); any other reads as not found.
        java.util.Optional<UUID> branch = restrictedToBranch(companyId);
        if (unplacedCreatedRole(branch) || rider && (branch.isEmpty() || customer.getCustomerType() != CustomerType.BUSINESS)) {
            throw new ResourceNotFoundException(ENTITY, id);
        }
        if (branch.isPresent() && customer.getCustomerType() == CustomerType.BUSINESS
                && !branchCustomers.existsByCompanyIdAndBranchIdAndCustomerId(companyId, branch.get(), customer.getId())) {
            throw new ResourceNotFoundException(ENTITY, id);
        }
        return customer;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Page<Customer> search(CustomerCriteria criteria, Pageable pageable) {
        boolean rider = bookingRider();
        CustomerCriteria safe = criteria == null ? CustomerCriteria.none() : criteria;
        org.springframework.data.jpa.domain.Specification<Customer> spec = CustomerSpecifications.matching(safe);
        UUID companyId = requireCompany();
        java.util.Optional<UUID> branch = restrictedToBranch(companyId);
        if (unplacedCreatedRole(branch) || rider && branch.isEmpty()) {
            return Page.empty(pageable);
        }
        if (rider) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("customerType"), CustomerType.BUSINESS));
        }
        if (branch.isPresent()) {
            spec = spec.and(visibleToBranch(companyId, branch.get()));
        }
        return repository.findAll(spec, pageable);
    }

    // ---------------------------------------------------------------- branch visibility (V229)

    /** Branch ↔ business customer assignments; absent in tests that build the service by hand. */
    private com.courier.modules.customer.domain.BranchBusinessCustomerRepository branchCustomers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBranchCustomers(com.courier.modules.customer.domain.BranchBusinessCustomerRepository branchCustomers) {
        this.branchCustomers = branchCustomers;
    }

    /**
     * The branch whose business customers the caller is limited to: their own branch, for anyone placed in or managing
     * one. Empty (sees every customer) for the company admin, a platform operator, and a company-level user with no branch.
     */
    java.util.Optional<UUID> restrictedToBranch(UUID companyId) {
        if (branchCustomers == null || homeBranches == null) {
            return java.util.Optional.empty();
        }
        var caller = SecurityUtils.requireCurrentUser();
        if (caller.hasRole(Roles.COMPANY_ADMIN) || caller.hasRole(Roles.SUPER_ADMIN) || caller.hasRole(Roles.PLATFORM_ADMIN)) {
            return java.util.Optional.empty();
        }
        return homeBranches.branchOfUser(companyId, caller.userId());
    }

    /**
     * True for a delivery boy given the booking permission: he books for his branch's business customers (Credit booking in
     * the app), so he may find those and no other customer. Any other delivery boy is refused.
     */
    private static boolean bookingRider() {
        var caller = SecurityUtils.requireCurrentUser();
        if (!caller.isRider()) {
            return false;
        }
        if (caller.permissions() == null || !caller.permissions().contains("SHIPMENT_CREATE")) {
            denyDeliveryPerson();
        }
        return true;
    }

    /** A business account carries billing terms and its email is the customer's portal login: not the counter desk's or Customer Service's. */
    static void requireDeskKeepsToIndividuals(CustomerType type) {
        if (type == CustomerType.BUSINESS && BookingDeskAccess.deskOnly(SecurityUtils.requireCurrentUser())) {
            throw new com.courier.shared.exception.ForbiddenException(
                    "Only a Branch Manager or the Company Admin can add or change a business customer.");
        }
    }

    /** A created-role caller (no built-in role) with no branch sees no customer at all, never every customer. */
    private static boolean unplacedCreatedRole(java.util.Optional<UUID> branch) {
        return branch.isEmpty() && SecurityUtils.getCurrentUser().map(CreatedRoles::onlyCreatedRoles).orElse(false);
    }

    /** Every individual customer, and the business customers assigned to the branch. */
    private static org.springframework.data.jpa.domain.Specification<Customer> visibleToBranch(UUID companyId, UUID branchId) {
        return (root, query, cb) -> {
            var sub = query.subquery(UUID.class);
            var a = sub.from(com.courier.modules.customer.domain.BranchBusinessCustomer.class);
            sub.select(a.get("customerId")).where(cb.equal(a.get("companyId"), companyId), cb.equal(a.get("branchId"), branchId));
            return cb.or(cb.notEqual(root.get("customerType"), CustomerType.BUSINESS), root.get("id").in(sub));
        };
    }

    // ---------------------------------------------------------------- lifecycle

    /** Where a home branch comes from (13.2); absent in tests that build the service by hand. */
    private com.courier.modules.customer.domain.HomeBranchLookupPort homeBranches;
    /** The default pickup address, to fill the home branch from its pincode. */
    private com.courier.modules.customer.domain.CustomerAddressRepository addressRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setHomeBranches(com.courier.modules.customer.domain.HomeBranchLookupPort homeBranches,
                         com.courier.modules.customer.domain.CustomerAddressRepository addressRepository) {
        this.homeBranches = homeBranches;
        this.addressRepository = addressRepository;
    }

    @Override
    @Transactional
    @PreAuthorize(LIFECYCLE)
    public Customer setHomeBranch(UUID id, UUID branchId) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        UUID target = branchId;
        if (target != null) {
            if (homeBranches == null || !homeBranches.isActiveBranch(companyId, target)) {
                throw new BusinessRuleException("Choose an active branch of your company.");
            }
        } else if (homeBranches != null && addressRepository != null) {
            target = addressRepository.findAllByCustomerIdWithinCompany(id, companyId).stream()
                    .filter(a -> a.isActive() && a.isDefaultPickup() && a.getPincodeId() != null)
                    .findFirst()
                    .flatMap(a -> homeBranches.branchServingPincode(companyId, a.getPincodeId()))
                    .orElse(null);
        }
        UUID before = customer.getHomeBranchId();
        customer.setHomeBranchId(target);
        Customer saved = repository.save(customer);
        auditService.record(AuditAction.CUSTOMER_UPDATED, ENTITY, saved.getId(), Map.of("homeBranchId",
                String.valueOf(target), "previousHomeBranchId", String.valueOf(before)));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(LIFECYCLE + BookingDeskAccess.OR_SERVICE_CUSTOMER_DELETE)
    public Customer activate(UUID id) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        requireDeskKeepsToIndividuals(customer.getCustomerType());
        if (customer.isActive()) {
            return customer;
        }
        customer.activate();
        Customer saved = repository.save(customer);
        auditService.record(AuditAction.CUSTOMER_ACTIVATED, ENTITY, saved.getId(),
                Map.of("customerCode", saved.getCustomerCode()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(LIFECYCLE + BookingDeskAccess.OR_SERVICE_CUSTOMER_DELETE)
    public Customer deactivate(UUID id) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        requireDeskKeepsToIndividuals(customer.getCustomerType());
        if (!customer.isActive()) {
            return customer;
        }
        customer.deactivate();
        Customer saved = repository.save(customer);
        auditService.record(AuditAction.CUSTOMER_DEACTIVATED, ENTITY, saved.getId(),
                Map.of("customerCode", saved.getCustomerCode()));
        return saved;
    }

    // -------------------------------------------------------------------- helpers

    Customer loadOrThrow(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private void requireCodeAvailable(UUID companyId, String code, UUID excludeId) {
        if (repository.isCodeTaken(companyId, code, excludeId)) {
            throw new DuplicateResourceException(ENTITY, "customerCode", code);
        }
    }

    private void requireMobileAvailable(UUID companyId, String mobile, UUID excludeId) {
        // The placeholder of a business with no contact number is shared, not owned.
        if (mobile != null && !Customer.isPlaceholderMobile(mobile) && repository.isMobileTaken(companyId, mobile, excludeId)) {
            throw new DuplicateResourceException(ENTITY, "mobile", mobile);
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Customers belong to a company, so this "
                        + "operation must be performed by a user of that company."));
    }

    private void requireCurrentVersion(Customer customer, Long expectedVersion) {
        if (expectedVersion == null) {
            return;
        }
        if (!Objects.equals(customer.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Customer.class, customer.getId());
        }
    }

    private static String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system");
    }

    /** A customer's own GST % changes the tax on their invoices: a company admin's to set, as the company's rate is. */
    private static void requireMayChangeGst(java.math.BigDecimal stored, java.math.BigDecimal wanted) {
        boolean same = stored == null || wanted == null ? stored == wanted : stored.compareTo(wanted) == 0;
        if (!same && !SecurityUtils.getCurrentUser().map(u -> u.hasRole(Roles.COMPANY_ADMIN)).orElse(false)) {
            throw new BusinessRuleException("Only a company admin can change a customer's GST %.");
        }
    }

    private Map<String, Object> snapshot(Customer c) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("customerCode", c.getCustomerCode());
        v.put("customerType", c.getCustomerType() == null ? null : c.getCustomerType().name());
        v.put("companyName", c.getCompanyName());
        v.put("firstName", c.getFirstName());
        v.put("middleName", c.getMiddleName());
        v.put("lastName", c.getLastName());
        v.put("mobile", c.getMobile());
        v.put("alternateMobile", c.getAlternateMobile());
        v.put("email", c.getEmail());
        v.put("gstNumber", c.getGstNumber());
        v.put("gstPercentage", c.getGstPercentage() == null ? null : c.getGstPercentage().stripTrailingZeros().toPlainString());
        v.put("panNumber", c.getPanNumber());
        v.put("website", c.getWebsite());
        v.put("contactPerson", c.getContactPerson());
        v.put("billingName", c.getBillingName());
        v.put("fromAddress", c.getFromAddress());
        v.put("defaultPaymentMode", c.getDefaultPaymentMode() == null ? null : c.getDefaultPaymentMode().name());
        v.put("billingFrequency", c.getBillingFrequency() == null ? null : c.getBillingFrequency().name());
        v.put("billingAddress", String.join(", ",
                java.util.stream.Stream.of(c.getBillingAddressLine1(), c.getBillingAddressLine2(), c.getBillingCity(),
                        c.getBillingState(), c.getBillingPincode()).filter(java.util.Objects::nonNull).toList()));
        return v;
    }

    private Map<String, Object> changeDetails(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> changes = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : after.entrySet()) {
            Object previous = before.get(entry.getKey());
            if (!Objects.equals(previous, entry.getValue())) {
                changes.put(entry.getKey(), entry.getValue());
            }
        }
        return changes;
    }
}
