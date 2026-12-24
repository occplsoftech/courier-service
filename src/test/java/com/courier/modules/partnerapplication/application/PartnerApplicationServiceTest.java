package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.Department;
import com.courier.modules.company.domain.DepartmentRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.partnerapplication.domain.ApprovalDecision;
import com.courier.modules.partnerapplication.domain.ApprovalStep;
import com.courier.modules.partnerapplication.domain.AreaType;
import com.courier.modules.partnerapplication.domain.FranchiseOwnership;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.LocationTier;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApproval;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApprovalRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.RiderVehicle;
import com.courier.modules.partnerapplication.domain.ClientService;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.OnboardingStep;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStep;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStepRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PartnerApplicationServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();

    private final PartnerApplicationRepository applications = mock(PartnerApplicationRepository.class);
    private final PartnerApplicationHistoryRepository history = mock(PartnerApplicationHistoryRepository.class);
    private final CompanyUserRepository users = mock(CompanyUserRepository.class);
    private final PartnerApplicationApprovalRepository approvals = mock(PartnerApplicationApprovalRepository.class);
    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final PartnerApplicationStepRepository onboarding = mock(PartnerApplicationStepRepository.class);
    private final List<PartnerApplicationApproval> saved = new ArrayList<>();
    private final PartnerApplicationService service = new PartnerApplicationService(applications,
            mock(PartnerApplicationPincodeRepository.class), history, users, approvals, departments,
            mock(BranchRepository.class), onboarding);
    private final PartnerApplication app = new PartnerApplication();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        app.setCompanyId(COMPANY);
        app.setStatus(PartnerApplicationStatus.NEW);
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.of(app));
        when(applications.findForUpdate(ID, COMPANY)).thenReturn(Optional.of(app));
        PartnerApplicationStep terms = new PartnerApplicationStep();
        terms.setStep(OnboardingStep.COMMERCIAL_TERMS);
        terms.setCompletedAt(Instant.now());
        when(onboarding.findByApplication(any(), any())).thenReturn(List.of(terms));
        when(applications.save(any())).thenAnswer(i -> i.getArgument(0));
        when(history.save(any())).thenAnswer(i -> i.getArgument(0));
        when(approvals.save(any())).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(approvals.findByApplication(any(), any())).thenAnswer(i -> List.copyOf(saved));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    /** Signs in a staff user in the named department (or a company admin when department is null). */
    private UUID signIn(String department) {
        UUID userId = UUID.randomUUID();
        Set<String> roles = department == null ? Set.of(Roles.COMPANY_ADMIN) : Set.of(Roles.OPERATOR);
        AuthenticatedUser principal = new AuthenticatedUser(userId, COMPANY, "u@test", roles, "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        if (department != null) {
            User u = new User();
            u.setCompanyId(COMPANY);
            UUID deptId = UUID.randomUUID();
            u.setDepartmentId(deptId);
            Department d = new Department();
            d.setDepartmentName(department);
            d.setDepartmentCode(department.toUpperCase().replace(' ', '_'));
            when(users.findByIdWithinCompany(userId, COMPANY)).thenReturn(Optional.of(u));
            when(departments.findByIdWithinCompany(deptId, COMPANY)).thenReturn(Optional.of(d));
        }
        return userId;
    }

    @Test
    @DisplayName("a department name picks its approval step")
    void stepForDepartment() {
        assertThat(ApprovalStep.forDepartment("Operations")).contains(ApprovalStep.OPERATION);
        assertThat(ApprovalStep.forDepartment("IT")).contains(ApprovalStep.TECH);
        assertThat(ApprovalStep.forDepartment("Technology")).contains(ApprovalStep.TECH);
        assertThat(ApprovalStep.forDepartment("Accounts")).contains(ApprovalStep.ADMIN_LEGAL);
        assertThat(ApprovalStep.forDepartment("Legal")).contains(ApprovalStep.ADMIN_LEGAL);
        assertThat(ApprovalStep.forDepartment("Administration")).contains(ApprovalStep.ADMIN_LEGAL);
        assertThat(ApprovalStep.forDepartment("Sales")).isEmpty();
        assertThat(ApprovalStep.forDepartment("Credit")).isEmpty();
    }

    @Test
    @DisplayName("Accounts, then IT & Tech, then Operation approve; only then is the application approved")
    void threeApprovals() {
        assertThat(ApprovalStep.values()).containsExactly(ApprovalStep.ADMIN_LEGAL, ApprovalStep.TECH, ApprovalStep.OPERATION);
        signIn("Accounts");
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        signIn("IT");
        service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, "Systems ready");
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        signIn("Operations");
        var steps = service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.APPROVED, null);

        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.APPROVED);
        assertThat(steps).extracting(PartnerApplicationService.StepView::decision).containsOnly(ApprovalDecision.APPROVED);
        assertThat(steps).noneMatch(PartnerApplicationService.StepView::canDecide);
    }

    @Test
    @DisplayName("nobody approves before the commercial terms are finished, except for our own franchise or once approvals began")
    void termsFirst() {
        when(onboarding.findByApplication(any(), any())).thenReturn(List.of());
        signIn(null);
        assertThat(service.approvals(ID)).noneMatch(PartnerApplicationService.StepView::canDecide);
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null))
                .hasMessageContaining("Commercial terms");
        assertThat(saved).isEmpty();

        app.setOwnership(FranchiseOwnership.SELF);
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null);
        app.setOwnership(FranchiseOwnership.OTHER);
        service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null);
        assertThat(saved).hasSize(2);
    }

    @Test
    @DisplayName("a step waits for the one before it")
    void inOrder() {
        signIn("Operations");
        assertThat(service.approvals(ID)).noneMatch(PartnerApplicationService.StepView::canDecide);
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.APPROVED, null))
                .hasMessage("Accounts must decide before Operation.");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.REJECTED, "No"))
                .hasMessage("Accounts must decide before Operation.");
        assertThat(saved).isEmpty();
    }

    @Test
    @DisplayName("an application Operation approved under the old order still needs only the other two")
    void decidedBeforeTheOrder() {
        PartnerApplicationApproval old = new PartnerApplicationApproval();
        old.setStep(ApprovalStep.OPERATION);
        old.setDecision(ApprovalDecision.APPROVED);
        saved.add(old);
        signIn(null);
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null);
        service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.APPROVED);
    }

    @Test
    @DisplayName("a user can only decide their own department's step, once")
    void ownStepOnly() {
        signIn("Accounts");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("IT & Tech");
        var steps = service.approvals(ID);
        assertThat(steps).filteredOn(PartnerApplicationService.StepView::canDecide)
                .extracting(PartnerApplicationService.StepView::step).containsExactly(ApprovalStep.ADMIN_LEGAL);
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null);
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null))
                .hasMessageContaining("already decided");
        signIn("Sales");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a company admin can decide whichever step is next")
    void adminDecidesNext() {
        signIn(null);
        assertThat(service.approvals(ID)).filteredOn(PartnerApplicationService.StepView::canDecide)
                .extracting(PartnerApplicationService.StepView::step).containsExactly(ApprovalStep.ADMIN_LEGAL);
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null);
        assertThat(service.approvals(ID)).filteredOn(PartnerApplicationService.StepView::canDecide)
                .extracting(PartnerApplicationService.StepView::step).containsExactly(ApprovalStep.TECH);
    }

    @Test
    @DisplayName("any one step rejecting, with a reason, rejects the application")
    void rejectAtStep() {
        signIn("Legal");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.REJECTED, " "))
                .hasMessageContaining("reason");
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.REJECTED, "GST not valid");
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.REJECTED);
        signIn("IT");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null))
                .hasMessageContaining("Reopen");
    }

    @Test
    @DisplayName("staff set who owns it, the tier and one of the three types; the change is on the timeline")
    void changesDetails() {
        app.setFranchiseType(FranchiseType.FRANCHISE);
        assertThat(app.getOwnership()).isEqualTo(FranchiseOwnership.OTHER);
        // An older application may keep its type while the rest is filled in.
        service.changeDetails(ID, FranchiseOwnership.OTHER, LocationTier.TIER_1, FranchiseType.FRANCHISE);
        service.changeDetails(ID, FranchiseOwnership.SELF, LocationTier.TIER_1, FranchiseType.DELIVERY);

        assertThat(app.getOwnership()).isEqualTo(FranchiseOwnership.SELF);
        assertThat(app.getLocationTier()).isEqualTo(LocationTier.TIER_1);
        assertThat(app.getFranchiseType()).isEqualTo(FranchiseType.DELIVERY);
        ArgumentCaptor<PartnerApplicationHistory> h = ArgumentCaptor.forClass(PartnerApplicationHistory.class);
        verify(history, org.mockito.Mockito.times(2)).save(h.capture());
        assertThat(h.getAllValues().get(0).getNote()).isEqualTo("Tier 1 - Airport");
        assertThat(h.getValue().getAction()).isEqualTo(PartnerApplicationHistoryAction.DETAILS_CHANGED);
        assertThat(h.getValue().getNote()).isEqualTo("Owned by Self, Delivery franchise (PDP)");
    }

    @Test
    @DisplayName("details: an old type cannot be chosen, nothing is saved when nothing changed, and a branch fixes them")
    void detailsRefused() {
        app.setFranchiseType(FranchiseType.SUPER);
        assertThatThrownBy(() -> service.changeDetails(ID, FranchiseOwnership.OTHER, null, FranchiseType.BOOKING_COUNTER))
                .hasMessageContaining("Super, Booking or Delivery");
        service.changeDetails(ID, FranchiseOwnership.OTHER, null, FranchiseType.SUPER);
        verify(applications, never()).save(any());
        app.setBranchId(UUID.randomUUID());
        assertThatThrownBy(() -> service.changeDetails(ID, FranchiseOwnership.SELF, null, FranchiseType.SUPER))
                .hasMessageContaining("already created");
    }

    @Test
    @DisplayName("approved cannot be set by hand, and reopening a rejected application clears its decisions")
    void noManualApproval() {
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.APPROVED, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("each approved");
        app.setStatus(PartnerApplicationStatus.REJECTED);
        service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, "Reopened");
        verify(approvals).deleteByApplication(any(), any());
    }

    @Test
    @DisplayName("a status change is saved and written to the timeline with from/to")
    void changesStatus() {
        service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, "Called, interested");

        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
        ArgumentCaptor<PartnerApplicationHistory> h = ArgumentCaptor.forClass(PartnerApplicationHistory.class);
        verify(history).save(h.capture());
        assertThat(h.getValue().getAction()).isEqualTo(PartnerApplicationHistoryAction.STATUS_CHANGED);
        assertThat(h.getValue().getFromStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        assertThat(h.getValue().getToStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
        assertThat(h.getValue().getNote()).isEqualTo("Called, interested");
    }

    @Test
    @DisplayName("rejecting or putting on hold needs a reason")
    void rejectNeedsReason() {
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.REJECTED, " "))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.ON_HOLD, null))
                .isInstanceOf(BusinessRuleException.class);
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("approved is final and nothing goes back to new")
    void transitions() {
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.NEW, null)).isInstanceOf(BusinessRuleException.class);
        app.setStatus(PartnerApplicationStatus.APPROVED);
        assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, null))
                .hasMessageContaining("already approved");
        app.setStatus(PartnerApplicationStatus.REJECTED);
        service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, "Reopened");
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
    }

    @Test
    @DisplayName("another company's application is not found")
    void otherCompany() {
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("summary lists every status, zero when none")
    void summary() {
        when(applications.countByStatus(COMPANY, null)).thenReturn(List.<Object[]>of(new Object[]{PartnerApplicationStatus.NEW, 4L}));
        var counts = service.summary(null);
        assertThat(counts).hasSize(PartnerApplicationStatus.values().length);
        assertThat(counts.get(PartnerApplicationStatus.NEW)).isEqualTo(4L);
        assertThat(counts.get(PartnerApplicationStatus.APPROVED)).isZero();
    }

    @Test
    @DisplayName("export writes a header row and one row per application, newest first, capped at 20,000")
    @SuppressWarnings("unchecked")
    void export() throws Exception {
        PartnerApplication a = new PartnerApplication();
        a.setReferenceNo("PA-000001");
        a.setCreatedAt(Instant.parse("2026-12-01T20:00:00Z")); // 01:30 next day IST
        a.setOwnerName("Asha Rao");
        a.setFirmName("Rao Logistics");
        a.setMobile("9876543210");
        a.setFranchiseType(FranchiseType.BOOKING_COUNTER);
        a.setStatus(PartnerApplicationStatus.KYC_SUBMITTED);
        a.setOfficeState("Maharashtra");
        a.setOfficePincode("411001");
        a.setLogisticsExperience(true);
        a.setStaffCount(4);
        a.setLocationTier(LocationTier.TIER_3);
        a.setAreaType(AreaType.INDUSTRIAL);
        a.setShipmentsPerDay(120);
        a.setLeadSource("Friend");
        PartnerApplication b = new PartnerApplication();
        b.setReferenceNo("PA-000002");
        b.setOwnerName("Ravi");
        b.setMobile("9000000000");
        b.setStatus(PartnerApplicationStatus.NEW);
        when(applications.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(a, b)));

        byte[] file = service.export(new PartnerApplicationService.Criteria(PartnerApplicationStatus.NEW, FranchiseType.BOOKING,
                "rao", Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-31T00:00:00Z")));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            Sheet sheet = wb.getSheetAt(0);
            var head = sheet.getRow(0);
            assertThat(head.getLastCellNum()).isEqualTo((short) PartnerApplicationService.EXPORT_HEADERS.length);
            for (int i = 0; i < PartnerApplicationService.EXPORT_HEADERS.length; i++) {
                assertThat(head.getCell(i).getStringCellValue()).isEqualTo(PartnerApplicationService.EXPORT_HEADERS[i]);
            }
            assertThat(head.getCell(0).getStringCellValue()).isEqualTo("Reference No");
            assertThat(wb.getFontAt(head.getCell(0).getCellStyle().getFontIndex()).getBold()).isTrue();
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
            var row = sheet.getRow(1);
            assertThat(row.getCell(0).getStringCellValue()).isEqualTo("PA-000001");
            assertThat(row.getCell(1).getStringCellValue()).isEqualTo("2026-12-02 01:30");
            assertThat(row.getCell(2).getStringCellValue()).isEqualTo("Asha Rao");
            assertThat(row.getCell(7).getStringCellValue()).isEqualTo("Booking counter");
            assertThat(row.getCell(8).getStringCellValue()).isEqualTo("KYC submitted");
            assertThat(row.getCell(9).getStringCellValue()).isEqualTo("Maharashtra");
            assertThat(row.getCell(15).getStringCellValue()).isEqualTo("411001");
            assertThat(row.getCell(18).getStringCellValue()).isEqualTo("Yes");
            assertThat(row.getCell(29).getNumericCellValue()).isEqualTo(4.0);
            assertThat(row.getCell(33).getStringCellValue()).isEqualTo("Other");
            assertThat(row.getCell(34).getStringCellValue()).isEqualTo("Tier 3 - Industrial belt");
            assertThat(row.getCell(35).getStringCellValue()).isEqualTo("Industrial belt");
            assertThat(row.getCell(40).getNumericCellValue()).isEqualTo(120.0);
            assertThat(row.getCell(43).getStringCellValue()).isEqualTo("Friend");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("PA-000002");
        }
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        ArgumentCaptor<Specification<PartnerApplication>> spec = ArgumentCaptor.forClass(Specification.class);
        verify(applications).findAll(spec.capture(), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(20_000);
        assertThat(page.getValue().getSort().getOrderFor("createdAt").isDescending()).isTrue();
        assertThat(spec.getValue()).isNotNull();
    }

    @Test
    @DisplayName("export with no match is just the header row")
    @SuppressWarnings("unchecked")
    void exportEmpty() throws Exception {
        when(applications.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(service.export(null)))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isZero();
        }
    }

    @Test
    @DisplayName("a delivery partner or business client is approved by a status change, and that is final")
    void approvesOtherKinds() {
        for (PartnerApplicationKind kind : List.of(PartnerApplicationKind.RIDER, PartnerApplicationKind.BUSINESS_CLIENT)) {
            app.setKind(kind);
            app.setStatus(PartnerApplicationStatus.CONTACTED);
            service.changeStatus(ID, PartnerApplicationStatus.APPROVED, null);
            assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.APPROVED);
            assertThatThrownBy(() -> service.changeStatus(ID, PartnerApplicationStatus.CONTACTED, null))
                    .hasMessageContaining("already approved");
        }
    }

    @Test
    @DisplayName("franchise details and department approvals refuse the other kinds")
    void franchiseOnly() {
        signIn(null);
        app.setKind(PartnerApplicationKind.RIDER);
        assertThatThrownBy(() -> service.approvals(ID)).hasMessageContaining("delivery partner application");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null))
                .hasMessageContaining("Only franchise");
        assertThatThrownBy(() -> service.changeDetails(ID, FranchiseOwnership.SELF, null, FranchiseType.SUPER))
                .hasMessageContaining("Only franchise");
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("new applications are counted for every kind, zero when none")
    void newByKind() {
        when(applications.countNewByKind(COMPANY)).thenReturn(List.<Object[]>of(new Object[]{PartnerApplicationKind.RIDER, 3L}));
        assertThat(service.newByKind()).containsEntry(PartnerApplicationKind.RIDER, 3L)
                .containsEntry(PartnerApplicationKind.FRANCHISE, 0L).containsEntry(PartnerApplicationKind.BUSINESS_CLIENT, 0L);
    }

    @Test
    @DisplayName("the Excel file shows the rider's and the client's own answers, and no owner for them")
    @SuppressWarnings("unchecked")
    void exportOtherKinds() throws Exception {
        PartnerApplication r = new PartnerApplication();
        r.setKind(PartnerApplicationKind.RIDER);
        r.setStatus(PartnerApplicationStatus.NEW);
        r.setVehicleType(RiderVehicle.ELECTRIC);
        r.setHasDrivingLicence(false);
        PartnerApplication c = new PartnerApplication();
        c.setKind(PartnerApplicationKind.BUSINESS_CLIENT);
        c.setStatus(PartnerApplicationStatus.NEW);
        c.clientServices(Set.of(ClientService.COD, ClientService.DOCUMENT));
        c.setShipsTo("All India");
        when(applications.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(r, c)));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(service.export(null)))) {
            var rider = wb.getSheetAt(0).getRow(1);
            assertThat(rider.getCell(33).getStringCellValue()).isEmpty();
            assertThat(rider.getCell(44).getStringCellValue()).isEqualTo("Delivery partner");
            assertThat(rider.getCell(45).getStringCellValue()).isEqualTo("Electric two-wheeler");
            assertThat(rider.getCell(46).getStringCellValue()).isEqualTo("No");
            var client = wb.getSheetAt(0).getRow(2);
            assertThat(client.getCell(53).getStringCellValue()).isEqualTo("Documents, Cash on delivery");
            assertThat(client.getCell(54).getStringCellValue()).isEqualTo("All India");
        }
    }
}
