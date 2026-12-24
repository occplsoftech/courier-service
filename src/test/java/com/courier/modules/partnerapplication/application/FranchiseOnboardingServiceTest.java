package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.kyc.domain.KycProfile;
import com.courier.modules.kyc.domain.KycProfileRepository;
import com.courier.modules.kyc.domain.KycStatus;
import com.courier.modules.kyc.domain.KycSubjectType;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.OnboardingResponse;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.SaveStepRequest;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.StepState;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos.StepView;
import com.courier.modules.partnerapplication.domain.FranchiseOwnership;
import com.courier.modules.partnerapplication.domain.OnboardingStep;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApproval;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApprovalRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStep;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStepRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FranchiseOnboardingServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    private final PartnerApplicationRepository applications = mock(PartnerApplicationRepository.class);
    private final PartnerApplicationStepRepository steps = mock(PartnerApplicationStepRepository.class);
    private final PartnerApplicationApprovalRepository approvals = mock(PartnerApplicationApprovalRepository.class);
    private final PartnerApplicationHistoryRepository history = mock(PartnerApplicationHistoryRepository.class);
    private final KycProfileRepository kyc = mock(KycProfileRepository.class);
    private final FranchiseOnboardingService service = new FranchiseOnboardingService(applications, steps, approvals, history,
            kyc, mock(CompanyUserRepository.class));
    private final PartnerApplication app = new PartnerApplication();
    private final List<PartnerApplicationStep> rows = new ArrayList<>();
    private final List<PartnerApplicationHistory> timeline = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser me = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(me, null, me.authorities()));
        app.setCompanyId(COMPANY);
        app.setStatus(PartnerApplicationStatus.NEW);
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.of(app));
        when(applications.findForUpdate(ID, COMPANY)).thenReturn(Optional.of(app));
        when(steps.findByApplication(any(), any())).thenAnswer(i -> List.copyOf(rows));
        when(steps.save(any())).thenAnswer(i -> {
            if (!rows.contains(i.<PartnerApplicationStep>getArgument(0))) {
                rows.add(i.getArgument(0));
            }
            return i.getArgument(0);
        });
        when(history.save(any())).thenAnswer(i -> {
            timeline.add(i.getArgument(0));
            return i.getArgument(0);
        });
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static SaveStepRequest full(OnboardingStep step, boolean complete) {
        return new SaveStepRequest(step.items().stream().map(OnboardingStep.Item::code).collect(Collectors.toSet()), null, null,
                new BigDecimal("12.5"), new BigDecimal("50000"), LocalDate.of(2026, 12, 20), LocalDate.of(2027, 12, 19), complete);
    }

    private OnboardingResponse finish(OnboardingStep step) {
        return service.save(ID, step, full(step, true));
    }

    private static StepView view(OnboardingResponse r, OnboardingStep step) {
        return r.steps().stream().filter(s -> s.step() == step).findFirst().orElseThrow();
    }

    private void approvedWithBranch(KycStatus status) {
        app.setStatus(PartnerApplicationStatus.APPROVED);
        app.setBranchId(BRANCH);
        KycProfile p = new KycProfile();
        p.setStatus(status);
        when(kyc.findBySubject(COMPANY, KycSubjectType.BRANCH, BRANCH)).thenReturn(Optional.of(p));
    }

    @Test
    @DisplayName("screening, interview and terms open one after another, and move the application on")
    void beforeApproval() {
        assertThatThrownBy(() -> finish(OnboardingStep.INTERVIEW)).hasMessageContaining("Finish first: Screening call");
        finish(OnboardingStep.SCREENING);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.CONTACTED);
        OnboardingResponse r = finish(OnboardingStep.INTERVIEW);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.SHORTLISTED);
        assertThat(r.termsPending()).isTrue();
        assertThat(view(r, OnboardingStep.COMMERCIAL_TERMS).state()).isEqualTo(StepState.READY);
        r = finish(OnboardingStep.COMMERCIAL_TERMS);
        assertThat(r.termsPending()).isFalse();
        assertThat(r.marginPercent()).isEqualByComparingTo("12.5");
        assertThat(view(r, OnboardingStep.AGREEMENT).waitingFor()).contains("All three departments");
        assertThat(timeline).extracting(PartnerApplicationHistory::getNote).contains("Screening call finished");
    }

    @Test
    @DisplayName("a status already further on is not moved back")
    void statusKept() {
        app.setStatus(PartnerApplicationStatus.KYC_SUBMITTED);
        finish(OnboardingStep.SCREENING);
        finish(OnboardingStep.INTERVIEW);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.KYC_SUBMITTED);
    }

    @Test
    @DisplayName("progress is saved without finishing; finishing says what is missing")
    void partial() {
        var some = new SaveStepRequest(Set.of("HUB_FIT"), null, " Call again ", null, null, null, null, false);
        StepView v = view(service.save(ID, OnboardingStep.SCREENING, some), OnboardingStep.SCREENING);
        assertThat(v.state()).isEqualTo(StepState.READY);
        assertThat(v.note()).isEqualTo("Call again");
        assertThat(v.items()).filteredOn(i -> i.checked()).extracting(i -> i.code()).containsExactly("HUB_FIT");
        assertThat(timeline).isEmpty();

        var early = new SaveStepRequest(Set.of("HUB_FIT"), null, null, null, null, null, null, true);
        assertThatThrownBy(() -> service.save(ID, OnboardingStep.SCREENING, early))
                .hasMessageContaining("Form answers checked").hasMessageNotContaining("hub can serve");
        var unknown = new SaveStepRequest(Set.of("NOPE"), null, null, null, null, null, null, false);
        assertThatThrownBy(() -> service.save(ID, OnboardingStep.SCREENING, unknown)).hasMessageContaining("Refresh");
    }

    @Test
    @DisplayName("terms need a margin and a deposit, and zero counts")
    void terms() {
        finish(OnboardingStep.SCREENING);
        finish(OnboardingStep.INTERVIEW);
        var none = new SaveStepRequest(Set.of("MODEL_AGREED"), null, null, null, null, null, null, true);
        assertThatThrownBy(() -> service.save(ID, OnboardingStep.COMMERCIAL_TERMS, none))
                .hasMessageContaining("Margin").hasMessageContaining("Deposit");
        var zero = new SaveStepRequest(Set.of("MODEL_AGREED"), null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, null, true);
        assertThat(service.save(ID, OnboardingStep.COMMERCIAL_TERMS, zero).termsPending()).isFalse();
    }

    @Test
    @DisplayName("terms cannot be reopened once a department decided; an earlier step only after the later one")
    void reopen() {
        finish(OnboardingStep.SCREENING);
        finish(OnboardingStep.INTERVIEW);
        finish(OnboardingStep.COMMERCIAL_TERMS);
        assertThatThrownBy(() -> finish(OnboardingStep.COMMERCIAL_TERMS)).hasMessageContaining("already finished");
        assertThatThrownBy(() -> service.reopen(ID, OnboardingStep.INTERVIEW, "x")).hasMessageContaining("Commercial terms");

        when(approvals.findByApplication(any(), any())).thenReturn(List.of(new PartnerApplicationApproval()));
        assertThatThrownBy(() -> service.reopen(ID, OnboardingStep.COMMERCIAL_TERMS, "x")).hasMessageContaining("decided");
        assertThat(view(service.get(ID), OnboardingStep.COMMERCIAL_TERMS).canReopen()).isFalse();

        when(approvals.findByApplication(any(), any())).thenReturn(List.of());
        OnboardingResponse r = service.reopen(ID, OnboardingStep.COMMERCIAL_TERMS, "Margin changed");
        assertThat(r.termsPending()).isTrue();
        assertThat(timeline).last().extracting(PartnerApplicationHistory::getNote).asString().contains("Margin changed");
    }

    @Test
    @DisplayName("KYC waits for the branch, and then for the branch's own KYC to be approved")
    void kycStep() {
        app.setStatus(PartnerApplicationStatus.APPROVED);
        assertThatThrownBy(() -> finish(OnboardingStep.KYC_SITE_CHECK)).hasMessageContaining("Create the branch");
        approvedWithBranch(KycStatus.UNDER_REVIEW);
        assertThatThrownBy(() -> finish(OnboardingStep.KYC_SITE_CHECK)).hasMessageContaining("KYC Review");
        approvedWithBranch(KycStatus.COMPLETE);
        assertThat(view(finish(OnboardingStep.KYC_SITE_CHECK), OnboardingStep.KYC_SITE_CHECK).state()).isEqualTo(StepState.DONE);
    }

    @Test
    @DisplayName("the agreement needs its signed date and must end after it")
    void agreement() {
        app.setStatus(PartnerApplicationStatus.APPROVED);
        Set<String> all = Set.of("TERRITORY_FIXED", "DEPOSIT_SETTLED");
        assertThatThrownBy(() -> service.save(ID, OnboardingStep.AGREEMENT,
                new SaveStepRequest(all, null, null, null, null, null, null, true))).hasMessageContaining("signed");
        LocalDate day = LocalDate.of(2026, 12, 20);
        assertThatThrownBy(() -> service.save(ID, OnboardingStep.AGREEMENT,
                new SaveStepRequest(all, null, null, null, null, day, day, false))).hasMessageContaining("end after");
        assertThat(finish(OnboardingStep.AGREEMENT).agreementSignedOn()).isEqualTo(day);
    }

    @Test
    @DisplayName("go-live needs every other step, also those an application approved earlier never had")
    void goLive() {
        approvedWithBranch(KycStatus.COMPLETE);
        finish(OnboardingStep.KYC_SITE_CHECK);
        finish(OnboardingStep.AGREEMENT);
        finish(OnboardingStep.TRAINING);
        finish(OnboardingStep.RATE_CARD);
        assertThatThrownBy(() -> finish(OnboardingStep.GO_LIVE)).hasMessageContaining("Screening call");
        finish(OnboardingStep.SCREENING);
        finish(OnboardingStep.INTERVIEW);
        finish(OnboardingStep.COMMERCIAL_TERMS);
        assertThat(app.getStatus()).isEqualTo(PartnerApplicationStatus.APPROVED);
        assertThat(finish(OnboardingStep.GO_LIVE).steps()).allMatch(s -> s.state() == StepState.DONE);
        assertThatThrownBy(() -> service.reopen(ID, OnboardingStep.TRAINING, "x")).hasMessageContaining("Go-live");
    }

    @Test
    @DisplayName("our own franchise skips screening, interview, terms and agreement")
    void ownFranchise() {
        app.setOwnership(FranchiseOwnership.SELF);
        OnboardingResponse r = service.get(ID);
        assertThat(r.steps()).extracting(StepView::step).containsExactly(OnboardingStep.KYC_SITE_CHECK, OnboardingStep.TRAINING,
                OnboardingStep.RATE_CARD, OnboardingStep.GO_LIVE);
        assertThat(r.termsPending()).isFalse();
        assertThatThrownBy(() -> finish(OnboardingStep.SCREENING)).hasMessageContaining("not needed");
        approvedWithBranch(KycStatus.COMPLETE);
        finish(OnboardingStep.KYC_SITE_CHECK);
        finish(OnboardingStep.TRAINING);
        finish(OnboardingStep.RATE_CARD);
        finish(OnboardingStep.GO_LIVE);
    }

    @Test
    @DisplayName("a rejected or held application is not worked on")
    void closed() {
        for (PartnerApplicationStatus s : List.of(PartnerApplicationStatus.REJECTED, PartnerApplicationStatus.ON_HOLD)) {
            app.setStatus(s);
            assertThatThrownBy(() -> finish(OnboardingStep.SCREENING)).hasMessageContaining("Reopen it first");
        }
    }

    @Test
    @DisplayName("refuses a delivery partner's or business client's application")
    void otherKindsRefused() {
        app.setKind(PartnerApplicationKind.BUSINESS_CLIENT);
        assertThatThrownBy(() -> service.get(ID)).hasMessageContaining("Only franchise");
    }
}
