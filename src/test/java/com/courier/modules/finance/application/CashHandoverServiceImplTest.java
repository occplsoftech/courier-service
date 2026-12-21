package com.courier.modules.finance.application;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.finance.domain.CashHandover;
import com.courier.modules.finance.domain.ExpenseCategory;
import com.courier.modules.finance.domain.CashHandoverKind;
import com.courier.modules.finance.domain.CashHandoverMode;
import com.courier.modules.finance.domain.CashHandoverRepository;
import com.courier.modules.finance.domain.CashHandoverStatus;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import com.courier.modules.finance.application.event.CashHandoverEvent;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CashHandoverServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID OTHER_BRANCH = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final UUID ACCOUNTS = UUID.randomUUID();
    private static final UUID RAVI = UUID.randomUUID();
    private static final String PROOF = "https://files.example/c/cash-handover-1.jpg";
    /** 2026-11-28 11:30 IST. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    @Mock private CashHandoverRepository repository;
    @Mock private BranchDirectoryPort branchDirectory;
    @Mock private AuditService auditService;
    @Mock private FileStoragePort fileStorage;
    @Mock private ApplicationEventPublisher events;
    @Mock private WalletService wallets;
    @Mock private com.courier.modules.finance.domain.ShipmentPaymentPort shipmentPayments;

    private CashHandoverServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new CashHandoverServiceImpl(repository, new FinanceBranchScope(branchDirectory), auditService,
                fileStorage, events, wallets, shipmentPayments, CLOCK);
        CompanyContext.setCompanyId(COMPANY);
        for (UUID u : List.of(MANAGER, ACCOUNTS, RAVI)) {
            when(branchDirectory.branchOfUser(u, COMPANY)).thenReturn(Optional.of(BRANCH));
        }
        when(branchDirectory.findBranch(any(), eq(COMPANY))).thenAnswer(i -> Optional.of(
                new BranchDirectoryPort.BranchRef(i.getArgument(0), COMPANY, "B", "Branch", true)));
        when(repository.save(any(CashHandover.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signedInAs(UUID userId, String... roles) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, COMPANY, "u@test", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static CashHandoverService.SubmitCommand submit(UUID branch, String amount, LocalDate day, String proof) {
        return new CashHandoverService.SubmitCommand(branch, amount == null ? null : new BigDecimal(amount),
                CashHandoverMode.BANK_DEPOSIT, " slip 7 ", null, day, proof);
    }

    private CashHandover pendingFrom(UUID user, UUID branch) {
        CashHandover h = CashHandover.builder().branchId(branch).userId(user).amount(new BigDecimal("500"))
                .mode(CashHandoverMode.CASH).handoverDate(TODAY).proofImageUrl(PROOF).submittedAt(Instant.now(CLOCK)).build();
        h.setCompanyId(COMPANY);
        when(repository.findByIdWithinCompany(h.getId(), COMPANY)).thenReturn(Optional.of(h));
        return h;
    }

    // ------------------------------------------------------------------------------------------------ to a colleague (V234)

    private static final UUID SHAM = UUID.randomUUID();

    /** Branch managers of BRANCH, and the company-wide admins / accounts / finance users. */
    private void recipientsAre(List<UUID> managers, List<UUID> companyWide) {
        org.mockito.Mockito.lenient().when(branchDirectory.usersWithAnyRole(COMPANY, BRANCH, java.util.Set.of(Roles.BRANCH_MANAGER)))
                .thenReturn(managers);
        org.mockito.Mockito.lenient().when(branchDirectory.usersWithAnyRole(eq(COMPANY), org.mockito.ArgumentMatchers.isNull(),
                eq(java.util.Set.of(Roles.COMPANY_ADMIN, com.courier.modules.company.domain.DefaultRoleCatalog.ACCOUNTS,
                        com.courier.modules.company.domain.DefaultRoleCatalog.FINANCE_USER)))).thenReturn(companyWide);
        java.util.stream.Stream.concat(managers.stream(), companyWide.stream()).forEach(u ->
                org.mockito.Mockito.lenient().when(branchDirectory.findUser(u, COMPANY))
                        .thenReturn(Optional.of(new BranchDirectoryPort.UserRef(u, COMPANY, u.equals(SHAM) ? "Sham" : u.equals(MANAGER) ? "Manager" : "Accounts"))));
    }

    @Test
    @DisplayName("cash handed to a colleague of the branch: no proof needed; never yourself, an outsider or an expense")
    void submitsToColleague() {
        when(branchDirectory.branchOfUser(SHAM, COMPANY)).thenReturn(Optional.of(BRANCH));
        recipientsAre(List.of(SHAM, MANAGER), List.of());
        signedInAs(RAVI);
        CashHandover h = service.submit(new CashHandoverService.SubmitCommand(null, new BigDecimal("700"),
                CashHandoverMode.CASH, null, null, null, null, CashHandoverKind.HANDOVER, null, SHAM));
        assertThat(h.getToUserId()).isEqualTo(SHAM);
        assertThat(h.getUserId()).isEqualTo(RAVI);
        assertThat(h.getProofImageUrl()).isNull();
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().toUserId()).isEqualTo(SHAM);

        assertThatThrownBy(() -> service.submit(new CashHandoverService.SubmitCommand(null, new BigDecimal("1"),
                CashHandoverMode.CASH, null, null, null, null, CashHandoverKind.HANDOVER, null, RAVI)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("someone else");
        assertThatThrownBy(() -> service.submit(new CashHandoverService.SubmitCommand(null, new BigDecimal("1"),
                CashHandoverMode.CASH, null, null, null, null, CashHandoverKind.HANDOVER, null, UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("branch manager, a company admin or an accounts user");
        assertThatThrownBy(() -> service.submit(new CashHandoverService.SubmitCommand(null, new BigDecimal("1"),
                null, null, null, null, null, CashHandoverKind.EXPENSE, ExpenseCategory.PETROL, SHAM)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("expense");
    }

    @Test
    @DisplayName("only the colleague it was handed to approves it (not the manager); no wallet effect; they see it pending")
    void colleagueDecides() {
        when(branchDirectory.branchOfUser(SHAM, COMPANY)).thenReturn(Optional.of(BRANCH));
        CashHandover h = CashHandover.builder().branchId(BRANCH).userId(RAVI).toUserId(SHAM).amount(new BigDecimal("700"))
                .mode(CashHandoverMode.CASH).handoverDate(TODAY).submittedAt(Instant.now(CLOCK)).build();
        h.setCompanyId(COMPANY);
        when(repository.findByIdWithinCompany(h.getId(), COMPANY)).thenReturn(Optional.of(h));
        when(repository.findPendingForBranch(COMPANY, BRANCH)).thenReturn(List.of(h));

        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.approve(h.getId(), null)).isInstanceOf(AccessDeniedException.class);

        signedInAs(SHAM);
        assertThat(service.pending(null)).containsExactly(h);
        CashHandover approved = service.approve(h.getId(), null);
        assertThat(approved.getStatus()).isEqualTo(CashHandoverStatus.APPROVED);
        assertThat(approved.getDecidedBy()).isEqualTo(SHAM);
        org.mockito.Mockito.verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("QR/UPI booking (V235): an entry from the booking user to the company admin it was paid to; only that admin decides")
    void upiBooking() {
        UUID admin = UUID.randomUUID();
        when(branchDirectory.usersWithAnyRole(COMPANY, null, java.util.Set.of(Roles.COMPANY_ADMIN))).thenReturn(List.of(admin));
        when(branchDirectory.findUser(admin, COMPANY)).thenReturn(Optional.of(new BranchDirectoryPort.UserRef(admin, COMPANY, "Owner")));
        signedInAs(RAVI);
        assertThat(service.upiReceivers()).extracting(BranchDirectoryPort.UserRef::userId).containsExactly(admin);
        assertThatThrownBy(() -> service.requireUpiReceiver(MANAGER)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("company admin");

        CashHandover h = service.recordUpiBooking(new CashHandoverService.UpiBookingCommand(BRANCH, RAVI, admin,
                new BigDecimal("90"), "TEST_BR-000021"));
        assertThat(h.getKind()).isEqualTo(CashHandoverKind.UPI_BOOKING);
        assertThat(h.getMode()).isEqualTo(CashHandoverMode.UPI);
        assertThat(h.getUserId()).isEqualTo(RAVI);
        assertThat(h.getToUserId()).isEqualTo(admin);
        assertThat(h.getReference()).isEqualTo("TEST_BR-000021");
        assertThat(h.isPending()).isTrue();
        org.mockito.Mockito.verifyNoInteractions(wallets);

        when(repository.findByIdWithinCompany(h.getId(), COMPANY)).thenReturn(Optional.of(h));
        when(branchDirectory.branchOfUser(admin, COMPANY)).thenReturn(Optional.empty());
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.approve(h.getId(), null)).isInstanceOf(AccessDeniedException.class);
        signedInAs(admin, Roles.COMPANY_ADMIN);
        assertThat(service.approve(h.getId(), null).isApproved()).isTrue();
        org.mockito.Mockito.verifyNoInteractions(wallets);
        // V236: approving it turns the booking's pending payment PAID.
        verify(shipmentPayments).settle(COMPANY, "TEST_BR-000021", h.getId(), h.getAmount());
    }

    // ------------------------------------------------------------------------------------------------ for a shipment (V236)

    private static final String AWB = "TEST_BR-000033";

    private void due(String number, UUID branch, String amount, boolean pending, boolean cancelled) {
        when(shipmentPayments.find(COMPANY, number)).thenReturn(Optional.of(
                new com.courier.modules.finance.domain.ShipmentPaymentPort.Due(number, branch, new BigDecimal(amount), pending, cancelled)));
    }

    private static CashHandoverService.SubmitCommand forShipment(String amount, String shipment) {
        return new CashHandoverService.SubmitCommand(null, new BigDecimal(amount), CashHandoverMode.CASH, null, null, null,
                PROOF, CashHandoverKind.HANDOVER, null, null, shipment);
    }

    @Test
    @DisplayName("a handover may name a shipment whose payment is pending; approving it marks that payment paid, voiding reopens it")
    void forShipmentSettlesOnApproval() {
        due(AWB, BRANCH, "250", true, false);
        signedInAs(RAVI);
        assertThat(service.shipmentDue(null, " test_br-000033 ").amount()).isEqualByComparingTo("250");

        CashHandover h = service.submit(forShipment("250", " test_br-000033 "));
        assertThat(h.getShipmentNumber()).isEqualTo(AWB);
        verify(shipmentPayments, never()).settle(any(), any(), any(), any());

        h.setCompanyId(COMPANY);
        when(repository.findByIdWithinCompany(h.getId(), COMPANY)).thenReturn(Optional.of(h));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        service.approve(h.getId(), null);
        verify(shipmentPayments).settle(COMPANY, AWB, h.getId(), h.getAmount());
        org.mockito.Mockito.verifyNoInteractions(wallets);

        service.voidHandover(h.getId(), "wrong shipment");
        verify(shipmentPayments).unsettle(COMPANY, AWB, h.getId());
    }

    @Test
    @DisplayName("the shipment must be this branch's, pending, not cancelled, not already waiting, and the amount must cover it")
    void forShipmentRefusals() {
        signedInAs(RAVI);
        when(shipmentPayments.find(COMPANY, "NOPE")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.submit(forShipment("10", "nope"))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no counter payment");
        due("PAID1", BRANCH, "100", false, false);
        assertThatThrownBy(() -> service.submit(forShipment("100", "PAID1"))).hasMessageContaining("already paid");
        due("ELSE1", OTHER_BRANCH, "100", true, false);
        assertThatThrownBy(() -> service.submit(forShipment("100", "ELSE1"))).hasMessageContaining("another branch");
        due("CAN1", BRANCH, "100", true, true);
        assertThatThrownBy(() -> service.submit(forShipment("100", "CAN1"))).hasMessageContaining("cancelled");
        due(AWB, BRANCH, "250", true, false);
        assertThatThrownBy(() -> service.submit(forShipment("200", AWB))).hasMessageContaining("needs ₹250.00");
        when(repository.existsPendingForShipment(COMPANY, AWB)).thenReturn(true);
        assertThatThrownBy(() -> service.submit(forShipment("250", AWB))).hasMessageContaining("already waiting");
        assertThatThrownBy(() -> service.submit(new CashHandoverService.SubmitCommand(null, new BigDecimal("50"),
                null, null, "tea", null, null, CashHandoverKind.EXPENSE,
                com.courier.modules.finance.domain.ExpenseCategory.REFRESHMENTS, null, AWB)))
                .hasMessageContaining("not for a shipment");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("who you can hand cash to: the branch manager, company admins and accounts users only; you left out")
    void recipients() {
        // RAVI (an operator) and other staff are not asked for: only the managers and the company-wide desk come back.
        recipientsAre(List.of(MANAGER), List.of(ACCOUNTS, MANAGER));
        signedInAs(RAVI);
        assertThat(service.recipients(null)).extracting(r -> r.user().userId()).containsExactly(ACCOUNTS, MANAGER);
        org.mockito.Mockito.verify(branchDirectory, never()).activeUsersOfBranch(any(), any());

        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThat(service.recipients(null)).extracting(r -> r.user().userId()).containsExactly(ACCOUNTS);
        // an operator of the branch is refused as a receiver
        assertThatThrownBy(() -> service.submit(new CashHandoverService.SubmitCommand(null, new BigDecimal("1"),
                CashHandoverMode.CASH, null, null, null, null, CashHandoverKind.HANDOVER, null, RAVI)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("accounts user");
    }

    @Test
    @DisplayName("recipients mark who holds the BRANCH_MANAGER role of the branch; admins and accounts users are not marked")
    void recipientsMarkBranchManager() {
        recipientsAre(List.of(MANAGER), List.of(ACCOUNTS, MANAGER));
        signedInAs(RAVI);
        assertThat(service.recipients(null)).extracting(r -> r.user().userId(), CashHandoverService.Recipient::branchManager)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(ACCOUNTS, false), org.assertj.core.groups.Tuple.tuple(MANAGER, true));
    }

    // ------------------------------------------------------------------------------------------------ submit

    private static CashHandoverService.SubmitCommand expense(String amount, ExpenseCategory category, String remarks, String proof) {
        return new CashHandoverService.SubmitCommand(null, new BigDecimal(amount), null, null, remarks, null, proof,
                CashHandoverKind.EXPENSE, category);
    }

    private CashHandover pendingExpenseFrom(UUID user) {
        CashHandover h = CashHandover.builder().branchId(BRANCH).userId(user).amount(new BigDecimal("100"))
                .kind(CashHandoverKind.EXPENSE).expenseCategory(ExpenseCategory.PETROL)
                .mode(CashHandoverMode.CASH).handoverDate(TODAY).submittedAt(Instant.now(CLOCK)).build();
        h.setCompanyId(COMPANY);
        when(repository.findByIdWithinCompany(h.getId(), COMPANY)).thenReturn(Optional.of(h));
        return h;
    }

    @Test
    @DisplayName("an expense from cash in hand: a category, no bill needed, always CASH; stationery waits for approval")
    void submitsExpense() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        CashHandover h = service.submit(expense("100", ExpenseCategory.STATIONERY, null, null));

        assertThat(h.isExpense()).isTrue();
        assertThat(h.getExpenseCategory()).isEqualTo(ExpenseCategory.STATIONERY);
        assertThat(h.getMode()).isEqualTo(CashHandoverMode.CASH);
        assertThat(h.getProofImageUrl()).isNull();
        assertThat(h.getStatus()).isEqualTo(CashHandoverStatus.PENDING);
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().expense()).isTrue();
        assertThat(sent.getValue().expenseCategory()).isEqualTo("Stationery");
        verify(auditService, never()).record(eq(AuditAction.CASH_HANDOVER_APPROVED), any(), any(), any());
    }

    @Test
    @DisplayName("petrol / fuel and tea & refreshments are approved on the spot; no one has to approve them")
    void everydayExpensesAutoApproved() {
        signedInAs(RAVI);
        for (ExpenseCategory c : new ExpenseCategory[] {ExpenseCategory.PETROL, ExpenseCategory.REFRESHMENTS}) {
            CashHandover h = service.submit(expense("80", c, null, null));
            assertThat(h.getStatus()).isEqualTo(CashHandoverStatus.APPROVED);
            assertThat(h.getDecidedBy()).isEqualTo(RAVI);
            assertThat(h.getDecidedAt()).isNotNull();
            assertThat(h.getDecisionRemarks()).isEqualTo("Auto-approved: " + c.label());
        }
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events, times(2)).publishEvent(sent.capture());
        assertThat(sent.getAllValues()).allMatch(e -> e.status() == CashHandoverStatus.APPROVED);
        verify(auditService, times(2)).record(eq(AuditAction.CASH_HANDOVER_APPROVED), any(), any(), any());
        assertThat(ExpenseCategory.OTHER.autoApproved()).isFalse();
        assertThat(ExpenseCategory.REPAIRS.autoApproved()).isFalse();
    }

    // ------------------------------------------------------------------------------------------------ cash given (V247)

    private static final UUID ADMIN = UUID.randomUUID();

    private static CashHandoverService.GiveCommand give(UUID to, String amount, LocalDate day) {
        return new CashHandoverService.GiveCommand(null, to, new BigDecimal(amount),
                com.courier.modules.finance.domain.UpiApp.PHONEPE, " UTR123 ", "for petrol", day, null);
    }

    @Test
    @DisplayName("an admin records money sent by PhonePe: approved at once, to the user; only to an active user of the branch")
    void adminGivesCash() {
        when(branchDirectory.branchOfUser(ADMIN, COMPANY)).thenReturn(Optional.of(BRANCH));
        when(branchDirectory.activeUsersOfBranch(COMPANY, BRANCH)).thenReturn(List.of(
                new BranchDirectoryPort.UserRef(RAVI, COMPANY, "Ravi"), new BranchDirectoryPort.UserRef(ADMIN, COMPANY, "Admin")));
        signedInAs(ADMIN, Roles.COMPANY_ADMIN);

        CashHandover h = service.give(give(RAVI, "2000", null));
        assertThat(h.getKind()).isEqualTo(CashHandoverKind.CASH_GIVEN);
        assertThat(h.getUserId()).isEqualTo(ADMIN);
        assertThat(h.getToUserId()).isEqualTo(RAVI);
        assertThat(h.getStatus()).isEqualTo(CashHandoverStatus.APPROVED);
        assertThat(h.getDecidedBy()).isEqualTo(ADMIN);
        assertThat(h.getMode()).isEqualTo(CashHandoverMode.UPI);
        assertThat(h.getReference()).isEqualTo("UTR123");
        assertThat(h.getRemarks()).isEqualTo("Sent by PhonePe · for petrol");
        assertThat(h.getHandoverDate()).isEqualTo(TODAY);
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().cashGiven()).isTrue();
        assertThat(sent.getValue().toUserId()).isEqualTo(RAVI);

        assertThat(service.giveTargets(null)).extracting(BranchDirectoryPort.UserRef::userId).containsExactly(RAVI);
        assertThatThrownBy(() -> service.give(give(ADMIN, "1", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("someone else");
        assertThatThrownBy(() -> service.give(give(UUID.randomUUID(), "1", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("active user of this branch");
        assertThatThrownBy(() -> service.give(give(RAVI, "1", TODAY.plusDays(1))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> service.give(give(RAVI, "0", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("more than zero");
    }

    // ------------------------------------------------------------------------------------------------ debit from petty cash (V279)

    private static CashHandoverService.TakeCommand take(UUID from, String amount, String reason, LocalDate day) {
        return new CashHandoverService.TakeCommand(null, from, new BigDecimal(amount), reason, day);
    }

    @Test
    @DisplayName("an admin debits a user's petty cash: approved at once, a reason required, only an active user of the branch")
    void adminTakesCash() {
        when(branchDirectory.branchOfUser(ADMIN, COMPANY)).thenReturn(Optional.of(BRANCH));
        when(branchDirectory.activeUsersOfBranch(COMPANY, BRANCH)).thenReturn(List.of(
                new BranchDirectoryPort.UserRef(RAVI, COMPANY, "Ravi"), new BranchDirectoryPort.UserRef(ADMIN, COMPANY, "Admin")));
        signedInAs(ADMIN, Roles.COMPANY_ADMIN);

        CashHandover h = service.take(take(RAVI, "750.50", "  handed to Ravi by mistake, belongs to Suresh ", null));
        assertThat(h.getKind()).isEqualTo(CashHandoverKind.CASH_TAKEN);
        assertThat(h.isCashTaken()).isTrue();
        assertThat(h.getUserId()).isEqualTo(ADMIN);
        assertThat(h.getToUserId()).isEqualTo(RAVI);
        assertThat(h.getStatus()).isEqualTo(CashHandoverStatus.APPROVED);
        assertThat(h.getDecidedBy()).isEqualTo(ADMIN);
        assertThat(h.getMode()).isEqualTo(CashHandoverMode.CASH);
        assertThat(h.getAmount()).isEqualByComparingTo("750.50");
        assertThat(h.getRemarks()).isEqualTo("handed to Ravi by mistake, belongs to Suresh");
        assertThat(h.getHandoverDate()).isEqualTo(TODAY);
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().cashTaken()).isTrue();
        assertThat(sent.getValue().cashGiven()).isFalse();
        assertThat(sent.getValue().toUserId()).isEqualTo(RAVI);

        assertThatThrownBy(() -> service.take(take(RAVI, "1", "  ", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> service.take(take(ADMIN, "1", "x", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("someone else");
        assertThatThrownBy(() -> service.take(take(UUID.randomUUID(), "1", "x", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("active user of this branch");
        assertThatThrownBy(() -> service.take(take(RAVI, "1", "x", TODAY.plusDays(1))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> service.take(take(RAVI, "0", "x", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("more than zero");
    }

    @Test
    @DisplayName("only a company admin debits a user's petty cash")
    void onlyAdminTakesCash() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.take(take(RAVI, "100", "wrong user", null)))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    @DisplayName("only a company admin records money sent to a user")
    void onlyAdminGivesCash() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.give(give(RAVI, "100", null)))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(() -> service.giveTargets(null))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    @DisplayName("an expense needs a category, and Other needs a note; a handover still needs its proof")
    void expenseRules() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.submit(expense("50", null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("spent on");
        assertThatThrownBy(() -> service.submit(expense("50", ExpenseCategory.OTHER, " ", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Write what");
        assertThat(service.submit(expense("50", ExpenseCategory.OTHER, "courier bags", null)).getRemarks()).isEqualTo("courier bags");
        assertThatThrownBy(() -> service.submit(submit(null, "500", null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("proof");
    }

    @Test
    @DisplayName("a branch manager cannot approve an expense; the accounts desk or a company admin can")
    void expenseApprovers() {
        CashHandover h = pendingExpenseFrom(RAVI);
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.approve(h.getId(), null)).isInstanceOf(AccessDeniedException.class);
        signedInAs(ACCOUNTS, DefaultRoleCatalog.ACCOUNTS);
        assertThat(service.approve(h.getId(), "ok").isApproved()).isTrue();

        CashHandover own = pendingExpenseFrom(ACCOUNTS);
        assertThatThrownBy(() -> service.approve(own.getId(), null)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a delivery operator hands over their own cash with proof; it waits for approval")
    void submits() {
        signedInAs(RAVI, DefaultRoleCatalog.DELIVERY_OPERATOR);
        CashHandover h = service.submit(submit(null, "12600.50", null, PROOF));

        assertThat(h.getUserId()).isEqualTo(RAVI);
        assertThat(h.getBranchId()).isEqualTo(BRANCH);
        assertThat(h.getStatus()).isEqualTo(CashHandoverStatus.PENDING);
        assertThat(h.getAmount()).isEqualByComparingTo("12600.50");
        assertThat(h.getHandoverDate()).isEqualTo(TODAY);
        assertThat(h.getReference()).isEqualTo("slip 7");
        assertThat(h.getProofImageUrl()).isEqualTo(PROOF);
        assertThat(h.getDecidedBy()).isNull();
        verify(auditService).record(eq(AuditAction.CASH_HANDOVER_SUBMITTED), any(), any(), any());
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().status()).isEqualTo(CashHandoverStatus.PENDING);
        assertThat(sent.getValue().userId()).isEqualTo(RAVI);
        assertThat(sent.getValue().actor()).isEqualTo(RAVI);
        assertThat(sent.getValue().branchId()).isEqualTo(BRANCH);
        assertThat(sent.getValue().companyId()).isEqualTo(COMPANY);
    }

    @Test
    @DisplayName("no handover without a proof image, a positive amount and a date that is not in the future")
    void submitValidation() {
        signedInAs(RAVI, DefaultRoleCatalog.BOOKING_OPERATOR);
        assertThatThrownBy(() -> service.submit(submit(null, "100", null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("proof");
        assertThatThrownBy(() -> service.submit(submit(null, "100", null, "javascript:alert(1)")))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.submit(submit(null, "0", null, PROOF))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.submit(submit(null, "10.555", null, PROOF))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.submit(submit(null, "100", TODAY.plusDays(1), PROOF)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> service.submit(submit(OTHER_BRANCH, "100", null, PROOF)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("a proof image is stored under the company; other file types are refused")
    void uploadsProof() {
        signedInAs(RAVI, DefaultRoleCatalog.DELIVERY_OPERATOR);
        when(fileStorage.upload(any())).thenReturn(new FileStoragePort.StoredFile(PROOF, "k"));
        assertThat(service.uploadProof(new CashHandoverService.UploadProofCommand(new byte[]{1, 2}, "slip.JPG", "image/jpeg")))
                .isEqualTo(PROOF);
        ArgumentCaptor<FileStoragePort.UploadRequest> sent = ArgumentCaptor.forClass(FileStoragePort.UploadRequest.class);
        verify(fileStorage).upload(sent.capture());
        assertThat(sent.getValue().filename()).startsWith(COMPANY + "/cash-handover-").endsWith(".jpg");

        assertThatThrownBy(() -> service.uploadProof(new CashHandoverService.UploadProofCommand(new byte[]{1}, "x.pdf", "application/pdf")))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.uploadProof(new CashHandoverService.UploadProofCommand(new byte[0], "x.png", "image/png")))
                .isInstanceOf(BusinessRuleException.class);
    }

    // ------------------------------------------------------------------------------------------------ decide

    @Test
    @DisplayName("the branch manager approves after viewing the proof; a second decision is refused")
    void approves() {
        CashHandover h = pendingFrom(RAVI, BRANCH);
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        CashHandover approved = service.approve(h.getId(), " counted ");

        assertThat(approved.getStatus()).isEqualTo(CashHandoverStatus.APPROVED);
        assertThat(approved.getDecidedBy()).isEqualTo(MANAGER);
        assertThat(approved.getDecidedAt()).isEqualTo(Instant.now(CLOCK));
        assertThat(approved.getDecisionRemarks()).isEqualTo("counted");
        verify(auditService).record(eq(AuditAction.CASH_HANDOVER_APPROVED), any(), any(), any());
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().status()).isEqualTo(CashHandoverStatus.APPROVED);
        assertThat(sent.getValue().userId()).as("the approval goes back to whoever handed over").isEqualTo(RAVI);
        assertThat(sent.getValue().actor()).isEqualTo(MANAGER);
        assertThat(sent.getValue().note()).isEqualTo("counted");
        // No wallet effect (owner, 2026-12-08): an approval only settles outstanding cash.
        org.mockito.Mockito.verifyNoInteractions(wallets);
        assertThatThrownBy(() -> service.reject(h.getId(), "late")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already been approved");
    }

    @Test
    @DisplayName("the accounts desk rejects with a reason; without one it is refused")
    void rejects() {
        CashHandover h = pendingFrom(RAVI, BRANCH);
        signedInAs(ACCOUNTS, DefaultRoleCatalog.ACCOUNTS);
        assertThatThrownBy(() -> service.reject(h.getId(), "  ")).isInstanceOf(BusinessRuleException.class);
        CashHandover rejected = service.reject(h.getId(), "Slip unreadable");
        assertThat(rejected.getStatus()).isEqualTo(CashHandoverStatus.REJECTED);
        assertThat(rejected.getDecisionRemarks()).isEqualTo("Slip unreadable");
        verify(auditService).record(eq(AuditAction.CASH_HANDOVER_REJECTED), any(), any(), any());
        ArgumentCaptor<CashHandoverEvent> sent = ArgumentCaptor.forClass(CashHandoverEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().status()).isEqualTo(CashHandoverStatus.REJECTED);
        assertThat(sent.getValue().note()).isEqualTo("Slip unreadable");
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("an operator cannot approve; nobody approves their own; another branch's is not found")
    void whoDecides() {
        CashHandover ravis = pendingFrom(RAVI, BRANCH);
        UUID other = UUID.randomUUID();
        when(branchDirectory.branchOfUser(other, COMPANY)).thenReturn(Optional.of(BRANCH));
        signedInAs(other, DefaultRoleCatalog.BOOKING_OPERATOR);
        assertThatThrownBy(() -> service.approve(ravis.getId(), null)).isInstanceOf(AccessDeniedException.class);

        CashHandover managers = pendingFrom(MANAGER, BRANCH);
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.approve(managers.getId(), null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("your own");

        CashHandover elsewhere = pendingFrom(UUID.randomUUID(), OTHER_BRANCH);
        assertThatThrownBy(() -> service.approve(elsewhere.getId(), null)).isInstanceOf(ResourceNotFoundException.class);

        signedInAs(ACCOUNTS, DefaultRoleCatalog.ACCOUNTS);
        assertThat(service.approve(managers.getId(), null).isApproved())
                .as("the manager's own cash is approved by someone else").isTrue();
    }

    @Test
    @DisplayName("an approved handover is voided by whoever approved it or a company admin; a pending one cannot be voided")
    void voids() {
        CashHandover h = pendingFrom(RAVI, BRANCH);
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.voidHandover(h.getId(), "x")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Only an approved");
        service.approve(h.getId(), null);

        signedInAs(ACCOUNTS, DefaultRoleCatalog.ACCOUNTS);
        assertThatThrownBy(() -> service.voidHandover(h.getId(), "x")).isInstanceOf(AccessDeniedException.class);

        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        CashHandover voided = service.voidHandover(h.getId(), "Counted twice");
        assertThat(voided.getStatus()).isEqualTo(CashHandoverStatus.VOIDED);
        assertThat(voided.getVoidedBy()).isEqualTo(MANAGER);
        assertThat(voided.getVoidReason()).isEqualTo("Counted twice");
        verify(wallets).reverseCashHandoverCredit(eq(h.getId()),
                org.mockito.ArgumentMatchers.endsWith("voided: Counted twice"));
        verify(auditService).record(eq(AuditAction.CASH_HANDOVER_VOIDED), any(), any(), any());
    }

    // ------------------------------------------------------------------------------------------------ reads

    @Test
    @DisplayName("an operator lists and sees pending only their own; a manager sees the branch's")
    void listScope() {
        CashHandover mine = CashHandover.builder().branchId(BRANCH).userId(RAVI).amount(BigDecimal.TEN)
                .mode(CashHandoverMode.CASH).handoverDate(TODAY).proofImageUrl(PROOF).submittedAt(Instant.now(CLOCK)).build();
        CashHandover theirs = CashHandover.builder().branchId(BRANCH).userId(UUID.randomUUID()).amount(BigDecimal.ONE)
                .mode(CashHandoverMode.UPI).handoverDate(TODAY).proofImageUrl(PROOF).submittedAt(Instant.now(CLOCK)).build();
        when(repository.findForBranchBetween(COMPANY, BRANCH, TODAY, TODAY)).thenReturn(List.of(mine, theirs));
        when(repository.findPendingForBranch(COMPANY, BRANCH)).thenReturn(List.of(mine, theirs));

        signedInAs(RAVI, DefaultRoleCatalog.DELIVERY_OPERATOR);
        assertThat(service.list(null, null, null, null)).containsExactly(mine);
        assertThat(service.pending(null)).containsExactly(mine);
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        assertThat(service.list(null, null, null, null)).containsExactly(mine, theirs);
        assertThat(service.pending(null)).containsExactly(mine, theirs);
        verifyNoInteractions(auditService, events);
    }

    @Test
    @DisplayName("a window is at most 93 days and never ends before it starts")
    void window() {
        assertThatThrownBy(() -> CashHandoverServiceImpl.range(TODAY, TODAY.minusDays(1), CLOCK))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> CashHandoverServiceImpl.range(TODAY.minusDays(93), TODAY, CLOCK))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(CashHandoverServiceImpl.range(TODAY.minusDays(92), TODAY, CLOCK)).containsExactly(TODAY.minusDays(92), TODAY);
        assertThat(CashHandoverServiceImpl.range(null, null, CLOCK)).containsExactly(TODAY, TODAY);
    }
}
