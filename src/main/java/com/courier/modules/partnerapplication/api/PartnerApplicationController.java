package com.courier.modules.partnerapplication.api;

import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos;
import com.courier.modules.partnerapplication.api.dto.ChangeDetailsRequest;
import com.courier.modules.partnerapplication.api.dto.AddNoteRequest;
import com.courier.modules.partnerapplication.api.dto.ApprovalStepResponse;
import com.courier.modules.partnerapplication.api.dto.DecideApprovalRequest;
import com.courier.modules.partnerapplication.api.dto.ChangeStatusRequest;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationHistoryResponse;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationResponse;
import com.courier.modules.partnerapplication.api.dto.OnboardingDtos;
import com.courier.modules.partnerapplication.application.FranchiseBranchService;
import com.courier.modules.partnerapplication.application.FranchiseOnboardingService;
import com.courier.modules.partnerapplication.application.PartnerApplicationService;
import com.courier.modules.partnerapplication.domain.FranchiseOwnership;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.LocationTier;
import com.courier.modules.partnerapplication.domain.OnboardingStep;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Partner Applications in the admin app: review "Join with us" applications. PARTNER_APPLICATION_READ / _UPDATE. */
@RestController
@RequestMapping("/api/v1/partner-applications")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Partner Applications", description = "Review franchise, delivery partner and business client applications from the website")
public class PartnerApplicationController {

    private final PartnerApplicationService service;
    private final FranchiseBranchService branchSetup;
    private final FranchiseOnboardingService onboarding;

    @GetMapping
    @Operation(summary = "Search applications", description = "Newest first by default. q matches reference, name, "
            + "firm, mobile, office PIN code or district.")
    public ApiResponse<PageResponse<PartnerApplicationResponse>> list(
            @RequestParam(required = false) PartnerApplicationStatus status,
            @RequestParam(required = false) FranchiseType franchiseType,
            @RequestParam(required = false) FranchiseOwnership ownership,
            @RequestParam(required = false) LocationTier locationTier,
            @RequestParam(required = false) PartnerApplicationKind kind,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        var page = service.search(new PartnerApplicationService.Criteria(status, franchiseType, q, from, to,
                ownership, locationTier, kind), pageable);
        return ApiResponse.success(PageResponse.from(page, PartnerApplicationMapper::toResponse));
    }

