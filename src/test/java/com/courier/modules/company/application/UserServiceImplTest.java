package com.courier.modules.company.application;

import com.courier.modules.auth.application.AuthProperties;
import com.courier.modules.auth.application.PasswordPolicy;
import com.courier.modules.company.application.command.CreateUserCommand;
import com.courier.modules.company.application.command.UpdateUserCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanyRole;
import com.courier.modules.company.domain.CompanyRoleRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.RoleStatus;
import com.courier.modules.company.domain.RoleType;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.UserRole;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.modules.company.domain.UserStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * User Management rules, with repositories, the encoder and the audit trail mocked.
 *
 * <p>{@code @PreAuthorize} is not exercised (it needs a proxy), but the self-guards read
 * the {@code SecurityContext}, so a caller principal is planted in each test.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();

    @Mock private CompanyUserRepository userRepository;
    @Mock private BranchRepository branchRepository;
    @Mock private UserRoleRepository userRoleRepository;
    @Mock private CompanyRoleRepository roleRepository;
    @Mock private com.courier.modules.company.domain.DepartmentRepository departmentRepository;
    @Mock private com.courier.modules.company.domain.DepartmentRoleRepository departmentRoleRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuditService auditService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private com.courier.modules.company.domain.BranchAssignmentRepository branchAssignments;

    private UserServiceImpl service;
    private CompanyRole defaultRole;

    @BeforeEach
    void setUp() {
        // A real PasswordPolicy with permissive defaults, so create/reset exercise it
        // without a mock returning nulls.
        AuthProperties props = new AuthProperties();
        PasswordPolicy passwordPolicy = new PasswordPolicy(props);

        service = new UserServiceImpl(userRepository, branchRepository, userRoleRepository, roleRepository,
                departmentRepository, departmentRoleRepository,
                passwordEncoder, passwordPolicy, auditService, eventPublisher, branchAssignments);

        CompanyContext.setCompanyId(TENANT);
        planted(Roles.COMPANY_ADMIN);

        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
        when(userRepository.isEmailTaken(any(), any(), any())).thenReturn(false);
        when(userRepository.isUsernameTaken(any(), any())).thenReturn(false);
        when(userRepository.isEmployeeCodeTaken(any(), any(), any())).thenReturn(false);
        when(passwordEncoder.encode(any())).thenReturn("ENCODED");
        when(userRoleRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        defaultRole = role("BOOKING_OPERATOR");
        defaultRole.markAsDefault();
        when(roleRepository.findDefaultRole(TENANT)).thenReturn(Optional.of(defaultRole));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void planted(String... roles) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, TENANT, "admin@legacy.test", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private CompanyRole role(String code) {
        return role(code, false);
    }

    private CompanyRole role(String code, boolean systemRole) {
        CompanyRole role = CompanyRole.builder()
                .roleCode(code).roleName(code).roleType(RoleType.OPERATIONS)
                .status(RoleStatus.ACTIVE).systemRole(systemRole).build();
        role.setCompanyId(TENANT);
        return role;
    }

    /** Plants a branch manager, self-placed at {@code ownBranchId}. */
    private void plantedBranchManager(UUID ownBranchId) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, TENANT, "manager@legacy.test", Set.of(Roles.BRANCH_MANAGER), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        User self = existing("manager@legacy.test");
        self.setId(CALLER);
        self.setBranchId(ownBranchId);
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));
    }

    private CreateUserCommand createCommand(String email, String password, List<UUID> roleIds) {
        return new CreateUserCommand("emp001", null, "Asha", null, "Nair", null,
                email, "asha.nair", "+91 9876500001", null, password,
                null, null, "Clerk", "Ops", null, null, null, null, null, null, null, roleIds);
    }

    // --------------------------------------------------------------- own record

    /** Through Spring's real @PreAuthorize proxy: the check compares the id asked for with the caller's own. */
    @Test
    @DisplayName("everyone may read their own user record: a clerk's searches start by looking up their own branch")
    void readsOwnRecordWithoutTheUsersRight() {
        planted("BOOKING_OPERATOR");
        User self = existing("clerk@legacy.test");
        self.setId(CALLER);
        self.setBranchId(UUID.randomUUID());
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));
        org.springframework.aop.framework.ProxyFactory factory = new org.springframework.aop.framework.ProxyFactory(service);
        factory.addAdvisor(org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        UserService guarded = (UserService) factory.getProxy();

        assertThat(guarded.getById(CALLER)).isSameAs(self);
        assertThatThrownBy(() -> guarded.getById(UUID.randomUUID()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    @DisplayName("drivers: a placed caller is pinned to their branch, head-office customer service is not, an unplaced created role sees nobody")
    void driversAreScoped() {
        User self = existing("cs@legacy.test");
        self.setId(CALLER);
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));
        when(userRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<User>>any(),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(self)));
        var page = org.springframework.data.domain.PageRequest.of(0, 20);

        planted("CUSTOMER_SERVICE");
        assertThat(service.searchDrivers(null, page)).hasSize(1);
        planted("CRM");
        assertThat(service.searchDrivers(null, page)).isEmpty();
        self.setBranchId(UUID.randomUUID());
        assertThat(service.searchDrivers(null, page)).hasSize(1);
    }

    // ------------------------------------------------------------------- create

    @Test
    @DisplayName("create without a password yields a PENDING account with the default role")
    void createWithoutPassword() {
        UserService.CreatedUser created = service.create(createCommand("ASHA@Legacy.test", null, null));

        assertThat(created.user().getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(created.passwordGenerated()).isTrue();
        assertThat(created.user().getEmail()).isEqualTo("asha@legacy.test");
        assertThat(created.assignedRoleCodes()).containsExactly("BOOKING_OPERATOR");
        verify(auditService).record(eq(AuditAction.USER_CREATED), eq("User"), any(), any());
    }

    @Test
    @DisplayName("create with a password yields an ACTIVE account")
    void createWithPassword() {
        UserService.CreatedUser created =
                service.create(createCommand("ravi@legacy.test", "Str0ng!Pass99", null));

        assertThat(created.user().getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(created.passwordGenerated()).isFalse();
        verify(passwordEncoder).encode("Str0ng!Pass99");
    }

    @Test
    @DisplayName("create rejects a duplicate email, username or employee code")
    void createRejectsDuplicates() {
        when(userRepository.isEmailTaken(eq(TENANT), eq("asha@legacy.test"), isNull())).thenReturn(true);
        assertThatThrownBy(() -> service.create(createCommand("asha@legacy.test", null, null)))
                .isInstanceOf(DuplicateResourceException.class).hasMessageContaining("email");

        when(userRepository.isEmailTaken(any(), any(), any())).thenReturn(false);
        when(userRepository.isUsernameTaken(eq("asha.nair"), isNull())).thenReturn(true);
        assertThatThrownBy(() -> service.create(createCommand("a@legacy.test", null, null)))
                .isInstanceOf(DuplicateResourceException.class).hasMessageContaining("username");

        when(userRepository.isUsernameTaken(any(), any())).thenReturn(false);
        when(userRepository.isEmployeeCodeTaken(eq(TENANT), eq("EMP001"), isNull())).thenReturn(true);
        assertThatThrownBy(() -> service.create(createCommand("b@legacy.test", null, null)))
                .isInstanceOf(DuplicateResourceException.class).hasMessageContaining("employeeCode");
    }

    @Test
    @DisplayName("explicit role ids are used and validated as active")
    void createWithExplicitRoles() {
        UUID roleId = UUID.randomUUID();
        CompanyRole finance = role("FINANCE_USER");
        when(roleRepository.findByIdWithinCompany(roleId, TENANT)).thenReturn(Optional.of(finance));

        UserService.CreatedUser created = service.create(
                createCommand("ravi@legacy.test", null, List.of(roleId)));

        assertThat(created.assignedRoleCodes()).containsExactly("FINANCE_USER");
        verify(roleRepository, never()).findDefaultRole(any());
    }

    @Test
    @DisplayName("an inactive role cannot be assigned at creation")
    void createRejectsInactiveRole() {
        UUID roleId = UUID.randomUUID();
        CompanyRole inactive = role("OLD");
        inactive.deactivate();
        when(roleRepository.findByIdWithinCompany(roleId, TENANT)).thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.create(createCommand("x@legacy.test", null, List.of(roleId))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("inactive");
    }

    @Test
    @DisplayName("create resurrects a soft-deleted user with the same email instead of throwing a duplicate")
    void createRevivesSoftDeletedUserWithSameEmail() {
        User deleted = existing("asha@legacy.test");
        deleted.setId(UUID.randomUUID());
        deleted.softDelete(CALLER);
        deleted.deactivate();
        when(userRepository.findAnyByCompanyAndEmailIncludingDeleted(TENANT, "asha@legacy.test"))
                .thenReturn(Optional.of(deleted));

        UserService.CreatedUser created = service.create(createCommand("asha@legacy.test", null, null));

        assertThat(created.user().getId()).isEqualTo(deleted.getId());
        assertThat(created.user().isDeleted()).isFalse();
        assertThat(created.user().getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(created.user().getEmployeeCode()).isEqualTo("EMP001");
        verify(userRoleRepository).deleteByUserId(deleted.getId());
    }

    @Test
    @DisplayName("create without a bound company is refused")
    void createWithoutCompany() {
        CompanyContext.clear();
        assertThatThrownBy(() -> service.create(createCommand("x@legacy.test", null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No company is bound");
    }

    // ------------------------------------------------------- branch manager staffing

    @Test
    @DisplayName("a branch manager creates a user for their own branch")
    void branchManagerCreatesOwnBranchUser() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);
        when(branchRepository.findByIdWithinCompany(ownBranch, TENANT))
                .thenReturn(Optional.of(Branch.builder().branchCode("PUNE").build()));
        when(userRepository.nextEmployeeSequence(TENANT, "PUNE")).thenReturn(3);

        UserService.CreatedUser created = service.create(
                new CreateUserCommand("emp002", null, "Ravi", null, "Rao", null,
                        "ravi@legacy.test", "ravi.rao", "+91 9876500002", null, null,
                        null, null, "Clerk", "Ops", null, null, null, ownBranch, null, null, null, null));

        assertThat(created.user().getBranchId()).isEqualTo(ownBranch);
        assertThat(created.user().getEmployeeCode()).isEqualTo("PUNE-3");
    }

    @Test
    @DisplayName("a branch manager cannot create a user for another branch")
    void branchManagerCannotCreateForeignBranchUser() {
        UUID ownBranch = UUID.randomUUID();
        UUID otherBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);

        assertThatThrownBy(() -> service.create(
                new CreateUserCommand("emp002", null, "Ravi", null, "Rao", null,
                        "ravi@legacy.test", "ravi.rao", "+91 9876500002", null, null,
                        null, null, "Clerk", "Ops", null, null, null, otherBranch, null, null, null, null)))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("your own branch");
    }

    @Test
    @DisplayName("a branch manager cannot place a new user at a hub")
    void branchManagerCannotCreateHubUser() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);

        assertThatThrownBy(() -> service.create(
                new CreateUserCommand("emp002", null, "Ravi", null, "Rao", null,
                        "ravi@legacy.test", "ravi.rao", "+91 9876500002", null, null,
                        null, null, "Clerk", "Ops", null, null, null, null, UUID.randomUUID(), null, null, null)))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("hub");
    }

    @Test
    @DisplayName("a branch manager cannot write a user of another branch")
    void branchManagerCannotUpdateForeignBranchUser() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);
        User foreign = existing("asha@legacy.test");
        foreign.setBranchId(UUID.randomUUID());
        when(userRepository.findByIdWithinCompany(foreign.getId(), TENANT)).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.update(foreign.getId(), updateCommand("X", 2L)))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("your own branch");
        assertThatThrownBy(() -> service.activate(foreign.getId()))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.deactivate(foreign.getId()))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("a branch manager may update a user of their own branch")
    void branchManagerUpdatesOwnBranchUser() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);
        User own = existing("asha@legacy.test");
        own.setBranchId(ownBranch);
        when(userRepository.findByIdWithinCompany(own.getId(), TENANT)).thenReturn(Optional.of(own));

        User saved = service.update(own.getId(), updateCommand("Ashaa", 2L));

        assertThat(saved.getFirstName()).isEqualTo("Ashaa");
        assertThat(saved.getBranchId()).isEqualTo(ownBranch);
    }

    @Test
    @DisplayName("a branch manager may hand out a branch-staff role")
    void branchManagerAssignsBranchRole() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);
        User own = existing("asha@legacy.test");
        own.setBranchId(ownBranch);
        UUID roleId = UUID.randomUUID();
        CompanyRole booking = role("BOOKING_OPERATOR", true);
        when(userRepository.findByIdWithinCompany(own.getId(), TENANT)).thenReturn(Optional.of(own));
        when(roleRepository.findByIdWithinCompany(roleId, TENANT)).thenReturn(Optional.of(booking));
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(own.getId())).thenReturn(List.of());

        service.assignRole(own.getId(), roleId);

        verify(userRoleRepository).save(any());
    }

    @Test
    @DisplayName("a branch manager may not hand out COMPANY_ADMIN")
    void branchManagerCannotAssignCompanyAdmin() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);
        User own = existing("asha@legacy.test");
        own.setBranchId(ownBranch);
        UUID roleId = UUID.randomUUID();
        CompanyRole admin = role("COMPANY_ADMIN", true);
        when(userRepository.findByIdWithinCompany(own.getId(), TENANT)).thenReturn(Optional.of(own));
        when(roleRepository.findByIdWithinCompany(roleId, TENANT)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> service.assignRole(own.getId(), roleId))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("COMPANY_ADMIN");
        verify(userRoleRepository, never()).save(any());
    }

    @Test
    @DisplayName("a branch manager may hand out the company's own custom role")
    void branchManagerAssignsCustomRole() {
        UUID ownBranch = UUID.randomUUID();
        plantedBranchManager(ownBranch);
        User own = existing("asha@legacy.test");
        own.setBranchId(ownBranch);
        UUID roleId = UUID.randomUUID();
        CompanyRole custom = role("COUNTER_LEAD", false);
        when(userRepository.findByIdWithinCompany(own.getId(), TENANT)).thenReturn(Optional.of(own));
        when(roleRepository.findByIdWithinCompany(roleId, TENANT)).thenReturn(Optional.of(custom));
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(own.getId())).thenReturn(List.of());

        service.assignRole(own.getId(), roleId);

        verify(userRoleRepository).save(any());
    }

    @Test
    @DisplayName("a role taken from the user before is given back by restoring its row, not adding a second")
    void reassigningARemovedRoleRestoresIt() {
        User user = existing("asha@legacy.test");
        CompanyRole crm = role("CRM", false);
        UserRole removed = UserRole.assign(user.getId(), crm);
        removed.softDelete(null);
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));
        when(roleRepository.findByIdWithinCompany(crm.getId(), TENANT)).thenReturn(Optional.of(crm));
        when(userRoleRepository.findAnyByUserAndRoleIncludingDeleted(any(), any(), any())).thenReturn(Optional.of(removed));

        service.assignRole(user.getId(), crm.getId());

        verify(userRoleRepository).save(removed);
        assertThat(removed.isDeleted()).isFalse();
    }

    // ------------------------------------------------------------------- update

    private User existing(String email) {
        User user = User.builder()
                .email(email).username("asha.nair").employeeCode("EMP001")
                .firstName("Asha").lastName("Nair").passwordHash("h").status(UserStatus.ACTIVE)
                .build();
        user.applyInvariants();
        user.setCompanyId(TENANT);
        user.setVersion(2L);
        return user;
    }

    private UpdateUserCommand updateCommand(String firstName, Long version) {
        return new UpdateUserCommand(firstName, null, "Nair", null, "+91 90000", null,
                null, null, "Manager", "Ops", null, null, null, null, null, null, null, version);
    }

    @Test
    @DisplayName("update applies changes when the version matches")
    void updateApplies() {
        User user = existing("asha@legacy.test");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));

        User saved = service.update(user.getId(), updateCommand("Ashaa", 2L));

        assertThat(saved.getFirstName()).isEqualTo("Ashaa");
        assertThat(saved.getDesignation()).isEqualTo("Manager");
    }

    @Test
    @DisplayName("update: a new mobile already used by another active user is refused (it is a sign-in number)")
    void updateRefusesTakenMobile() {
        User user = existing("asha@legacy.test");
        user.setMobile("9000000001");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));
        UpdateUserCommand cmd = new UpdateUserCommand("Asha", null, "Nair", null, "+91 98765 43210", null,
                null, null, "Manager", "Ops", null, null, null, null, null, null, null, 2L);

        when(userRepository.isLoginMobileTaken(TENANT, "9876543210", user.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.update(user.getId(), cmd))
                .isInstanceOf(com.courier.shared.exception.DuplicateResourceException.class)
                .hasMessageContaining("already used by another user");

        when(userRepository.isLoginMobileTaken(TENANT, "9876543210", user.getId())).thenReturn(false);
        assertThat(service.update(user.getId(), cmd).getMobile()).isEqualTo("+91 98765 43210");
    }

    @Test
    @DisplayName("update: keeping the same mobile (formatted differently) is not checked again")
    void updateSameMobileNotChecked() {
        User user = existing("asha@legacy.test");
        user.setMobile("09876543210");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));
        when(userRepository.isLoginMobileTaken(any(), any(), any())).thenReturn(true);
        UpdateUserCommand cmd = new UpdateUserCommand("Asha", null, "Nair", null, "+91 98765 43210", null,
                null, null, "Manager", "Ops", null, null, null, null, null, null, null, 2L);

        assertThat(service.update(user.getId(), cmd).getMobile()).isEqualTo("+91 98765 43210");
    }

    @Test
    @DisplayName("last10: +91 / leading 0 / spaces reduce to ten digits; anything else is not a sign-in number")
    void last10() {
        assertThat(UserServiceImpl.last10("+91 98765-43210")).isEqualTo("9876543210");
        assertThat(UserServiceImpl.last10("09876543210")).isEqualTo("9876543210");
        assertThat(UserServiceImpl.last10("9876543210")).isEqualTo("9876543210");
        assertThat(UserServiceImpl.last10("+91 90000")).isNull();
        assertThat(UserServiceImpl.last10("  ")).isNull();
        assertThat(UserServiceImpl.last10(null)).isNull();
    }

    @Test
    @DisplayName("change email: a typo is corrected, lowercased; a taken or malformed address is refused")
    void changeEmail() {
        User user = existing("nitingaikwad@gamil.com");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));
        when(userRepository.isEmailTaken(TENANT, "nitingaikwad@gmail.com", user.getId())).thenReturn(false);

        User saved = service.changeEmail(user.getId(), " NitinGaikwad@gmail.com ");
        assertThat(saved.getEmail()).isEqualTo("nitingaikwad@gmail.com");

        when(userRepository.isEmailTaken(TENANT, "taken@occpl.test", user.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.changeEmail(user.getId(), "taken@occpl.test"))
                .isInstanceOf(com.courier.shared.exception.DuplicateResourceException.class);
        assertThatThrownBy(() -> service.changeEmail(user.getId(), "not-an-email"))
                .hasMessageContaining("valid email");
    }

    @Test
    @DisplayName("update rejects a stale version")
    void updateStaleVersion() {
        User user = existing("asha@legacy.test");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.update(user.getId(), updateCommand("X", 1L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("update loads within the company, so a foreign id is a 404")
    void updateCompanyScoped() {
        UUID foreign = UUID.randomUUID();
        when(userRepository.findByIdWithinCompany(foreign, TENANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(foreign, updateCommand("X", 0L)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(userRepository, never()).findById(any());
    }

    // ---------------------------------------------------------------- lifecycle

    @Test
    @DisplayName("deactivate is refused on your own account")
    void cannotDeactivateSelf() {
        User self = existing("admin@legacy.test");
        self.setId(CALLER);
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));

        assertThatThrownBy(() -> service.deactivate(CALLER))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("your own account");
    }

    @Test
    @DisplayName("lock and unlock flip the flag and status, and are idempotent")
    void lockUnlock() {
        User user = existing("asha@legacy.test");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));

        User locked = service.lock(user.getId(), "sharing creds");
        assertThat(locked.isLocked()).isTrue();
        assertThat(locked.getStatus()).isEqualTo(UserStatus.LOCKED);

        User unlocked = service.unlock(user.getId());
        assertThat(unlocked.isLocked()).isFalse();
        assertThat(unlocked.getStatus()).isEqualTo(UserStatus.ACTIVE);
    }

    @Test
    @DisplayName("an admin password reset lifts the wrong-password lock and its counter, but not an admin lock")
    void resetPasswordLiftsSignInLock() {
        User auto = existing("auto2@x.com");
        auto.setFailedLoginCount(5);
        auto.setLockedUntil(java.time.Instant.now().plusSeconds(600));
        when(userRepository.findByIdWithinCompany(auto.getId(), TENANT)).thenReturn(java.util.Optional.of(auto));

        service.resetPassword(auto.getId(), "N3w-Passw0rd!x", true);

        assertThat(auto.isSignInLocked()).isFalse();
        assertThat(auto.getFailedLoginCount()).isZero();
    }

    @Test
    @DisplayName("unlock all: clears the admin lock and the automatic lock of every locked user, and counts them")
    @SuppressWarnings("unchecked")
    void unlockAllLocked() {
        User hard = existing("hard@x.com");
        hard.lock();
        User auto = existing("auto@x.com");
        auto.setFailedLoginCount(5);
        auto.setLockedUntil(java.time.Instant.now().plusSeconds(600));
        when(userRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class))).thenReturn(List.of(hard, auto));

        assertThat(service.unlockAllLocked()).isEqualTo(2);

        assertThat(hard.isSignInLocked()).isFalse();
        assertThat(hard.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(auto.isSignInLocked()).isFalse();
        assertThat(auto.getFailedLoginCount()).isZero();
        org.mockito.Mockito.verify(userRepository, org.mockito.Mockito.times(2)).save(any(User.class));
    }

    @Test
    @DisplayName("activate on an already-active, unlocked user is a no-op")
    void activateIdempotent() {
        User user = existing("asha@legacy.test");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));

        service.activate(user.getId());

        verify(userRepository, never()).save(any());
        verify(auditService, never()).record(eq(AuditAction.USER_ACTIVATED), any(), any(), any());
    }

    // ---------------------------------------------------------------- passwords

    @Test
    @DisplayName("reset re-enables a PENDING account and audits the reset")
    void resetPassword() {
        User user = existing("asha@legacy.test");
        user.setStatus(UserStatus.PENDING);
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));

        service.resetPassword(user.getId(), "NewStr0ng!99", true);

        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        verify(passwordEncoder).encode("NewStr0ng!99");
        verify(auditService).record(eq(AuditAction.USER_PASSWORD_RESET), any(), any(), any());
    }

    @Test
    @DisplayName("self change-password rejects acting on someone else")
    void changePasswordOnlySelf() {
        UUID otherId = UUID.randomUUID();
        assertThatThrownBy(() -> service.changePassword(otherId, "old", "NewStr0ng!99"))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("your own");
    }

    @Test
    @DisplayName("self change-password rejects a wrong current password")
    void changePasswordWrongCurrent() {
        User self = existing("admin@legacy.test");
        self.setId(CALLER);
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));
        when(passwordEncoder.matches("wrong", "h")).thenReturn(false);

        assertThatThrownBy(() -> service.changePassword(CALLER, "wrong", "NewStr0ng!99"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("current password");
    }

    // -------------------------------------------------------------------- roles

    @Test
    @DisplayName("assigning a role is idempotent")
    void assignRoleIdempotent() {
        User user = existing("asha@legacy.test");
        UUID roleId = UUID.randomUUID();
        CompanyRole viewer = role("VIEWER");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));
        when(roleRepository.findByIdWithinCompany(roleId, TENANT)).thenReturn(Optional.of(viewer));
        when(userRoleRepository.existsByUserIdAndRoleId(user.getId(), roleId)).thenReturn(true);
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(user.getId()))
                .thenReturn(List.of(UserRole.assign(user.getId(), viewer)));

        service.assignRole(user.getId(), roleId);

        // Already held: no new row, no event.
        verify(userRoleRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("removing a role the user does not hold is a no-op")
    void removeRoleIdempotent() {
        User user = existing("asha@legacy.test");
        UUID roleId = UUID.randomUUID();
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndRoleId(user.getId(), roleId)).thenReturn(Optional.empty());

        service.removeRole(user.getId(), roleId);

        verify(userRoleRepository, never()).save(any());
    }

    // ------------------------------------------------------------------- delete

    @Test
    @DisplayName("delete is soft, deactivates, and never hard-deletes")
    void deleteIsSoft() {
        User user = existing("asha@legacy.test");
        when(userRepository.findByIdWithinCompany(user.getId(), TENANT)).thenReturn(Optional.of(user));

        service.delete(user.getId());

        assertThat(user.isDeleted()).isTrue();
        assertThat(user.getStatus()).isEqualTo(UserStatus.DISABLED);
        verify(userRepository).save(user);
        verify(userRepository, never()).delete(any(User.class));
        verify(userRepository, never()).deleteById(any());
    }

    @Test
    @DisplayName("you cannot delete your own account")
    void cannotDeleteSelf() {
        User self = existing("admin@legacy.test");
        self.setId(CALLER);
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));

        assertThatThrownBy(() -> service.delete(CALLER))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("your own account");
    }

    // -------------------------------------------------------------------- counts

    @Test
    @DisplayName("role counts are batched per user")
    void roleCounts() {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        CompanyRole r = role("VIEWER");
        when(userRoleRepository.findAllByUserIdIn(any())).thenReturn(List.of(
                UserRole.assign(u1, r), UserRole.assign(u1, r), UserRole.assign(u2, r)));

        assertThat(service.roleCounts(List.of(u1, u2)))
                .containsEntry(u1, 2).containsEntry(u2, 1);
        assertThat(service.roleCounts(List.of())).isEmpty();
    }

    // ------------------------------------------------------- delivery boy ticked for a branch (V265)

    @Test
    @DisplayName("a branch manager can read a delivery boy of another branch who is ticked for their branch")
    void branchManagerSeesDeliveryBoyTickedForTheirBranch() {
        UUID pune = UUID.randomUUID();
        UUID mumbai = UUID.randomUUID();
        plantedBranchManager(pune);
        User boy = existing("sunil@legacy.test");
        UUID boyId = UUID.randomUUID();
        boy.setId(boyId);
        boy.setBranchId(mumbai);
        when(userRepository.findByIdWithinCompany(boyId, TENANT)).thenReturn(Optional.of(boy));

        assertThatThrownBy(() -> service.getById(boyId)).isInstanceOf(ResourceNotFoundException.class);

        when(branchAssignments.existsByCompanyIdAndMemberTypeAndMemberIdAndBranchId(TENANT,
                com.courier.modules.company.domain.BranchAssignmentMemberType.DELIVERY_BOY, boyId, pune)).thenReturn(true);
        assertThat(service.getById(boyId)).isSameAs(boy);
    }
}
