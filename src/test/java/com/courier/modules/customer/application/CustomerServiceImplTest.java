package com.courier.modules.customer.application;

import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.UpdateCustomerCommand;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Customer rules, with the repository and audit trail mocked. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();

    @Mock private CustomerRepository repository;
    @Mock private AuditService auditService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;

    private CustomerServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new CustomerServiceImpl(repository, auditService, eventPublisher);
        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.COMPANY_ADMIN);

        when(repository.save(any(Customer.class))).thenAnswer(i -> i.getArgument(0));
        when(repository.isCodeTaken(any(), anyString(), any())).thenReturn(false);
        when(repository.isMobileTaken(any(), anyString(), any())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a blank customer code is generated")
    void generatesCodeWhenBlank() {
        Customer created = service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null));

        assertThat(created.getCustomerCode()).isNotBlank().startsWith("CUST");
    }

    @Test
    @DisplayName("a business customer with no code gets the next OCCPL number after the last one")
    void businessCodeContinuesTheSeries() {
        when(repository.lockAndFindLastSeriesNumber(COMPANY)).thenReturn(0L, 190L, 9999L);

        assertThat(service.create(command(null, CustomerType.BUSINESS, null, null)).getCustomerCode()).isEqualTo("OCCPL0001");
        assertThat(service.create(command(" ", CustomerType.BUSINESS, null, null)).getCustomerCode()).isEqualTo("OCCPL0191");
        assertThat(service.create(command(null, CustomerType.BUSINESS, null, null)).getCustomerCode()).isEqualTo("OCCPL10000");
    }

    @Test
    @DisplayName("a typed business code is kept, and an individual does not use up an OCCPL number")
    void seriesOnlyForBlankBusinessCodes() {
        assertThat(service.create(command("viwa", CustomerType.BUSINESS, null, null)).getCustomerCode()).isEqualTo("VIWA");
        service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null));

        verify(repository, never()).lockAndFindLastSeriesNumber(any());
    }

    @Test
    @DisplayName("creating a customer publishes CustomerCreated, with the type the wallet rule reads")
    void publishesCustomerCreated() {
        service.create(command(null, CustomerType.BUSINESS, "9876543210", "27ABCDE1234F1Z5"));

        org.mockito.ArgumentCaptor<Object> event = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue()).isInstanceOfSatisfying(
                com.courier.modules.customer.application.event.CustomerEvent.CustomerCreated.class, e -> {
                    assertThat(e.companyId()).isEqualTo(COMPANY);
                    assertThat(e.customerType()).isEqualTo(CustomerType.BUSINESS);
                    assertThat(e.customerCode()).isEqualTo("OCCPL0001");
                });
    }

    @Test
    @DisplayName("a refused create publishes nothing")
    void refusedCreatePublishesNothing() {
        when(repository.isCodeTaken(COMPANY, "DUP", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(command("DUP", CustomerType.INDIVIDUAL, "9876543210", null)))
                .isInstanceOf(DuplicateResourceException.class);

        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("a supplied customer code is normalised and checked for availability")
    void suppliedCodeNormalised() {
        Customer created = service.create(command("cust one", CustomerType.INDIVIDUAL, "9876543210", null));

        assertThat(created.getCustomerCode()).isEqualTo("CUST_ONE");
        verify(repository).isCodeTaken(COMPANY, "CUST_ONE", null);
    }

    @Test
    @DisplayName("a taken customer code is refused")
    void duplicateCodeRejected() {
        when(repository.isCodeTaken(COMPANY, "DUP", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(command("DUP", CustomerType.INDIVIDUAL, "9876543210", null)))
                .isInstanceOf(DuplicateResourceException.class);

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a mobile already used in the company is refused")
    void duplicateMobileRejected() {
        when(repository.isMobileTaken(COMPANY, "9876543210", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null)))
                .isInstanceOf(DuplicateResourceException.class);

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a business customer without GST or mobile is accepted (V196: GST added later); an individual needs a mobile")
    void businessWithoutGstAccepted() {
        Customer created = service.create(command(null, CustomerType.BUSINESS, null, null));
        assertThat(created.getGstNumber()).isNull();
        assertThat(created.getMobile()).isEqualTo("9999999999");   // the placeholder (owner, 2026-12-01)

        assertThatThrownBy(() -> service.create(command(null, CustomerType.INDIVIDUAL, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("mobile");
    }

    @Test
    @DisplayName("a business customer with GST is accepted")
    void businessWithGstAccepted() {
        Customer created = service.create(command(null, CustomerType.BUSINESS, "9876543210", "27ABCDE1234F1Z5"));

        assertThat(created.getGstNumber()).isEqualTo("27ABCDE1234F1Z5");
    }

    @Test
    @DisplayName("an individual customer needs no GST")
    void individualWithoutGstAccepted() {
        Customer created = service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null));

        assertThat(created.getGstNumber()).isNull();
    }

    @Test
    @DisplayName("a business with no contact number gets 9999999999, shared with others: never refused as taken")
    void businessWithoutMobileGetsSharedPlaceholder() {
        when(repository.isMobileTaken(any(), org.mockito.ArgumentMatchers.eq("9999999999"), any())).thenReturn(true);

        Customer first = service.create(command(null, CustomerType.BUSINESS, null, null));
        Customer second = service.create(command(null, CustomerType.BUSINESS, "9999999999", null));

        assertThat(first.getMobile()).isEqualTo("9999999999");
        assertThat(second.getMobile()).isEqualTo("9999999999");
    }

    @Test
    @DisplayName("a foreign customer id is reported as not found")
    void foreignCustomerNotFound() {
        UUID foreign = UUID.randomUUID();
        when(repository.findByIdWithinCompany(foreign, COMPANY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(foreign))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("deliveryPersonCannotReadCustomers: search and getById are office reads")
    void deliveryPersonCannotReadCustomers() {
        signedIn(Roles.DELIVERY_PERSON);
        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(existing("CUST1", "9876500000")));

        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        assertThatThrownBy(() -> service.search(null, org.springframework.data.domain.Pageable.unpaged()))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        verify(repository, never()).findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class));
    }

    @Test
    @DisplayName("a stale version on update is refused")
    void staleVersionRejected() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(3L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        UpdateCustomerCommand update = new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 1L, null);

        assertThatThrownBy(() -> service.update(existing.getId(), update))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    @DisplayName("updating a customer's own mobile to itself is not treated as a duplicate")
    void updateExcludesSelfFromMobileCheck() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        UpdateCustomerCommand update = new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null);

        Customer updated = service.update(existing.getId(), update);

        assertThat(updated.getMobile()).isEqualTo("9876500000");
        verify(repository).isMobileTaken(COMPANY, "9876500000", existing.getId());
    }

    private static UpdateCustomerCommand updateWithCode(String code) {
        return new UpdateCustomerCommand(
                CustomerType.BUSINESS, "Acme", "Asha", null, "Shah",
                "9876500000", null, null, "27AAPFU0939F1ZV", null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, code);
    }

    private static UpdateCustomerCommand gstUpdate(String gst) {
        return new UpdateCustomerCommand(
                CustomerType.BUSINESS, "Acme", "Asha", null, "Shah",
                "9876500000", null, null, "27AAPFU0939F1ZV", null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null, gst == null ? null : new java.math.BigDecimal(gst), null, null, null);
    }

    private static UpdateCustomerCommand fromPincodeUpdate(String fromPincode) {
        return new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, "411001", 2L, null, null, fromPincode, null, null);
    }

    @Test
    @DisplayName("a booking starts from the customer's From pincode, else the billing one; an update without the field keeps it, blank clears it")
    void fromPincodeForBooking() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThat(service.update(existing.getId(), fromPincodeUpdate("411019")).bookingFromPincode()).isEqualTo("411019");
        assertThat(service.update(existing.getId(), fromPincodeUpdate(null)).bookingFromPincode()).isEqualTo("411019");
        Customer cleared = service.update(existing.getId(), fromPincodeUpdate(""));
        assertThat(cleared.bookingFromPincode()).isEqualTo("411001");
        assertThat(cleared.getBillingPincode()).isEqualTo("411001");
    }

    @Test
    @DisplayName("a billing name of its own: blank goes back to the customer's name, an update without the field keeps it")
    void billingName() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThat(service.update(existing.getId(), billingNameUpdate(" Acme Traders Pvt Ltd ", null)).getBillingName()).isEqualTo("Acme Traders Pvt Ltd");
        assertThat(service.update(existing.getId(), billingNameUpdate(null, null)).getBillingName()).isEqualTo("Acme Traders Pvt Ltd");
        assertThat(service.update(existing.getId(), billingNameUpdate("  ", null)).getBillingName()).isNull();
    }

    @Test
    @DisplayName("bookings start at the customer's From address, else the billing address, which stays as it is for invoices")
    void fromAddressForBooking() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThat(existing.bookingFromAddress()).isNull();
        assertThat(service.update(existing.getId(), billingNameUpdate(null, " Gate 4, Bhosari ")).bookingFromAddress()).isEqualTo("Gate 4, Bhosari");
        assertThat(existing.getBillingAddressLine1()).isEqualTo("12 MG Road");
        assertThat(service.update(existing.getId(), billingNameUpdate(null, null)).bookingFromAddress()).isEqualTo("Gate 4, Bhosari");
        assertThat(service.update(existing.getId(), billingNameUpdate(null, "")).bookingFromAddress()).isEqualTo("12 MG Road, Pune");
    }

    private static UpdateCustomerCommand billingNameUpdate(String billingName, String fromAddress) {
        return new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, null, true, true, true,
                null, null, null, "12 MG Road", null, "Pune", null, "411001", 2L, null, null, null, billingName, fromAddress);
    }

    @Test
    @DisplayName("a customer's own GST %: a company admin sets and clears it; others may save the customer but not change it")
    void customerGstPercentage() {
        Customer c = existing("OCCPL0013", "9876500000");
        c.setVersion(2L);
        when(repository.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(Optional.of(c));
        when(repository.save(any(Customer.class))).thenAnswer(i -> i.getArgument(0));

        assertThat(service.update(c.getId(), gstUpdate("5")).getGstPercentage()).isEqualByComparingTo("5");
        assertThat(service.update(c.getId(), gstUpdate(null)).getGstPercentage()).isNull();
        service.update(c.getId(), gstUpdate("12.00"));

        signedIn(Roles.OPERATOR);
        assertThat(service.update(c.getId(), gstUpdate("12")).getGstPercentage()).isEqualByComparingTo("12");
        for (String other : new String[]{"0", null}) {
            assertThatThrownBy(() -> service.update(c.getId(), gstUpdate(other)))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("company admin");
        }
        assertThat(c.getGstPercentage()).isEqualByComparingTo("12");
    }

    @Test
    @DisplayName("update changes the customer code when a free one is given, normalised and checked")
    void updateChangesCustomerCode() {
        Customer existing = existing("OCCPL0013", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer updated = service.update(existing.getId(), updateWithCode(" acme 01 "));

        assertThat(updated.getCustomerCode()).isEqualTo("ACME_01");
        verify(repository).isCodeTaken(COMPANY, "ACME_01", existing.getId());
    }

    @Test
    @DisplayName("update refuses a customer code another customer already has, even a deleted one")
    void updateRejectsTakenCustomerCode() {
        Customer existing = existing("OCCPL0013", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(repository.isCodeTaken(COMPANY, "OCCPL0014", existing.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.update(existing.getId(), updateWithCode("OCCPL0014")))
                .isInstanceOf(DuplicateResourceException.class);
        assertThat(existing.getCustomerCode()).isEqualTo("OCCPL0013");
    }

    @Test
    @DisplayName("a blank or unchanged customer code on update keeps the code and skips the check")
    void updateKeepsCustomerCodeWhenBlankOrSame() {
        Customer existing = existing("OCCPL0013", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThat(service.update(existing.getId(), updateWithCode("  ")).getCustomerCode()).isEqualTo("OCCPL0013");
        assertThat(service.update(existing.getId(), updateWithCode("occpl0013")).getCustomerCode()).isEqualTo("OCCPL0013");
        verify(repository, never()).isCodeTaken(any(), anyString(), any());
    }

    @Test
    @DisplayName("activating an already-active customer is idempotent")
    void activateIdempotent() {
        Customer existing = existing("CUST1", "9876500000");
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer activated = service.activate(existing.getId());

        assertThat(activated.isActive()).isTrue();
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("deactivate then reactivate flips status")
    void deactivateThenActivate() {
        Customer existing = existing("CUST1", "9876500000");
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer deactivated = service.deactivate(existing.getId());
        assertThat(deactivated.getStatus()).isEqualTo(CustomerStatus.INACTIVE);

        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(deactivated));
        Customer reactivated = service.activate(existing.getId());
        assertThat(reactivated.getStatus()).isEqualTo(CustomerStatus.ACTIVE);
    }

    // ---------------------------------------------------------------- findOrCreateForBooking

    @Test
    @DisplayName("findOrCreateForBooking reuses an existing customer matched by exact mobile")
    void findOrCreateReusesExisting() {
        Customer existing = existing("CUST1", "9876500000");
        when(repository.findByCompanyIdAndMobile(COMPANY, "9876500000")).thenReturn(Optional.of(existing));

        Customer result = service.findOrCreateForBooking("Ramesh Kadam", "9876500000");

        assertThat(result).isSameAs(existing);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("findOrCreateForBooking creates an INDIVIDUAL customer, splitting the name on the first space")
    void findOrCreateCreatesWhenAbsent() {
        when(repository.findByCompanyIdAndMobile(COMPANY, "9876500001")).thenReturn(Optional.empty());

        Customer result = service.findOrCreateForBooking("Ramesh Kadam Patil", "9876500001");

        assertThat(result.getCustomerType()).isEqualTo(CustomerType.INDIVIDUAL);
        assertThat(result.getFirstName()).isEqualTo("Ramesh");
        assertThat(result.getLastName()).isEqualTo("Kadam Patil");
        assertThat(result.getMobile()).isEqualTo("9876500001");
        verify(repository).save(any(Customer.class));
    }

    @Test
    @DisplayName("findOrCreateForBooking with a single-word name leaves the surname blank, not guessed")
    void findOrCreateSingleWordName() {
        when(repository.findByCompanyIdAndMobile(COMPANY, "9876500002")).thenReturn(Optional.empty());

        Customer result = service.findOrCreateForBooking("Ramesh", "9876500002");

        assertThat(result.getFirstName()).isEqualTo("Ramesh");
        assertThat(result.getLastName()).isEmpty();
    }

    @Test
    @DisplayName("findOrCreateForBooking writes nothing for a blank mobile")
    void findOrCreateBlankMobileNoOp() {
        Customer result = service.findOrCreateForBooking("Ramesh Kadam", "  ");

        assertThat(result).isNull();
        verify(repository, never()).findByCompanyIdAndMobile(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("findOrCreateForBooking ignores the 9999999999 placeholder: no lookup (98 customers share it), nothing created")
    void findOrCreatePlaceholderMobileNoOp() {
        assertThat(service.findOrCreateForBooking("Adinath Agro", "9999999999")).isNull();
        verify(repository, never()).findByCompanyIdAndMobile(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("the mobile lookup never matches the placeholder, and takes the oldest when a number is on two customers")
    void mobileLookupSafeForSharedNumbers() {
        com.courier.modules.customer.domain.CustomerRepository repo = org.mockito.Mockito.mock(com.courier.modules.customer.domain.CustomerRepository.class);
        when(repo.findByCompanyIdAndMobile(any(), any())).thenCallRealMethod();
        Customer older = existing("OLD", "9876511111");
        Customer newer = existing("NEW", "9876511111");
        when(repo.findAllByCompanyIdAndMobile(COMPANY, "9876511111")).thenReturn(java.util.List.of(older, newer));

        assertThat(repo.findByCompanyIdAndMobile(COMPANY, "9999999999")).isEmpty();
        assertThat(repo.findByCompanyIdAndMobile(COMPANY, "9876511111")).contains(older);
        verify(repo, never()).findAllByCompanyIdAndMobile(COMPANY, "9999999999");
    }

    // ---------------------------------------------------------------- helpers

    // ---------------------------------------------------------------- branch visibility (V229)

    private final UUID branch = UUID.randomUUID();
    private final com.courier.modules.customer.domain.HomeBranchLookupPort homeBranches =
            org.mockito.Mockito.mock(com.courier.modules.customer.domain.HomeBranchLookupPort.class);
    private final com.courier.modules.customer.domain.BranchBusinessCustomerRepository branchCustomers =
            org.mockito.Mockito.mock(com.courier.modules.customer.domain.BranchBusinessCustomerRepository.class);

    private Customer business(UUID id) {
        Customer c = existing("BC1", "9876500001");
        c.setId(id);
        c.setCustomerType(CustomerType.BUSINESS);
        return c;
    }

    private void branchUser() {
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        signedIn(Roles.BRANCH_MANAGER);
        when(homeBranches.branchOfUser(COMPANY, CALLER)).thenReturn(Optional.of(branch));
    }

    @Test
    @DisplayName("a branch user opening a business customer not assigned to their branch gets not found")
    void branchUserCannotOpenUnassignedBusinessCustomer() {
        branchUser();
        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));
        when(branchCustomers.existsByCompanyIdAndBranchIdAndCustomerId(COMPANY, branch, id)).thenReturn(false);

        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(ResourceNotFoundException.class);

        when(branchCustomers.existsByCompanyIdAndBranchIdAndCustomerId(COMPANY, branch, id)).thenReturn(true);
        assertThat(service.getById(id).getId()).isEqualTo(id);
    }

    @Test
    @DisplayName("the company admin sees every business customer, assigned or not")
    void adminSeesUnassigned() {
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));

        assertThat(service.getById(id).getId()).isEqualTo(id);
        org.mockito.Mockito.verifyNoInteractions(branchCustomers);
    }

    @Test
    @DisplayName("a company-level user with no branch is not limited")
    void userWithoutBranchNotLimited() {
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        signedIn(Roles.BRANCH_MANAGER);
        when(homeBranches.branchOfUser(COMPANY, CALLER)).thenReturn(Optional.empty());
        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));

        assertThat(service.getById(id).getId()).isEqualTo(id);
    }

    @Test
    @DisplayName("an individual customer is not affected by branch assignment")
    void individualNotLimited() {
        branchUser();
        UUID id = UUID.randomUUID();
        Customer c = existing("C1", "9876500002");
        c.setId(id);
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(c));

        assertThat(service.getById(id).getId()).isEqualTo(id);
    }

    @Test
    @DisplayName("a branch user's customer list is narrowed; the admin's is not")
    @SuppressWarnings("unchecked")
    void listNarrowedForBranchUser() {
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(org.springframework.data.domain.Page.empty());
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        service.search(null, org.springframework.data.domain.PageRequest.of(0, 20));
        verify(homeBranches, never()).branchOfUser(any(), any());

        branchUser();
        service.search(null, org.springframework.data.domain.PageRequest.of(0, 20));
        verify(homeBranches).branchOfUser(COMPANY, CALLER);
    }

    @Test
    @DisplayName("a created role with no placement sees no customer at all, never every customer")
    @SuppressWarnings("unchecked")
    void createdRoleWithoutPlacementSeesNothing() {
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        signedIn("JYOTI_ROLE");
        when(homeBranches.branchOfUser(COMPANY, CALLER)).thenReturn(Optional.empty());
        UUID id = UUID.randomUUID();
        Customer individual = existing("C1", "9876500002");
        individual.setId(id);
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(individual));

        assertThat(service.search(null, org.springframework.data.domain.PageRequest.of(0, 20))).isEmpty();
        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class));
    }

    @Test
    @DisplayName("a created role placed at a branch is narrowed to it, like a branch user")
    void createdRolePlacedIsNarrowedToTheirBranch() {
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        signedIn("JYOTI_ROLE");
        when(homeBranches.branchOfUser(COMPANY, CALLER)).thenReturn(Optional.of(branch));
        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));
        when(branchCustomers.existsByCompanyIdAndBranchIdAndCustomerId(COMPANY, branch, id)).thenReturn(false);

        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    private void deliveryBoy(Set<String> permissions, UUID placedAt) {
        service.setHomeBranches(homeBranches, null);
        service.setBranchCustomers(branchCustomers);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "boy@legacy.test", Set.of(Roles.DELIVERY_OPERATOR), permissions, "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        when(homeBranches.branchOfUser(COMPANY, CALLER)).thenReturn(Optional.ofNullable(placedAt));
    }

    @Test
    @DisplayName("a delivery boy who may book finds his branch's business customers, and only those")
    @SuppressWarnings("unchecked")
    void bookingDeliveryBoySeesHisBranchBusinessCustomers() {
        deliveryBoy(Set.of("SHIPMENT_CREATE"), branch);
        UUID id = UUID.randomUUID();
        Customer mine = business(id);
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(java.util.List.of(mine)));
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(mine));
        when(branchCustomers.existsByCompanyIdAndBranchIdAndCustomerId(COMPANY, branch, id)).thenReturn(true);

        assertThat(service.search(null, org.springframework.data.domain.PageRequest.of(0, 8))).containsExactly(mine);
        assertThat(service.getById(id)).isSameAs(mine);

        when(branchCustomers.existsByCompanyIdAndBranchIdAndCustomerId(COMPANY, branch, id)).thenReturn(false);
        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(ResourceNotFoundException.class);

        UUID person = UUID.randomUUID();
        Customer individual = existing("C1", "9876500002");
        individual.setId(person);
        when(repository.findByIdWithinCompany(person, COMPANY)).thenReturn(Optional.of(individual));
        assertThatThrownBy(() -> service.getById(person)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("a delivery boy with no branch sees no customer; one who may not book is refused")
    @SuppressWarnings("unchecked")
    void otherDeliveryBoysSeeNoCustomer() {
        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));
        deliveryBoy(Set.of("SHIPMENT_CREATE"), null);
        assertThat(service.search(null, org.springframework.data.domain.PageRequest.of(0, 8))).isEmpty();
        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class));

        deliveryBoy(Set.of(), branch);
        assertThatThrownBy(() -> service.search(null, org.springframework.data.domain.PageRequest.of(0, 8)))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
    }

    @Test
    @DisplayName("a booking operator registers and corrects individuals, never a business account (its email is a portal login)")
    void bookingDeskKeepsToIndividuals() {
        signedIn("BOOKING_OPERATOR");
        assertThat(service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null)).getMobile()).isEqualTo("9876543210");
        assertThatThrownBy(() -> service.create(command(null, CustomerType.BUSINESS, "9876543211", null)))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);

        Customer person = existing("CUST1", "9876500000");
        person.setVersion(2L);
        when(repository.findByIdWithinCompany(person.getId(), COMPANY)).thenReturn(Optional.of(person));
        // updateWithCode asks for BUSINESS: turning an individual into a business account is refused too.
        assertThatThrownBy(() -> service.update(person.getId(), updateWithCode(null)))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);

        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));
        assertThatThrownBy(() -> service.update(id, updateWithCode(null)))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        verify(repository, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    @DisplayName("customer service withdraws an individual (their Delete), never a business account")
    void customerServiceDeactivatesIndividualsOnly() {
        signedIn("CUSTOMER_SERVICE");
        Customer person = existing("CUST1", "9876500000");
        when(repository.findByIdWithinCompany(person.getId(), COMPANY)).thenReturn(Optional.of(person));
        assertThat(service.deactivate(person.getId()).isActive()).isFalse();

        UUID id = UUID.randomUUID();
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(business(id)));
        assertThatThrownBy(() -> service.deactivate(id)).isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        assertThatThrownBy(() -> service.activate(id)).isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
    }

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "admin@legacy.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static CreateCustomerCommand command(String code, CustomerType type, String mobile, String gst) {
        return new CreateCustomerCommand(code, type, null, "Asha", null, "Shah",
                mobile, null, null, gst, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("home branch: staff choose an active branch; blank fills it from the default pickup pincode (13.2)")
    void setHomeBranch() {
        Customer c = existing("CUST9", "9800000009");
        c.setId(UUID.randomUUID());
        when(repository.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(java.util.Optional.of(c));
        var homeBranches = org.mockito.Mockito.mock(com.courier.modules.customer.domain.HomeBranchLookupPort.class);
        var addresses = org.mockito.Mockito.mock(com.courier.modules.customer.domain.CustomerAddressRepository.class);
        service.setHomeBranches(homeBranches, addresses);
        UUID pune = UUID.randomUUID();
        UUID mumbai = UUID.randomUUID();
        when(homeBranches.isActiveBranch(COMPANY, mumbai)).thenReturn(true);

        assertThat(service.setHomeBranch(c.getId(), mumbai).getHomeBranchId()).isEqualTo(mumbai);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.setHomeBranch(c.getId(), UUID.randomUUID()))
                .hasMessageContaining("active branch");

        UUID pin = UUID.randomUUID();
        var pickup = com.courier.modules.customer.domain.CustomerAddress.builder().customerId(c.getId()).pincodeId(pin)
                .defaultPickup(true).addressLine1("x").build();
        when(addresses.findAllByCustomerIdWithinCompany(c.getId(), COMPANY)).thenReturn(java.util.List.of(pickup));
        when(homeBranches.branchServingPincode(COMPANY, pin)).thenReturn(java.util.Optional.of(pune));
        assertThat(service.setHomeBranch(c.getId(), null).getHomeBranchId()).isEqualTo(pune);
    }

    private static Customer existing(String code, String mobile) {
        Customer customer = Customer.builder()
                .customerCode(code)
                .customerType(CustomerType.INDIVIDUAL)
                .firstName("Asha")
                .lastName("Shah")
                .mobile(mobile)
                .status(CustomerStatus.ACTIVE)
                .build();
        customer.setCompanyId(COMPANY);
        customer.setVersion(0L);
        return customer;
    }
}
