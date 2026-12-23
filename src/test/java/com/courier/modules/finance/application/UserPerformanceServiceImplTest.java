package com.courier.modules.finance.application;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.finance.application.UserPerformance.Attribution;
import com.courier.modules.finance.application.UserPerformance.DetailRow;
import com.courier.modules.finance.application.UserPerformance.Metric;
import com.courier.modules.finance.application.UserPerformance.Report;
import com.courier.modules.finance.application.UserPerformance.Row;
import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.finance.domain.BranchUserActivityPort;
import com.courier.modules.finance.domain.BranchUserActivityPort.Booking;
import com.courier.modules.finance.domain.BranchUserActivityPort.Delivery;
import com.courier.modules.finance.domain.BranchUserActivityPort.PaymentKind;
import com.courier.modules.finance.domain.BranchUserActivityPort.ShipmentOwners;
import com.courier.modules.finance.domain.CashHandover;
import com.courier.modules.finance.domain.ExpenseCategory;
import com.courier.modules.finance.domain.CashHandoverKind;
import com.courier.modules.finance.domain.CashHandoverMode;
import com.courier.modules.finance.domain.CashHandoverRepository;
import com.courier.modules.finance.domain.ReferenceType;
import com.courier.modules.finance.domain.SubTransactionType;
import com.courier.modules.finance.domain.TransactionType;
import com.courier.modules.finance.domain.WalletTransaction;
import com.courier.shared.company.CompanyContext;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Window 27–28 Nov 2026, cash counted from 20 Nov. Ravi books at the counter, Suresh delivers.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserPerformanceServiceImplTest {

    private static final UUID ACCOUNTS_USER = UUID.randomUUID();

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final UUID RAVI = UUID.randomUUID();
    private static final UUID SURESH = UUID.randomUUID();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate D25 = LocalDate.of(2026, 11, 25);
    private static final LocalDate D26 = LocalDate.of(2026, 11, 26);
    private static final LocalDate D27 = LocalDate.of(2026, 11, 27);
    private static final LocalDate D28 = LocalDate.of(2026, 11, 28);

    @Mock private BranchUserActivityPort activity;
    @Mock private WalletService walletService;
    @Mock private CashHandoverRepository handovers;
    @Mock private BranchDirectoryPort branchDirectory;
    @Mock private jakarta.persistence.EntityManager entityManager;

    private UserPerformanceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new UserPerformanceServiceImpl(activity, walletService, handovers,
                new FinanceBranchScope(branchDirectory), entityManager, CLOCK);
        CompanyContext.setCompanyId(COMPANY);
        for (UUID u : List.of(MANAGER, RAVI, SURESH)) {
            when(branchDirectory.branchOfUser(u, COMPANY)).thenReturn(Optional.of(BRANCH));
        }
        Map<UUID, String> names = Map.of(MANAGER, "Meera", RAVI, "Ravi", SURESH, "Suresh");
        when(branchDirectory.findUser(any(), eq(COMPANY))).thenAnswer(i -> Optional.ofNullable(names.get(i.getArgument(0)))
                .map(n -> new BranchDirectoryPort.UserRef(i.getArgument(0), COMPANY, n)));
        when(handovers.findTrackingFrom(any())).thenReturn(List.of(java.sql.Date.valueOf("2026-11-20")));

        when(activity.counterCash(COMPANY, BRANCH, LocalDate.of(2026, 11, 20), D26))
                .thenReturn(Map.of(RAVI, new BigDecimal("1000")));
        when(activity.deliveryCash(COMPANY, BRANCH, ist(LocalDate.of(2026, 11, 20), 0), ist(D27, 0)))
                .thenReturn(Map.of(SURESH, new BigDecimal("250")));
        when(activity.bookings(eq(COMPANY), eq(BRANCH), eq(D27), eq(D28))).thenReturn(List.of(
                booking("B1", D27, RAVI, PaymentKind.PAID, "500", "CASH", true, false),
                booking("B2", D27, RAVI, PaymentKind.PAID, "300", "UPI_QR", true, false),
                booking("B3", D28, RAVI, PaymentKind.PAID, "200", "CASH", true, true),
                booking("B4", D28, RAVI, PaymentKind.TO_PAY, "400", null, false, false),
                booking("P1", D28, null, PaymentKind.CREDIT, "700", null, false, false)));
        when(activity.deliveries(eq(COMPANY), eq(BRANCH), any(), any())).thenReturn(List.of(
                // On a run again in the window, but delivered (and counted) before it: already in deliveryCash.
                new Delivery(UUID.randomUUID(), "D0", SURESH, "DRS1", ist(D27, 9), ist(D26, 15), 0, "To Pay",
                        PaymentKind.TO_PAY, new BigDecimal("250")),
                new Delivery(UUID.randomUUID(), "D1", SURESH, "DRS2", ist(D28, 9), ist(D28, 14), 1, "COD",
                        PaymentKind.COD, new BigDecimal("900")),
                new Delivery(UUID.randomUUID(), "D2", SURESH, "DRS2", ist(D28, 9), null, 0, "To Pay",
                        PaymentKind.TO_PAY, new BigDecimal("400"))));

        CashHandover voided = approved(SURESH, D28, "100");
        voided.voidWith(MANAGER, Instant.now(CLOCK), "typo");
        CashHandover rejected = handover(SURESH, D28, "300");
        rejected.reject(MANAGER, Instant.now(CLOCK), "blurry");
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), voided, rejected, handover(SURESH, D28, "700")));

        List<WalletTransaction> entries = new ArrayList<>(List.of(
                entry(TransactionType.DR, SubTransactionType.SBK, "B1", "500", RAVI),
                entry(TransactionType.DR, SubTransactionType.SBK, "B2", "300", RAVI),
                entry(TransactionType.CR, SubTransactionType.SRF, "B3", "200", MANAGER),
                entry(TransactionType.DR, SubTransactionType.COD, "D1", "900", MANAGER),
                entry(TransactionType.DR, SubTransactionType.MDB, null, "50", MANAGER),
                entry(TransactionType.CR, SubTransactionType.WRC, null, "5000", MANAGER)));
        when(walletService.searchTransactions(eq(BRANCH), any(), any())).thenReturn(new PageImpl<>(entries));
        Map<String, ShipmentOwners> owners = new HashMap<>();
        for (String n : List.of("B1", "B2", "B3")) owners.put(n, new ShipmentOwners(n, RAVI, BRANCH, null, null));
        owners.put("D1", new ShipmentOwners("D1", UUID.randomUUID(), UUID.randomUUID(), SURESH, BRANCH));
        when(activity.ownersOf(eq(COMPANY), anyCollection())).thenReturn(owners);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("an approved expense (cash spent for the branch) is shown apart from handovers and settles outstanding cash")
    void expenses() {
        CashHandover petrol = expense(RAVI, D28, "100", ExpenseCategory.PETROL);
        petrol.approve(ACCOUNTS_USER, ist(D28, 20), null);
        CashHandover tea = expense(RAVI, D28, "50", ExpenseCategory.REFRESHMENTS);
        tea.approve(ACCOUNTS_USER, ist(D28, 20), null);
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), petrol, tea, expense(SURESH, D28, "40", ExpenseCategory.STATIONERY)));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        Row ravi = row(r, RAVI);
        assertThat(ravi.handedOver()).as("expenses are not handovers").isEqualByComparingTo("500");
        assertThat(ravi.expenses()).isEqualByComparingTo("150");
        assertThat(ravi.closingOutstanding()).as("400 before, less 150 spent on petrol and tea").isEqualByComparingTo("250");
        Row suresh = row(r, SURESH);
        assertThat(suresh.expenses()).as("a pending expense is not counted yet").isEqualByComparingTo("0");
        assertThat(suresh.awaitingApproval()).isEqualByComparingTo("40");
        assertThat(r.total().expenses()).isEqualByComparingTo("150");
    }

    @Test
    @DisplayName("cash handed to a colleague (approved) leaves the giver's outstanding and joins the receiver's")
    void handedToColleague() {
        CashHandover toSuresh = approved(RAVI, D28, "300");
        CashHandover moved = CashHandover.builder().branchId(toSuresh.getBranchId()).userId(RAVI).toUserId(SURESH)
                .amount(new BigDecimal("300")).mode(toSuresh.getMode()).handoverDate(D28).submittedAt(toSuresh.getSubmittedAt()).build();
        moved.setCompanyId(COMPANY);
        moved.approve(SURESH, ist(D28, 20), null);
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), moved));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        assertThat(row(r, RAVI).closingOutstanding()).as("400 before, less 300 handed to Suresh").isEqualByComparingTo("100");
        assertThat(row(r, SURESH).closingOutstanding()).as("1150 collected, plus 300 from Ravi").isEqualByComparingTo("1450");
        assertThat(r.total().closingOutstanding()).as("cash only moved between them").isEqualByComparingTo("1550");
    }

    @Test
    @DisplayName("money an admin sent by Google Pay (V247) adds to the user's outstanding, never to the admin's; voided ones don't count")
    void cashGivenByAdmin() {
        java.util.function.Function<String, CashHandover> given = amount -> {
            CashHandover h = CashHandover.builder().branchId(BRANCH).userId(MANAGER).toUserId(RAVI)
                    .kind(CashHandoverKind.CASH_GIVEN).mode(CashHandoverMode.UPI).amount(new BigDecimal(amount))
                    .remarks("Sent by Google Pay").handoverDate(D28).submittedAt(ist(D28, 10)).build();
            h.setCompanyId(COMPANY);
            h.approve(MANAGER, ist(D28, 10), null);
            return h;
        };
        CashHandover voided = given.apply("999");
        voided.voidWith(MANAGER, ist(D28, 12), "wrong user");
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), given.apply("2000"), voided));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        assertThat(row(r, RAVI).closingOutstanding()).as("400 before, plus 2000 sent to him").isEqualByComparingTo("2400");
        assertThat(row(r, RAVI).cashGiven()).isEqualByComparingTo("2000");
        assertThat(row(r, RAVI).handedOver()).as("not a handover of his").isEqualByComparingTo("500");
        assertThat(r.rows().stream().filter(x -> MANAGER.equals(x.userId())).findFirst()
                .map(Row::closingOutstanding).orElse(BigDecimal.ZERO)).as("the admin never held it as cash")
                .isEqualByComparingTo("0");

        var details = service.details(null, D27, D28, RAVI, Metric.HANDOVERS, null);
        assertThat(details).anySatisfy(d -> {
            assertThat(d.type()).isEqualTo("CASH_GIVEN");
            assertThat(d.detail()).contains("Given by").contains("Sent by Google Pay");
        });
    }

    @Test
    @DisplayName("a debit from petty cash (V279) comes off the user's outstanding, never the admin's; a voided one puts it back")
    void cashTakenByAdmin() {
        java.util.function.Function<String, CashHandover> taken = amount -> {
            CashHandover h = CashHandover.builder().branchId(BRANCH).userId(MANAGER).toUserId(RAVI)
                    .kind(CashHandoverKind.CASH_TAKEN).mode(CashHandoverMode.CASH).amount(new BigDecimal(amount))
                    .remarks("handed to Ravi by mistake").handoverDate(D28).submittedAt(ist(D28, 10)).build();
            h.setCompanyId(COMPANY);
            h.approve(MANAGER, ist(D28, 10), null);
            return h;
        };
        CashHandover voided = taken.apply("999");
        voided.voidWith(MANAGER, ist(D28, 12), "wrong amount");
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), taken.apply("150"), voided));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        assertThat(row(r, RAVI).closingOutstanding()).as("400 before, less 150 debited").isEqualByComparingTo("250");
        assertThat(row(r, RAVI).cashTaken()).isEqualByComparingTo("150");
        assertThat(row(r, RAVI).handedOver()).as("not a handover of his").isEqualByComparingTo("500");
        assertThat(r.total().cashTaken()).isEqualByComparingTo("150");
        assertThat(r.rows().stream().filter(x -> MANAGER.equals(x.userId())).findFirst()
                .map(Row::closingOutstanding).orElse(BigDecimal.ZERO)).as("the admin's own cash is untouched")
                .isEqualByComparingTo("0");

        var details = service.details(null, D27, D28, RAVI, Metric.HANDOVERS, null);
        assertThat(details).anySatisfy(d -> {
            assertThat(d.type()).isEqualTo("CASH_TAKEN");
            assertThat(d.detail()).contains("Debited by").contains("handed to Ravi by mistake");
        });
    }

    @Test
    @DisplayName("cash handed over for a shipment whose payment was pending (V236): collected and handed over, net zero for the giver")
    void handedForShipment() {
        CashHandover forShipment = CashHandover.builder().branchId(BRANCH).userId(RAVI).toUserId(SURESH)
                .amount(new BigDecimal("250")).mode(com.courier.modules.finance.domain.CashHandoverMode.CASH)
                .shipmentNumber("TEST_BR-000033").handoverDate(D28).submittedAt(Instant.now(CLOCK)).build();
        forShipment.setCompanyId(COMPANY);
        forShipment.approve(SURESH, ist(D28, 20), null);
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), forShipment));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        assertThat(row(r, RAVI).closingOutstanding()).as("unchanged: the shipment's cash came and went").isEqualByComparingTo("400");
        assertThat(row(r, SURESH).closingOutstanding()).as("1150 collected, plus the 250 now with him").isEqualByComparingTo("1400");
    }

    @Test
    @DisplayName("QR/UPI booking paid to an admin (V235): outstanding on the booking user until the admin approves; never the admin's")
    void upiBookingOutstanding() {
        java.util.function.Function<Boolean, CashHandover> upi = (ok) -> {
            CashHandover h = CashHandover.builder().branchId(BRANCH).userId(RAVI).toUserId(MANAGER)
                    .kind(com.courier.modules.finance.domain.CashHandoverKind.UPI_BOOKING)
                    .mode(com.courier.modules.finance.domain.CashHandoverMode.UPI).amount(new BigDecimal("90"))
                    .handoverDate(D28).submittedAt(Instant.now(CLOCK)).build();
            h.setCompanyId(COMPANY);
            if (ok) h.approve(MANAGER, ist(D28, 20), null);
            return h;
        };
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), upi.apply(false)));
        Report pending = service.report(null, D27, D28, null);
        assertThat(row(pending, RAVI).closingOutstanding()).as("400 before, plus 90 by QR/UPI not yet approved").isEqualByComparingTo("490");

        when(handovers.findForBranchBetween(eq(COMPANY), eq(BRANCH), any(), eq(D28))).thenReturn(List.of(
                approved(RAVI, D26, "600"), approved(RAVI, D28, "500"), upi.apply(true)));
        Report done = service.report(null, D27, D28, null);
        assertThat(row(done, RAVI).closingOutstanding()).as("approved: settled").isEqualByComparingTo("400");
        assertThat(done.rows().stream().filter(r -> MANAGER.equals(r.userId())).findFirst()
                .map(Row::closingOutstanding).orElse(BigDecimal.ZERO)).as("the admin does not owe it").isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a manager gets a row per user with bookings, cash, deliveries, wallet debits and outstanding cash")
    void managerView() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        assertThat(r.teamView()).isTrue();
        assertThat(r.canApproveHandover()).isTrue();
        assertThat(r.attribution()).isEqualTo(Attribution.WORK);
        assertThat(r.trackingFrom()).isEqualTo(LocalDate.of(2026, 11, 20));

        Row ravi = row(r, RAVI);
        assertThat(ravi.userName()).isEqualTo("Ravi");
        assertThat(ravi.booked()).isEqualTo(4);
        assertThat(ravi.cancelled()).isEqualTo(1);
        assertThat(ravi.bookingValue()).isEqualByComparingTo("1200");
        assertThat(ravi.paidCount()).isEqualTo(2);
        assertThat(ravi.toPayCount()).isEqualTo(1);
        assertThat(ravi.counterCash()).as("a cancelled booking's cash is not counted").isEqualByComparingTo("500");
        assertThat(ravi.counterOnline()).isEqualByComparingTo("300");
        assertThat(ravi.walletDebit()).isEqualByComparingTo("800");
        assertThat(ravi.walletRefund()).isEqualByComparingTo("200");
        assertThat(ravi.walletNet()).isEqualByComparingTo("600");
        assertThat(ravi.cashCollected()).isEqualByComparingTo("500");
        assertThat(ravi.openingOutstanding()).as("1000 on the 25th, 600 handed over on the 26th").isEqualByComparingTo("400");
        assertThat(ravi.handedOver()).isEqualByComparingTo("500");
        assertThat(ravi.closingOutstanding()).isEqualByComparingTo("400");

        Row suresh = row(r, SURESH);
        assertThat(suresh.delivered()).isEqualTo(1);
        assertThat(suresh.deliveryPending()).isEqualTo(1);
        assertThat(suresh.failedAttempts()).isEqualTo(1);
        assertThat(suresh.deliveryCash()).isEqualByComparingTo("900");
        assertThat(suresh.successRate()).isEqualByComparingTo("50.0");
        assertThat(suresh.walletDebit()).as("the COD debit goes to the delivery boy, not to who entered it")
                .isEqualByComparingTo("900");
        assertThat(suresh.handedOver()).as("voided, rejected and pending handovers do not count").isEqualByComparingTo("0");
        assertThat(suresh.awaitingApproval()).isEqualByComparingTo("700");
        assertThat(ravi.awaitingApproval()).isEqualByComparingTo("0");
        assertThat(suresh.openingOutstanding()).isEqualByComparingTo("250");
        assertThat(suresh.closingOutstanding()).isEqualByComparingTo("1150");

        Row portal = r.rows().stream().filter(Row::system).findFirst().orElseThrow();
        assertThat(portal.booked()).isEqualTo(1);
        assertThat(portal.creditCount()).isEqualTo(1);
        assertThat(r.rows().get(r.rows().size() - 1).system()).as("the system row comes last").isTrue();
        assertThat(r.rows()).extracting(Row::userId).doesNotContain(MANAGER);

        assertThat(r.total().userName()).isEqualTo("Branch total");
        assertThat(r.total().cashCollected()).isEqualByComparingTo("1400");
        assertThat(r.total().closingOutstanding()).isEqualByComparingTo("1550");

        assertThat(r.reconciliation().walletDebits()).isEqualByComparingTo("1750");
        assertThat(r.reconciliation().walletCredits()).isEqualByComparingTo("5200");
        assertThat(r.reconciliation().attributedDebits()).isEqualByComparingTo("1700");
        assertThat(r.reconciliation().unattributedDebits()).isEqualByComparingTo("50");
        assertThat(r.reconciliation().attributedDebits().add(r.reconciliation().unattributedDebits()))
                .as("every debit is somewhere").isEqualByComparingTo(r.reconciliation().walletDebits());
    }

    @Test
    @DisplayName("entered-by puts the COD debit under whoever entered it")
    void enteredBy() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, Attribution.ENTERED_BY);
        assertThat(row(r, MANAGER).walletDebit()).isEqualByComparingTo("950");
        assertThat(r.reconciliation().unattributedDebits()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a booking operator sees only their own row and no branch reconciliation")
    void ownRowOnly() {
        signedInAs(RAVI, DefaultRoleCatalog.BOOKING_OPERATOR);
        Report r = service.report(null, D27, D28, null);
        assertThat(r.teamView()).isFalse();
        assertThat(r.canApproveHandover()).isFalse();
        assertThat(r.rows()).extracting(Row::userId).containsExactly(RAVI);
        assertThat(r.total().cashCollected()).isEqualByComparingTo("500");
        assertThat(r.reconciliation()).isNull();
    }

    @Test
    @DisplayName("a report loads shipments for its own days only; older cash comes as totals")
    void loadsOnlyTheWindow() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        service.report(null, D27, D28, null);
        verify(activity).bookings(COMPANY, BRANCH, D27, D28);
        verify(activity).deliveries(COMPANY, BRANCH, ist(D27, 0), ist(D28.plusDays(1), 0));
        verify(handovers).findForBranchBetween(COMPANY, BRANCH, LocalDate.of(2026, 11, 20), D28);
        verify(entityManager).setFlushMode(jakarta.persistence.FlushModeType.COMMIT);
    }

    @Test
    @DisplayName("no older cash to add when tracking starts on or after the first day; cash before it is not outstanding")
    void trackingStartsInsideTheWindow() {
        when(handovers.findTrackingFrom(any())).thenReturn(List.of(java.sql.Date.valueOf("2026-11-28")));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);
        verify(activity, never()).counterCash(any(), any(), any(), any());
        verify(activity, never()).deliveryCash(any(), any(), any(), any());
        assertThat(r.rows().stream().filter(x -> RAVI.equals(x.userId())).findFirst().orElseThrow().closingOutstanding())
                .as("the 500 taken on the 27th is before tracking; the 500 handed over on the 28th counts").isEqualByComparingTo("-500");
        assertThat(row(r, SURESH).closingOutstanding()).isEqualByComparingTo("900");
    }

    @Test
    @DisplayName("a drill-down reads only what its figure needs")
    void detailsReadOnlyTheirOwn() {
        signedInAs(RAVI, DefaultRoleCatalog.BOOKING_OPERATOR);
        service.details(null, D27, D28, RAVI, Metric.COUNTER, null);
        verify(activity).bookings(COMPANY, BRANCH, D27, D28);
        verify(activity, never()).deliveries(any(), any(), any(), any());
        verify(walletService, never()).searchTransactions(any(), any(), any());
        verify(handovers, never()).findForBranchBetween(any(), any(), any(), any());

        clearInvocations(activity);
        service.details(null, D27, D28, RAVI, Metric.DELIVERIES, null);
        verify(activity).deliveries(COMPANY, BRANCH, ist(D27, 0), ist(D28.plusDays(1), 0));
        verify(activity, never()).bookings(any(), any(), any(), any());
        verify(walletService, never()).searchTransactions(any(), any(), any());

        service.details(null, D27, D28, RAVI, Metric.HANDOVERS, null);
        verify(handovers).findForBranchBetween(COMPANY, BRANCH, D27, D28);
    }

    @Test
    @DisplayName("a delivery person is still refused the drill-downs, also those that no longer read the wallet")
    void riderRefused() {
        signedInAs(SURESH, Roles.DELIVERY_PERSON);
        for (Metric m : Metric.values()) {
            assertThatThrownBy(() -> service.details(null, D27, D28, SURESH, m, null))
                    .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        }
    }

    @Test
    @DisplayName("an online delivery is not cash in hand: only the cash To-Pay counts toward deliveryCash and outstanding")
    void onlineDeliveryNotInCashInHand() {
        when(activity.deliveryCash(any(), any(), any(), any())).thenReturn(Map.of());
        when(activity.deliveries(eq(COMPANY), eq(BRANCH), any(), any())).thenReturn(List.of(
                new Delivery(UUID.randomUUID(), "D1", SURESH, "DRS2", ist(D28, 9), ist(D28, 14), 0, "To Pay",
                        PaymentKind.TO_PAY, new BigDecimal("420"), false),
                new Delivery(UUID.randomUUID(), "D2", SURESH, "DRS2", ist(D28, 9), ist(D28, 15), 0, "To Pay",
                        PaymentKind.TO_PAY, new BigDecimal("380"), true)));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        Report r = service.report(null, D27, D28, null);

        Row suresh = row(r, SURESH);
        assertThat(suresh.deliveryCash()).isEqualByComparingTo("420");
        assertThat(suresh.delivered()).as("both are delivered").isEqualTo(2);
        assertThat(suresh.closingOutstanding()).as("the 420 cash only; the 380 paid online never reached him").isEqualByComparingTo("420");
    }

    @Test
    @DisplayName("the delivery detail row of an online delivery reads PAID_ONLINE; a cash one reads DELIVERED")
    void onlineDeliveryDetailRowIsPaidOnline() {
        when(activity.deliveries(eq(COMPANY), eq(BRANCH), any(), any())).thenReturn(List.of(
                new Delivery(UUID.randomUUID(), "D1", SURESH, "DRS2", ist(D28, 9), ist(D28, 14), 0, "To Pay",
                        PaymentKind.TO_PAY, new BigDecimal("420"), false),
                new Delivery(UUID.randomUUID(), "D2", SURESH, "DRS2", ist(D28, 9), ist(D28, 15), 0, "To Pay",
                        PaymentKind.TO_PAY, new BigDecimal("380"), true)));
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        List<DetailRow> rows = service.details(null, D27, D28, SURESH, Metric.DELIVERIES, null);
        assertThat(rows).filteredOn(d -> d.reference().equals("D1")).extracting(DetailRow::status).containsExactly("DELIVERED");
        assertThat(rows).filteredOn(d -> d.reference().equals("D2")).extracting(DetailRow::status).containsExactly("PAID_ONLINE");
    }

    @Test
    @DisplayName("drill-downs list what is behind each figure; an operator cannot read someone else's")
    void details() {
        signedInAs(MANAGER, Roles.BRANCH_MANAGER);
        List<DetailRow> counter = service.details(null, D27, D28, RAVI, Metric.COUNTER, null);
        assertThat(counter).extracting(DetailRow::reference).containsExactlyInAnyOrder("B1", "B2", "B3");
        assertThat(counter).filteredOn(d -> d.reference().equals("B3")).extracting(DetailRow::status)
                .containsExactly("CANCELLED");
        assertThat(service.details(null, D27, D28, SURESH, Metric.DELIVERIES, null))
                .extracting(DetailRow::reference).containsExactlyInAnyOrder("D1", "D2");
        assertThat(service.details(null, D27, D28, null, Metric.WALLET, null))
                .extracting(DetailRow::detail).singleElement().asString().startsWith("Manual Debit");
        assertThat(service.details(null, D27, D28, SURESH, Metric.HANDOVERS, null))
                .extracting(DetailRow::status).containsExactlyInAnyOrder("VOIDED", "REJECTED", "PENDING");
        assertThat(service.details(null, D27, D28, null, Metric.BOOKINGS, null))
                .extracting(DetailRow::reference).containsExactly("P1");

        signedInAs(RAVI, DefaultRoleCatalog.BOOKING_OPERATOR);
        assertThat(service.details(null, D27, D28, SURESH, Metric.DELIVERIES, null))
                .as("an operator's userId is always their own").isEmpty();
    }

    // ------------------------------------------------------------------------------------------------ fixtures

    private void signedInAs(UUID userId, String... roles) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, COMPANY, "u@test", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static Row row(Report r, UUID userId) {
        return r.rows().stream().filter(x -> userId.equals(x.userId())).findFirst().orElseThrow();
    }

    private static Instant ist(LocalDate day, int hour) {
        return day.atTime(hour, 0).atZone(CashHandoverServiceImpl.IST).toInstant();
    }

    private static Booking booking(String number, LocalDate day, UUID by, PaymentKind kind, String amount,
                                   String method, boolean paid, boolean cancelled) {
        BigDecimal a = new BigDecimal(amount);
        return new Booking(UUID.randomUUID(), number, day, ist(day, 10), by, cancelled ? "CANCELLED" : "BOOKED",
                cancelled, kind.name(), kind, a, BigDecimal.ONE, method, paid, paid ? a : BigDecimal.ZERO);
    }

    private static CashHandover handover(UUID user, LocalDate day, String amount) {
        return CashHandover.builder().branchId(BRANCH).userId(user).amount(new BigDecimal(amount))
                .mode(CashHandoverMode.CASH).handoverDate(day).proofImageUrl("https://files/p.jpg")
                .submittedAt(ist(day, 19)).build();
    }

    private static CashHandover expense(UUID user, LocalDate day, String amount, ExpenseCategory category) {
        return CashHandover.builder().branchId(BRANCH).userId(user).amount(new BigDecimal(amount))
                .kind(CashHandoverKind.EXPENSE).expenseCategory(category)
                .mode(CashHandoverMode.CASH).handoverDate(day).submittedAt(ist(day, 18)).build();
    }

    private static CashHandover approved(UUID user, LocalDate day, String amount) {
        CashHandover h = handover(user, day, amount);
        h.approve(MANAGER, ist(day, 20), null);
        return h;
    }

    private static WalletTransaction entry(TransactionType type, SubTransactionType sub, String shipment, String amount,
                                           UUID createdBy) {
        WalletTransaction t = WalletTransaction.builder().transactionNo("TXN" + sub + shipment)
                .transactionType(type).subTransactionType(sub).amount(new BigDecimal(amount))
                .referenceType(shipment == null ? ReferenceType.MANUAL : ReferenceType.SHIPMENT)
                .referenceId(shipment).build();
        t.setCreatedBy(createdBy);
        t.setCreatedAt(ist(D28, 11));
        return t;
    }
}
