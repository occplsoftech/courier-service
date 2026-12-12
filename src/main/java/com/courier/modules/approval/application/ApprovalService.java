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
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserRepository;
import com.courier.modules.company.domain.CompanyRoleRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Maker-checker approvals. A request copies its subject type's policy (1 to 3 steps, each a role) when raised; each
 * step is decided by a holder of that role (or the company admin, if the policy allows), never by the maker, and one
 * person decides at most one step of a request. The last approval, a rejection or the maker's cancellation runs the
 * subject's {@link ApprovalHandler} in the same transaction.
 */
@Service
public class ApprovalService {

    public static final int MAX_STEPS = 3;
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final ApprovalPolicyRepository policies;
    private final ApprovalRequestRepository requests;
    private final ApprovalDecisionRepository decisions;
    private final CompanyRoleRepository roles;
    private final UserRepository users;
    private final AuditService audit;
    private final Map<ApprovalSubjectType, ApprovalHandler> handlers = new EnumMap<>(ApprovalSubjectType.class);

    public ApprovalService(ApprovalPolicyRepository policies, ApprovalRequestRepository requests,
                           ApprovalDecisionRepository decisions, CompanyRoleRepository roles, UserRepository users,
                           AuditService audit, List<ApprovalHandler> handlerBeans) {
        this.policies = policies;
        this.requests = requests;
        this.decisions = decisions;
        this.roles = roles;
        this.users = users;
        this.audit = audit;
        for (ApprovalHandler h : handlerBeans) {
            if (handlers.put(h.type(), h) != null) throw new IllegalStateException("Two approval handlers for " + h.type());
        }
    }

    /** A policy as used: the configured one, or the default (one step, company admin). */
    public record PolicyView(ApprovalSubjectType subjectType, List<String> stepRoles, boolean adminMayDecideAnyStep,
                             boolean configured) {
    }

    public record DecisionView(int stepNo, String role, UUID deciderId, String deciderName, ApprovalDecisionType decision,
                               String comment, Instant decidedAt) {
    }

    public record RequestView(UUID id, ApprovalSubjectType subjectType, UUID subjectId, String summary, UUID makerId,
                              String makerName, ApprovalStatus status, int currentStep, List<String> stepRoles,
                              Instant raisedAt, Instant closedAt, List<DecisionView> decisions, boolean canDecide,
                              String cannotDecideReason, boolean canCancel) {
    }

    // ---- raising (called by the owning module, inside its own transaction) ----

    /**
     * Raises a request for {@code subjectId}, made by the current user. Refused while another request for the same subject
     * is still open.
     */
    @Transactional
    public ApprovalRequest raise(ApprovalSubjectType type, UUID subjectId, String summary) {
        UUID companyId = CompanyContext.requireCompanyId();
        String key = ApprovalRequest.pendingKeyOf(type, subjectId);
        if (requests.findPending(companyId, key).isPresent()) {
            throw new BusinessRuleException("This already waits for approval.");
        }
        PolicyView p = policy(companyId, type);
        ApprovalRequest r = new ApprovalRequest();
        r.setSubjectType(type);
        r.setSubjectId(subjectId);
        r.setSummary(summary.length() > 300 ? summary.substring(0, 300) : summary);
        r.setMakerId(SecurityUtils.getCurrentUserId().orElse(null));
        r.setStepRoles(String.join(",", p.stepRoles()));
        r.setAdminMayDecideAnyStep(p.adminMayDecideAnyStep());
        r.setPendingKey(key);
        ApprovalRequest saved = requests.save(r);
        audit.record(AuditAction.APPROVAL_REQUESTED, "ApprovalRequest", saved.getId(),
                Map.of("subjectType", type.name(), "subjectId", subjectId.toString(), "steps", saved.getStepRoles()));
        return saved;
    }

    // ---- deciding ----

    @Transactional
    @PreAuthorize("isAuthenticated()")
    public RequestView approve(UUID id, String comment) {
        return decide(id, ApprovalDecisionType.APPROVE, comment);
    }

    @Transactional
    @PreAuthorize("isAuthenticated()")
    public RequestView reject(UUID id, String comment) {
        if (comment == null || comment.isBlank()) throw new BusinessRuleException("Enter the reason for rejecting.");
        return decide(id, ApprovalDecisionType.REJECT, comment);
    }