    @GetMapping("/export")
    @Operation(summary = "Partner applications as an Excel file (same filters as the list, up to 20,000 rows)")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) PartnerApplicationStatus status,
            @RequestParam(required = false) FranchiseType franchiseType,
            @RequestParam(required = false) FranchiseOwnership ownership,
            @RequestParam(required = false) LocationTier locationTier,
            @RequestParam(required = false) PartnerApplicationKind kind,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        byte[] file = service.export(new PartnerApplicationService.Criteria(status, franchiseType, q, from, to,
                ownership, locationTier, kind));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"partner-applications-" + LocalDate.now() + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file);
    }

    @GetMapping("/summary")
    @Operation(summary = "How many applications are in each status", description = "Of one kind, or of all when kind is left out.")
    public ApiResponse<Map<PartnerApplicationStatus, Long>> summary(@RequestParam(required = false) PartnerApplicationKind kind) {
        return ApiResponse.success(service.summary(kind));
    }

    @GetMapping("/summary/new")
    @Operation(summary = "How many applications of each kind are still NEW")
    public ApiResponse<Map<PartnerApplicationKind, Long>> newByKind() {
        return ApiResponse.success(service.newByKind());
    }

    @GetMapping("/{id}")
    @Operation(summary = "One application, with its serviceable PIN codes")
    public ApiResponse<PartnerApplicationResponse> get(@PathVariable UUID id) {
        return ApiResponse.success(PartnerApplicationMapper.toResponse(service.get(id)));
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Timeline: submitted, status changes and notes, oldest first")
    public ApiResponse<List<PartnerApplicationHistoryResponse>> history(@PathVariable UUID id) {
        return ApiResponse.success(service.history(id).stream()
                .map(t -> PartnerApplicationMapper.toResponse(t.entry(), t.changedByName())).toList());
    }

    @PatchMapping("/{id}/status")
    @Operation(summary = "Change status", description = "Nothing goes back to NEW and APPROVED is final. ON_HOLD and "
            + "REJECTED need a reason (note). A franchise is not APPROVED here: that follows the three department approvals.")
    public ApiResponse<PartnerApplicationResponse> changeStatus(@PathVariable UUID id, @Valid @RequestBody ChangeStatusRequest r) {
        return ApiResponse.success(PartnerApplicationMapper.toResponse(service.changeStatus(id, r.status(), r.note())),
                "Status updated");
    }

    @PatchMapping("/{id}/details")
    @Operation(summary = "Set who owns the franchise, its location tier and its type",
            description = "The type can be changed only to SUPER, BOOKING or DELIVERY. Fixed once the branch is created.")
    public ApiResponse<PartnerApplicationResponse> changeDetails(@PathVariable UUID id, @Valid @RequestBody ChangeDetailsRequest r) {
        return ApiResponse.success(PartnerApplicationMapper.toResponse(
                service.changeDetails(id, r.ownership(), r.locationTier(), r.franchiseType())), "Details saved");
    }

    @GetMapping("/{id}/branch-setup")
    @Operation(summary = "What the Create branch form starts with", description = "COMPANY_ADMIN only. The requested PIN "
            + "codes, each with the branch that holds it today.")
    public ApiResponse<BranchSetupDtos.SetupResponse> branchSetup(@PathVariable UUID id) {
        return ApiResponse.success(branchSetup.setup(id));
    }

    @GetMapping("/{id}/branch-setup/places")
    @Operation(summary = "Find PIN codes by PIN code, area, taluka or district", description = "COMPANY_ADMIN only.")
    public ApiResponse<BranchSetupDtos.PlaceSearchResponse> places(@PathVariable UUID id, @RequestParam String q) {
        return ApiResponse.success(branchSetup.searchPlaces(id, q));
    }

    @PostMapping("/{id}/branch")
    @Operation(summary = "Create the branch, its login and its PIN codes from an approved application",
            description = "COMPANY_ADMIN only, once per application. The login password is returned this once.")
    public ApiResponse<BranchSetupDtos.FranchiseBranchResponse> createBranch(
            @PathVariable UUID id, @Valid @RequestBody BranchSetupDtos.CreateFranchiseBranchRequest r) {
        return ApiResponse.success(branchSetup.create(id, r), "Branch created");
    }

    @PostMapping("/{id}/notes")
    @Operation(summary = "Add a note to the timeline")
    public ApiResponse<PartnerApplicationHistoryResponse> addNote(@PathVariable UUID id, @Valid @RequestBody AddNoteRequest r) {
        return ApiResponse.success(PartnerApplicationMapper.toResponse(service.addNote(id, r.note()), null), "Note added");
    }

    @GetMapping("/{id}/approvals")
    @Operation(summary = "The three department approvals", description = "Accounts, IT & Tech and Operation, in that "
            + "order, with who decided each and whether the caller can decide it now.")
    public ApiResponse<List<ApprovalStepResponse>> approvals(@PathVariable UUID id) {
        return ApiResponse.success(service.approvals(id).stream().map(PartnerApplicationController::toResponse).toList());
    }

    @PostMapping("/{id}/approvals")
    @Operation(summary = "Approve or reject a step", description = "Steps are decided in order. A user decides their "
            + "own department's step; a company admin any step. All three approving makes the application APPROVED; one rejecting (with remarks) "
            + "makes it REJECTED.")
    public ApiResponse<List<ApprovalStepResponse>> decide(@PathVariable UUID id, @Valid @RequestBody DecideApprovalRequest r) {
        var steps = service.decide(id, r.step(), r.decision(), r.remarks());
        return ApiResponse.success(steps.stream().map(PartnerApplicationController::toResponse).toList(),
                r.decision() == com.courier.modules.partnerapplication.domain.ApprovalDecision.APPROVED ? "Approved" : "Rejected");
    }

    @GetMapping("/{id}/onboarding")
    @Operation(summary = "The onboarding steps, from the screening call to go-live", description = "Each with its checklist, "
            + "whether it can be worked on now, and what it waits for. Our own franchise (SELF) has fewer steps.")
    public ApiResponse<OnboardingDtos.OnboardingResponse> onboarding(@PathVariable UUID id) {
        return ApiResponse.success(onboarding.get(id));
    }

    @PutMapping("/{id}/onboarding/{step}")
    @Operation(summary = "Save an onboarding step", description = "complete=true also finishes it, which needs its whole "
            + "checklist. Margin and deposit count for COMMERCIAL_TERMS, the agreement dates for AGREEMENT.")
    public ApiResponse<OnboardingDtos.OnboardingResponse> saveStep(@PathVariable UUID id, @PathVariable OnboardingStep step,
                                                                   @Valid @RequestBody OnboardingDtos.SaveStepRequest r) {
        return ApiResponse.success(onboarding.save(id, step, r), r.complete() ? step.label() + " finished" : "Saved");
    }

    @PostMapping("/{id}/onboarding/{step}/reopen")
    @Operation(summary = "Open a finished onboarding step again", description = "Refused while a finished step, or a "
            + "department's decision, builds on it.")
    public ApiResponse<OnboardingDtos.OnboardingResponse> reopenStep(@PathVariable UUID id, @PathVariable OnboardingStep step,
                                                                     @Valid @RequestBody OnboardingDtos.ReopenStepRequest r) {
        return ApiResponse.success(onboarding.reopen(id, step, r.reason()), step.label() + " reopened");
    }

    private static ApprovalStepResponse toResponse(PartnerApplicationService.StepView v) {
        return new ApprovalStepResponse(v.step(), v.step().label(), v.decision(), v.remarks(), v.decidedBy(),
                v.decidedByName(), v.decidedAt(), v.canDecide());
    }
}
