package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.Department;
import com.courier.modules.company.domain.DepartmentRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.partnerapplication.domain.ApprovalDecision;
import com.courier.modules.partnerapplication.domain.ApprovalStep;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApproval;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApprovalRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    private final List<PartnerApplicationApproval> saved = new ArrayList<>();
    private final PartnerApplicationService service = new PartnerApplicationService(applications,
            mock(PartnerApplicationPincodeRepository.class), history, users, approvals, departments);
    private final PartnerApplication app = new PartnerApplication();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        app.setCompanyId(COMPANY);
        app.setStatus(PartnerApplicationStatus.NEW);
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.of(app));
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
    @DisplayName("the application is approved only after all three departments approve")
    void threeApprovals() {
        signIn("Operations");
        service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.APPROVED, null);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        signIn("IT");
        service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, "Systems ready");
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        signIn("Accounts");
        var steps = service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null);

        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.APPROVED);
        assertThat(steps).extracting(PartnerApplicationService.StepView::decision).containsOnly(ApprovalDecision.APPROVED);
        assertThat(steps).noneMatch(PartnerApplicationService.StepView::canDecide);
    }

    @Test
    @DisplayName("a user can only decide their own department's step, once")
    void ownStepOnly() {
        signIn("Operations");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Tech / IT");
        var steps = service.approvals(ID);
        assertThat(steps).filteredOn(PartnerApplicationService.StepView::canDecide)
                .extracting(PartnerApplicationService.StepView::step).containsExactly(ApprovalStep.OPERATION);
        service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.APPROVED, null);
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.APPROVED, null))
                .hasMessageContaining("already decided");
        signIn("Sales");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.APPROVED, null))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a company admin can decide any step")
    void adminDecidesAny() {
        signIn(null);
        assertThat(service.approvals(ID)).allMatch(PartnerApplicationService.StepView::canDecide);
        service.decide(ID, ApprovalStep.TECH, ApprovalDecision.APPROVED, null);
        assertThat(saved).extracting(PartnerApplicationApproval::getStep).containsExactly(ApprovalStep.TECH);
    }

    @Test
    @DisplayName("any one step rejecting, with a reason, rejects the application")
    void rejectAtStep() {
        signIn("Legal");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.REJECTED, " "))
                .hasMessageContaining("reason");
        service.decide(ID, ApprovalStep.ADMIN_LEGAL, ApprovalDecision.REJECTED, "GST not valid");
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.REJECTED);
        signIn("Operations");
        assertThatThrownBy(() -> service.decide(ID, ApprovalStep.OPERATION, ApprovalDecision.APPROVED, null))
                .hasMessageContaining("Reopen");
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
        when(applications.countByStatus(COMPANY)).thenReturn(List.<Object[]>of(new Object[]{PartnerApplicationStatus.NEW, 4L}));
        var counts = service.summary();
        assertThat(counts).hasSize(PartnerApplicationStatus.values().length);
        assertThat(counts.get(PartnerApplicationStatus.NEW)).isEqualTo(4L);
        assertThat(counts.get(PartnerApplicationStatus.APPROVED)).isZero();
    }
}