    /** The maker (or the company admin) withdraws an open request. */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public RequestView cancel(UUID id) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        ApprovalRequest r = load(id);
        if (r.getStatus() != ApprovalStatus.PENDING) throw new BusinessRuleException("This is no longer waiting for approval.");
        if (!me.userId().equals(r.getMakerId()) && !me.hasRole(Roles.COMPANY_ADMIN)) {
            throw new ForbiddenException("Only the person who raised it, or the company admin, can withdraw it.");
        }
        close(r, ApprovalStatus.CANCELLED);
        handler(r).onClosedWithoutApproval(r);
        audit.record(AuditAction.APPROVAL_CANCELLED, "ApprovalRequest", r.getId(), Map.of("subjectType", r.getSubjectType().name()));
        return view(r, me);
    }

    private RequestView decide(UUID id, ApprovalDecisionType type, String comment) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        ApprovalRequest r = load(id);
        List<ApprovalDecision> made = decisions.findForRequests(r.getCompanyId(), List.of(r.getId()));
        String refusal = refusal(r, made, me.userId(), me.roles(), me.impersonated());
        if (refusal != null) throw new ForbiddenException(refusal);

        ApprovalDecision d = new ApprovalDecision();
        d.setRequestId(r.getId());
        d.setStepNo(r.getCurrentStep());
        d.setDeciderId(me.userId());
        d.setDecision(type);
        d.setComment(clean(comment, 500));
        decisions.save(d);

        Map<String, Object> details = Map.of("subjectType", r.getSubjectType().name(), "step", r.getCurrentStep());
        if (type == ApprovalDecisionType.REJECT) {
            close(r, ApprovalStatus.REJECTED);
            handler(r).onClosedWithoutApproval(r);
            audit.record(AuditAction.APPROVAL_REJECTED, "ApprovalRequest", r.getId(), details);
        } else if (r.getCurrentStep() >= r.totalSteps()) {
            close(r, ApprovalStatus.APPROVED);
            handler(r).onApproved(r);
            audit.record(AuditAction.APPROVAL_APPROVED, "ApprovalRequest", r.getId(), details);
        } else {
            r.setCurrentStep(r.getCurrentStep() + 1);
            requests.save(r);
            audit.record(AuditAction.APPROVAL_STEP_APPROVED, "ApprovalRequest", r.getId(), details);
        }
        return view(r, me);
    }

    /**
     * Why {@code userId} may not decide the request's current step, or null when they may. The rules: the request is
     * open; nobody decides in an impersonated session; the maker never decides; one person decides one step at most; the decider holds the step's role, or is the
     * company admin when the policy allows it.
     */
    static String refusal(ApprovalRequest r, List<ApprovalDecision> made, UUID userId, Set<String> userRoles,
                          boolean impersonated) {
        if (r.getStatus() != ApprovalStatus.PENDING) return "This is no longer waiting for approval.";
        if (userId == null) return "Sign in to decide.";
        if (impersonated) return "A session opened on someone's behalf can't approve; they must sign in themselves.";
        if (userId.equals(r.getMakerId())) return "You raised this, so someone else must approve it.";
        if (made.stream().anyMatch(d -> userId.equals(d.getDeciderId()))) {
            return "You already decided an earlier step; the next step needs someone else.";
        }
        String role = r.currentRole();
        if (userRoles.contains(role)) return null;
        if (r.isAdminMayDecideAnyStep() && userRoles.contains(Roles.COMPANY_ADMIN)) return null;
        return "Step %d of %d is decided by %s.".formatted(r.getCurrentStep(), r.totalSteps(), label(role));
    }

    // ---- reading ----

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Page<RequestView> search(ApprovalStatus status, ApprovalSubjectType type, Pageable page) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        Page<ApprovalRequest> found = requests.search(CompanyContext.requireCompanyId(), status, type, page);
        Map<UUID, List<ApprovalDecision>> byRequest = decisionsOf(found.getContent());
        Map<UUID, String> names = names(found.getContent(), byRequest);
        return found.map(r -> view(r, byRequest.getOrDefault(r.getId(), List.of()), names, me));
    }

    /** Open requests the current user may decide now: their inbox. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<RequestView> myInbox(Pageable page) {
        return search(ApprovalStatus.PENDING, null, page).stream().filter(RequestView::canDecide).toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public RequestView get(UUID id) {
        return view(load(id), SecurityUtils.requireCurrentUser());
    }

    /** The latest request for a subject, if any (open or closed). */
    @Transactional(readOnly = true)
    public java.util.Optional<ApprovalRequest> pendingFor(ApprovalSubjectType type, UUID subjectId) {
        return requests.findPending(CompanyContext.requireCompanyId(), ApprovalRequest.pendingKeyOf(type, subjectId));
    }

    /** True when the current user may decide the open request about this subject now (lets an approver read it). */
    @Transactional(readOnly = true)
    public boolean canDecideNow(ApprovalSubjectType type, UUID subjectId) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        return pendingFor(type, subjectId).map(r -> refusal(r, decisions.findForRequests(r.getCompanyId(), List.of(r.getId())),
                me.userId(), me.roles(), me.impersonated()) == null).orElse(false);
    }

    // ---- policies ----

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<PolicyView> policies() {
        UUID companyId = CompanyContext.requireCompanyId();
        List<PolicyView> out = new ArrayList<>();
        for (ApprovalSubjectType t : ApprovalSubjectType.values()) out.add(policy(companyId, t));
        return out;
    }

    /** Sets the steps for one subject type. Open requests keep the steps they were raised with. */
    @Transactional
    @PreAuthorize(ADMIN)
    public PolicyView setPolicy(ApprovalSubjectType type, List<String> stepRoles, boolean adminMayDecideAnyStep) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<String> steps = normalise(stepRoles);
        for (String code : steps) {
            if (!Roles.COMPANY_ADMIN.equals(code) && !roles.existsByRoleCode(code)) {
                throw new BusinessRuleException("There is no role %s in this company.".formatted(code));
            }
        }
        ApprovalPolicy p = policies.findForSubject(companyId, type).orElseGet(() -> {
            ApprovalPolicy n = new ApprovalPolicy();
            n.setSubjectType(type);
            return n;
        });
        p.setStepRoles(String.join(",", steps));
        p.setAdminMayDecideAnyStep(adminMayDecideAnyStep);
        policies.save(p);
        audit.record(AuditAction.APPROVAL_POLICY_UPDATED, "ApprovalPolicy", p.getId(),
                Map.of("subjectType", type.name(), "steps", p.getStepRoles(), "adminMayDecideAnyStep", adminMayDecideAnyStep));
        return new PolicyView(type, steps, adminMayDecideAnyStep, true);
    }

    /** 1 to 3 distinct role codes, upper-cased. */
    static List<String> normalise(List<String> stepRoles) {
        if (stepRoles == null) throw new BusinessRuleException("Choose who approves each step.");
        List<String> steps = stepRoles.stream().filter(s -> s != null && !s.isBlank())
                .map(s -> s.trim().toUpperCase(Locale.ROOT)).toList();
        if (steps.isEmpty() || steps.size() > MAX_STEPS) {
            throw new BusinessRuleException("An approval has 1 to %d steps.".formatted(MAX_STEPS));
        }
        if (new LinkedHashSet<>(steps).size() != steps.size()) {
            throw new BusinessRuleException("Each step needs a different role.");
        }
        return steps;
    }

    private PolicyView policy(UUID companyId, ApprovalSubjectType type) {
        return policies.findForSubject(companyId, type)
                .map(p -> new PolicyView(type, List.of(p.getStepRoles().split(",")), p.isAdminMayDecideAnyStep(), true))
                .orElseGet(() -> new PolicyView(type, List.of(Roles.COMPANY_ADMIN), true, false));
    }

    // ---- helpers ----

    private ApprovalRequest load(UUID id) {
        return requests.findForUpdate(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalRequest", id));
    }

    private void close(ApprovalRequest r, ApprovalStatus status) {
        r.setStatus(status);
        r.setClosedAt(Instant.now());
        r.setPendingKey(null);
        requests.save(r);
    }

    private ApprovalHandler handler(ApprovalRequest r) {
        ApprovalHandler h = handlers.get(r.getSubjectType());
        if (h == null) throw new IllegalStateException("No approval handler for " + r.getSubjectType());
        return h;
    }

    private RequestView view(ApprovalRequest r, AuthenticatedUser me) {
        Map<UUID, List<ApprovalDecision>> byRequest = decisionsOf(List.of(r));
        return view(r, byRequest.getOrDefault(r.getId(), List.of()), names(List.of(r), byRequest), me);
    }

    private RequestView view(ApprovalRequest r, List<ApprovalDecision> made, Map<UUID, String> names, AuthenticatedUser me) {
        List<String> steps = r.steps();
        List<DecisionView> dv = made.stream().map(d -> new DecisionView(d.getStepNo(),
                d.getStepNo() <= steps.size() ? steps.get(d.getStepNo() - 1) : null, d.getDeciderId(),
                names.get(d.getDeciderId()), d.getDecision(), d.getComment(), d.getCreatedAt())).toList();
        String refusal = refusal(r, made, me.userId(), me.roles(), me.impersonated());
        boolean canCancel = r.getStatus() == ApprovalStatus.PENDING
                && (me.userId().equals(r.getMakerId()) || me.hasRole(Roles.COMPANY_ADMIN));
        return new RequestView(r.getId(), r.getSubjectType(), r.getSubjectId(), r.getSummary(), r.getMakerId(),
                names.get(r.getMakerId()), r.getStatus(), r.getCurrentStep(), steps, r.getCreatedAt(), r.getClosedAt(),
                dv, refusal == null, r.getStatus() == ApprovalStatus.PENDING ? refusal : null, canCancel);
    }

    private Map<UUID, List<ApprovalDecision>> decisionsOf(List<ApprovalRequest> rs) {
        if (rs.isEmpty()) return Map.of();
        return decisions.findForRequests(rs.get(0).getCompanyId(), rs.stream().map(ApprovalRequest::getId).toList())
                .stream().collect(Collectors.groupingBy(ApprovalDecision::getRequestId));
    }

    private Map<UUID, String> names(List<ApprovalRequest> rs, Map<UUID, List<ApprovalDecision>> byRequest) {
        Set<UUID> ids = new HashSet<>();
        rs.forEach(r -> { if (r.getMakerId() != null) ids.add(r.getMakerId()); });
        byRequest.values().forEach(l -> l.forEach(d -> ids.add(d.getDeciderId())));
        if (ids.isEmpty()) return Map.of();
        return users.findAllById(ids).stream().collect(Collectors.toMap(User::getId, User::displayName, (a, b) -> a));
    }

    private static String label(String roleCode) {
        String s = roleCode.replace('_', ' ').toLowerCase(Locale.ROOT);
        return "the " + s;
    }

    private static String clean(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
