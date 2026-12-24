package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.kyc.domain.KycProfile;
import com.courier.modules.kyc.domain.KycProfileRepository;
import com.courier.modules.kyc.domain.KycStatus;
import com.courier.modules.kyc.domain.KycSubjectType;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.ItemView;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.OnboardingResponse;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.SaveStepRequest;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.StepState;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.StepView;
import com.courier.modules.partnerapplication.domain.OnboardingStep;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApprovalRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStep;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStepRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The onboarding steps of a franchise application, from the screening call to go-live. Progress can be saved at any time
 * while a step is open; finishing needs everything the step asks for. Finishing and reopening are written to the timeline.
 */
@Service
@RequiredArgsConstructor
public class FranchiseOnboardingService {

    private final PartnerApplicationRepository applications;
    private final PartnerApplicationStepRepository steps;
    private final PartnerApplicationApprovalRepository approvals;
    private final PartnerApplicationHistoryRepository history;
    private final KycProfileRepository kycProfiles;
    private final CompanyUserRepository users;

    @Transactional(readOnly = true)
    @PreAuthorize(PartnerApplicationService.READ)
    public OnboardingResponse get(UUID id) {
        UUID companyId = PartnerApplicationService.requireCompany();
        return respond(PartnerApplicationService.franchise(applications.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("PartnerApplication", id))));
    }

    @Transactional
    @PreAuthorize(PartnerApplicationService.UPDATE)
    public OnboardingResponse save(UUID id, OnboardingStep step, SaveStepRequest r) {
        PartnerApplication a = lock(id);
        Map<OnboardingStep, PartnerApplicationStep> done = progress(a);
        applies(a, step);
        PartnerApplicationStep p = done.get(step);
        if (p != null && p.isCompleted()) {
            throw new BusinessRuleException(step.label() + " is already finished. Reopen it to change it.");
        }
        String waiting = waitingFor(a, step, done);
        if (waiting != null) {
            throw new BusinessRuleException(waiting);
        }
        Set<String> given = r.checkedItems() == null ? Set.of() : r.checkedItems();
        List<String> known = step.items().stream().map(OnboardingStep.Item::code).toList();
        if (!known.containsAll(given)) {
            throw new BusinessRuleException("The checklist of " + step.label() + " has changed. Refresh the page and try again.");
        }
        if (p == null) {
            p = new PartnerApplicationStep();
            p.setCompanyId(a.getCompanyId());
            p.setApplicationId(a.getId());
            p.setStep(step);
        }
        p.check(known.stream().filter(given::contains).toList());
        p.setScheduledAt(r.scheduledAt());
        p.setNote(r.note() == null || r.note().isBlank() ? null : r.note().trim());
        if (step == OnboardingStep.COMMERCIAL_TERMS) {
            a.setMarginPercent(r.marginPercent());
            a.setDepositAmount(r.depositAmount());
        }
        if (step == OnboardingStep.AGREEMENT) {
            if (r.agreementSignedOn() != null && r.agreementValidTill() != null
                    && !r.agreementValidTill().isAfter(r.agreementSignedOn())) {
                throw new BusinessRuleException("The agreement must end after the day it was signed.");
            }
            a.setAgreementSignedOn(r.agreementSignedOn());
            a.setAgreementValidTill(r.agreementValidTill());
        }
        if (r.complete()) {
            finish(a, step, p);
        }
        steps.save(p);
        applications.save(a);
        done.put(step, p);
        return respond(a, done);
    }

    /** Opens a finished step again, with a reason. Not while a finished step or a department's decision builds on it. */
    @Transactional
    @PreAuthorize(PartnerApplicationService.UPDATE)
    public OnboardingResponse reopen(UUID id, OnboardingStep step, String reason) {
        PartnerApplication a = lock(id);
        Map<OnboardingStep, PartnerApplicationStep> done = progress(a);
        applies(a, step);
        PartnerApplicationStep p = done.get(step);
        if (p == null || !p.isCompleted()) {
            throw new BusinessRuleException(step.label() + " is not finished yet.");
        }
        String blocked = reopenBlocker(a, step, done, decided(a));
        if (blocked != null) {
            throw new BusinessRuleException(blocked);
        }
        p.setCompletedAt(null);
        p.setCompletedBy(null);
        steps.save(p);
        record(a, PartnerApplicationHistoryAction.ONBOARDING, null, null, step.label() + " reopened: " + reason.trim());
        return respond(a, done);
    }

    private void finish(PartnerApplication a, OnboardingStep step, PartnerApplicationStep p) {
        Set<String> checked = p.checked();
        List<String> missing = new ArrayList<>(step.items().stream().filter(i -> !checked.contains(i.code()))
                .map(OnboardingStep.Item::label).toList());
        if (step == OnboardingStep.COMMERCIAL_TERMS) {
            if (a.getMarginPercent() == null) {
                missing.add("Margin (0 if none)");
            }
            if (a.getDepositAmount() == null) {
                missing.add("Deposit (0 if none)");
            }
        }
        if (step == OnboardingStep.AGREEMENT && a.getAgreementSignedOn() == null) {
            missing.add("Date the agreement was signed");
        }
        if ((step == OnboardingStep.KYC_SITE_CHECK || step == OnboardingStep.GO_LIVE) && kycStatus(a) != KycStatus.COMPLETE) {
            missing.add("The branch's KYC, approved under KYC Review");
        }
        if (!missing.isEmpty()) {
            throw new BusinessRuleException("Still to do for " + step.label() + ": " + String.join("; ", missing) + ".");
        }
        p.setCompletedAt(Instant.now());
        p.setCompletedBy(SecurityUtils.requireCurrentUser().userId());
        record(a, PartnerApplicationHistoryAction.ONBOARDING, null, null,
                step.label() + " finished" + (p.getNote() == null ? "" : ": " + p.getNote()));
        if (step == OnboardingStep.SCREENING && a.getStatus() == PartnerApplicationStatus.NEW) {
            move(a, PartnerApplicationStatus.CONTACTED);
        }
        if (step == OnboardingStep.INTERVIEW
                && (a.getStatus() == PartnerApplicationStatus.NEW || a.getStatus() == PartnerApplicationStatus.CONTACTED)) {
            move(a, PartnerApplicationStatus.SHORTLISTED);
        }
    }

    private void move(PartnerApplication a, PartnerApplicationStatus to) {
        PartnerApplicationStatus from = a.getStatus();
        a.setStatus(to);
        record(a, PartnerApplicationHistoryAction.STATUS_CHANGED, from, to, null);
    }

    /** Why the step cannot be worked on now, or null when it can. */
    private static String waitingFor(PartnerApplication a, OnboardingStep step, Map<OnboardingStep, PartnerApplicationStep> done) {
        if (a.getStatus() == PartnerApplicationStatus.REJECTED) {
            return "This application is rejected. Reopen it first.";
        }
        if (a.getStatus() == PartnerApplicationStatus.ON_HOLD) {
            return "This application is on hold. Reopen it first.";
        }
        if (step.phase() != OnboardingStep.Phase.BEFORE_APPROVAL && a.getStatus() != PartnerApplicationStatus.APPROVED) {
            return "All three departments must approve first.";
        }
        if (step.phase() == OnboardingStep.Phase.AFTER_BRANCH && a.getBranchId() == null) {
            return "Create the branch and its login first.";
        }
        List<String> before = step.requires().stream().filter(s -> s.appliesTo(a.getOwnership()) && !completed(done, s))
                .map(OnboardingStep::label).toList();
        return before.isEmpty() ? null : "Finish first: " + String.join(", ", before) + ".";
    }

    private static String reopenBlocker(PartnerApplication a, OnboardingStep step,
                                        Map<OnboardingStep, PartnerApplicationStep> done, boolean decided) {
        if (a.getStatus() == PartnerApplicationStatus.REJECTED || a.getStatus() == PartnerApplicationStatus.ON_HOLD) {
            return "Reopen the application first.";
        }
        if (step.phase() == OnboardingStep.Phase.BEFORE_APPROVAL && decided) {
            return step.label() + " cannot change once a department has decided.";
        }
        return done.keySet().stream().filter(s -> completed(done, s) && s.requires().contains(step)).findFirst()
                .map(s -> s.label() + " is already finished and builds on this step. Reopen that first.").orElse(null);
    }

    private static boolean completed(Map<OnboardingStep, PartnerApplicationStep> done, OnboardingStep step) {
        PartnerApplicationStep p = done.get(step);
        return p != null && p.isCompleted();
    }

    /** Whether the approvals must still wait for the commercial terms. Those already under way are not held up. */
    static boolean termsPending(PartnerApplication a, List<PartnerApplicationStep> progress, boolean decided) {
        return !decided && a.getStatus() != PartnerApplicationStatus.APPROVED
                && OnboardingStep.COMMERCIAL_TERMS.appliesTo(a.getOwnership())
                && progress.stream().noneMatch(p -> p.getStep() == OnboardingStep.COMMERCIAL_TERMS && p.isCompleted());
    }

    private static void applies(PartnerApplication a, OnboardingStep step) {
        if (!step.appliesTo(a.getOwnership())) {
            throw new BusinessRuleException(step.label() + " is not needed for our own franchise.");
        }
    }

    private OnboardingResponse respond(PartnerApplication a) {
        return respond(a, progress(a));
    }

    private OnboardingResponse respond(PartnerApplication a, Map<OnboardingStep, PartnerApplicationStep> done) {
        boolean decided = decided(a);
        Map<UUID, String> names = new HashMap<>();
        for (User u : users.findAllById(done.values().stream().map(PartnerApplicationStep::getCompletedBy)
                .filter(Objects::nonNull).distinct().toList())) {
            names.put(u.getId(), u.effectiveDisplayName());
        }
        List<StepView> out = OnboardingStep.stepsFor(a.getOwnership()).stream().map(s -> {
            PartnerApplicationStep p = done.get(s);
            boolean finished = completed(done, s);
            String waiting = finished ? null : waitingFor(a, s, done);
            Set<String> checked = p == null ? Set.of() : p.checked();
            return new StepView(s, s.label(), finished ? StepState.DONE : waiting == null ? StepState.READY : StepState.WAITING,
                    waiting, s.items().stream().map(i -> new ItemView(i.code(), i.label(), checked.contains(i.code()))).toList(),
                    p == null ? null : p.getScheduledAt(), p == null ? null : p.getNote(),
                    p == null ? null : p.getCompletedAt(), p == null ? null : names.get(p.getCompletedBy()),
                    finished && reopenBlocker(a, s, done, decided) == null);
        }).toList();
        return new OnboardingResponse(out, a.getMarginPercent(), a.getDepositAmount(), a.getAgreementSignedOn(),
                a.getAgreementValidTill(), kycStatus(a), termsPending(a, List.copyOf(done.values()), decided));
    }

    private boolean decided(PartnerApplication a) {
        return !approvals.findByApplication(a.getId(), a.getCompanyId()).isEmpty();
    }

    private KycStatus kycStatus(PartnerApplication a) {
        return a.getBranchId() == null ? null
                : kycProfiles.findBySubject(a.getCompanyId(), KycSubjectType.BRANCH, a.getBranchId())
                .map(KycProfile::getStatus).orElse(null);
    }

    private Map<OnboardingStep, PartnerApplicationStep> progress(PartnerApplication a) {
        Map<OnboardingStep, PartnerApplicationStep> out = new EnumMap<>(OnboardingStep.class);
        for (PartnerApplicationStep p : steps.findByApplication(a.getId(), a.getCompanyId())) {
            out.put(p.getStep(), p);
        }
        return out;
    }

    /** Locked, so terms cannot change while a department is deciding on them. */
    private PartnerApplication lock(UUID id) {
        return PartnerApplicationService.franchise(applications.findForUpdate(id, PartnerApplicationService.requireCompany())
                .orElseThrow(() -> new ResourceNotFoundException("PartnerApplication", id)));
    }

    private void record(PartnerApplication a, PartnerApplicationHistoryAction action, PartnerApplicationStatus from,
                        PartnerApplicationStatus to, String note) {
        PartnerApplicationHistory h = new PartnerApplicationHistory();
        h.setCompanyId(a.getCompanyId());
        h.setApplicationId(a.getId());
        h.setAction(action);
        h.setFromStatus(from);
        h.setToStatus(to);
        h.setNote(note == null || note.length() <= 1000 ? note : note.substring(0, 999) + "…");
        h.setChangedByUserId(SecurityUtils.getCurrentUserId().orElse(null));
        history.save(h);
    }
}
