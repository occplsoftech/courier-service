package com.courier.modules.approval.application;

import com.courier.modules.approval.domain.ApprovalDecision;
import com.courier.modules.approval.domain.ApprovalDecisionRepository;
import com.courier.modules.approval.domain.ApprovalDecisionType;
import com.courier.modules.approval.domain.ApprovalPolicy;
import com.courier.modules.approval.domain.ApprovalPolicyRepository;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalRequestRepository;
import com.courier.modules.approval.domain.ApprovalStatus;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.modules.auth.domain.UserRepository;
import com.courier.modules.company.domain.CompanyRoleRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApprovalServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MAKER = UUID.randomUUID();
    private static final UUID ACCOUNTANT = UUID.randomUUID();
    private static final UUID FINANCE_HEAD = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();

    private final ApprovalPolicyRepository policies = mock(ApprovalPolicyRepository.class);
    private final ApprovalRequestRepository requests = mock(ApprovalRequestRepository.class);
    private final ApprovalDecisionRepository decisions = mock(ApprovalDecisionRepository.class);
    private final CompanyRoleRepository roles = mock(CompanyRoleRepository.class);
    private final List<ApprovalDecision> made = new ArrayList<>();
    private final List<String> outcomes = new ArrayList<>();
    private ApprovalService service;
    private ApprovalRequest saved;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        ApprovalHandler handler = new ApprovalHandler() {
            public ApprovalSubjectType type() { return ApprovalSubjectType.PARTNER_BANK; }
            public void onApproved(ApprovalRequest r) { outcomes.add("approved"); }
            public void onClosedWithoutApproval(ApprovalRequest r) { outcomes.add("closed"); }
        };
        service = new ApprovalService(policies, requests, decisions, roles, mock(UserRepository.class),
                mock(AuditService.class), List.of(handler));
        when(requests.save(any())).thenAnswer(i -> {
            ApprovalRequest r = i.getArgument(0);
            if (r.getCompanyId() == null) r.setCompanyId(COMPANY);
            saved = r;
            return r;
        });
        when(requests.findPending(eq(COMPANY), anyString())).thenAnswer(i ->
                saved != null && i.getArgument(1).equals(saved.getPendingKey()) ? Optional.of(saved) : Optional.empty());
        when(requests.findForUpdate(any(), eq(COMPANY))).thenAnswer(i -> Optional.ofNullable(saved));
        when(decisions.findForRequests(eq(COMPANY), anyCollection())).thenAnswer(i -> List.copyOf(made));
        when(decisions.save(any())).thenAnswer(i -> {
            ApprovalDecision d = i.getArgument(0);
            d.setCompanyId(COMPANY);
            made.add(d);
            return d;
        });
        when(roles.existsByRoleCode(anyString())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void as(UUID user, boolean impersonated, String... roleCodes) {
        AuthenticatedUser p = new AuthenticatedUser(user, COMPANY, "u@test", Set.of(roleCodes), Set.of(), "jti", impersonated);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private static void as(UUID user, String... roleCodes) {
        as(user, false, roleCodes);
    }

    private void twoStepPolicy(boolean adminAnyStep) {
        ApprovalPolicy p = new ApprovalPolicy();
        p.setSubjectType(ApprovalSubjectType.PARTNER_BANK);
        p.setStepRoles("ACCOUNTS,FINANCE_USER");
        p.setAdminMayDecideAnyStep(adminAnyStep);
        when(policies.findForSubject(COMPANY, ApprovalSubjectType.PARTNER_BANK)).thenReturn(Optional.of(p));
    }

    private ApprovalRequest raise() {
        as(MAKER, Roles.COMPANY_ADMIN);
        return service.raise(ApprovalSubjectType.PARTNER_BANK, UUID.randomUUID(), "Bank for X");
    }

    @Test
    void withNoPolicyOneCompanyAdminStepDecidesAndTheMakerNeverDoes() {
        ApprovalRequest r = raise();
        assertThat(r.steps()).containsExactly(Roles.COMPANY_ADMIN);
        assertThatThrownBy(() -> service.approve(r.getId(), null)).isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("someone else");
        as(ADMIN, Roles.COMPANY_ADMIN);
        service.approve(r.getId(), "ok");
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(saved.getPendingKey()).isNull();
        assertThat(outcomes).containsExactly("approved");
    }

    @Test
    void twoStepsNeedTheirRolesAndTwoDifferentPeople() {
        twoStepPolicy(false);
        ApprovalRequest r = raise();
        as(FINANCE_HEAD, "FINANCE_USER");
        assertThatThrownBy(() -> service.approve(r.getId(), null)).hasMessageContaining("Step 1 of 2");
        as(ADMIN, Roles.COMPANY_ADMIN);   // admin override switched off
        assertThatThrownBy(() -> service.approve(r.getId(), null)).isInstanceOf(ForbiddenException.class);

        as(ACCOUNTANT, "ACCOUNTS", "FINANCE_USER");
        service.approve(r.getId(), null);
        assertThat(saved.getCurrentStep()).isEqualTo(2);
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(outcomes).isEmpty();
        assertThatThrownBy(() -> service.approve(r.getId(), null)).hasMessageContaining("already decided");

        as(FINANCE_HEAD, "FINANCE_USER");
        service.approve(r.getId(), null);
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(made).extracting(ApprovalDecision::getDeciderId).containsExactly(ACCOUNTANT, FINANCE_HEAD);
        assertThat(outcomes).containsExactly("approved");
    }

    @Test
    void theAdminMayDecideAnyStepWhenAllowedButStillOnlyOne() {
        twoStepPolicy(true);
        ApprovalRequest r = raise();
        as(ADMIN, Roles.COMPANY_ADMIN);
        service.approve(r.getId(), null);
        assertThatThrownBy(() -> service.approve(r.getId(), null)).hasMessageContaining("already decided");
    }

    @Test
    void aRejectionNeedsAReasonClosesTheRequestAndUndoesTheChange() {
        ApprovalRequest r = raise();
        as(ADMIN, Roles.COMPANY_ADMIN);
        assertThatThrownBy(() -> service.reject(r.getId(), " ")).isInstanceOf(BusinessRuleException.class);
        service.reject(r.getId(), "Wrong IFSC");
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(made.get(0).getDecision()).isEqualTo(ApprovalDecisionType.REJECT);
        assertThat(outcomes).containsExactly("closed");
        assertThatThrownBy(() -> service.approve(r.getId(), null)).hasMessageContaining("no longer waiting");
    }

    @Test
    void anImpersonatedSessionCannotApprove() {
        ApprovalRequest r = raise();
        as(ADMIN, true, Roles.COMPANY_ADMIN);
        assertThatThrownBy(() -> service.approve(r.getId(), null)).hasMessageContaining("sign in themselves");
    }

    @Test
    void oneOpenRequestPerSubjectAndTheMakerCanWithdrawIt() {
        ApprovalRequest r = raise();
        assertThatThrownBy(() -> service.raise(ApprovalSubjectType.PARTNER_BANK, r.getSubjectId(), "again"))
                .hasMessageContaining("already waits");
        as(ACCOUNTANT, "ACCOUNTS");
        assertThatThrownBy(() -> service.cancel(r.getId())).isInstanceOf(ForbiddenException.class);
        as(MAKER, "ACCOUNTS");
        service.cancel(r.getId());
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(outcomes).containsExactly("closed");
    }

    @Test
    void aPolicyChangeDoesNotMoveAnOpenRequest() {
        ApprovalRequest r = raise();
        twoStepPolicy(true);
        assertThat(r.steps()).containsExactly(Roles.COMPANY_ADMIN);
    }

    @Test
    void policiesHaveOneToThreeDistinctRoles() {
        assertThat(ApprovalService.normalise(List.of(" accounts ", "FINANCE_USER"))).containsExactly("ACCOUNTS", "FINANCE_USER");
        assertThatThrownBy(() -> ApprovalService.normalise(List.of())).hasMessageContaining("1 to 3");
        assertThatThrownBy(() -> ApprovalService.normalise(List.of("A", "B", "C", "D"))).hasMessageContaining("1 to 3");
        assertThatThrownBy(() -> ApprovalService.normalise(List.of("A", "a"))).hasMessageContaining("different role");
    }
}
