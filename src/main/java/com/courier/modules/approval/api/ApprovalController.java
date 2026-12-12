package com.courier.modules.approval.api;

import com.courier.modules.approval.application.ApprovalService;
import com.courier.modules.approval.application.ApprovalService.PolicyView;
import com.courier.modules.approval.application.ApprovalService.RequestView;
import com.courier.modules.approval.domain.ApprovalStatus;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Approvals", description = "Maker-checker approvals: requests, decisions and who approves what")
public class ApprovalController {

    private final ApprovalService service;

    public record DecisionRequest(@Size(max = 500) String comment) {
    }

    public record PolicyRequest(List<String> stepRoles, Boolean adminMayDecideAnyStep) {
    }

    @GetMapping("/api/v1/approvals")
    @Operation(summary = "List approval requests", description = "Newest first. Each says whether you may decide it now "
            + "(`canDecide`) and, if not, why. `mine=true`: only open requests you may decide.")
    public ApiResponse<?> list(@RequestParam(required = false) ApprovalStatus status,
                               @RequestParam(required = false) ApprovalSubjectType type,
                               @RequestParam(defaultValue = "false") boolean mine,
                               @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        PageRequest pr = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        if (mine) return ApiResponse.success(service.myInbox(pr));
        return ApiResponse.success(PageResponse.from(service.search(status, type, pr), v -> v));
    }

    @GetMapping("/api/v1/approvals/{id}")
    public ApiResponse<RequestView> get(@PathVariable UUID id) {
        return ApiResponse.success(service.get(id));
    }

    @PostMapping("/api/v1/approvals/{id}/approve")
    @Operation(summary = "Approve the current step", description = "Not by the maker, not twice by one person, only by the "
            + "step's role (or the company admin when the policy allows). The last step makes the change take effect.")
    public ApiResponse<RequestView> approve(@PathVariable UUID id, @RequestBody(required = false) DecisionRequest body) {
        return ApiResponse.success(service.approve(id, body == null ? null : body.comment()));
    }

    @PostMapping("/api/v1/approvals/{id}/reject")
    @Operation(summary = "Reject", description = "Needs a reason. Closes the request; the change does not happen.")
    public ApiResponse<RequestView> reject(@PathVariable UUID id, @RequestBody DecisionRequest body) {
        return ApiResponse.success(service.reject(id, body.comment()));
    }

    @PostMapping("/api/v1/approvals/{id}/cancel")
    @Operation(summary = "Withdraw", description = "By the person who raised it, or the company admin.")
    public ApiResponse<RequestView> cancel(@PathVariable UUID id) {
        return ApiResponse.success(service.cancel(id));
    }

    @GetMapping("/api/v1/approval-policies")
    @Operation(summary = "Who approves what", description = "Company admin. One entry per subject type; unconfigured ones "
            + "show the default (one step, company admin).")
    public ApiResponse<List<PolicyView>> policies() {
        return ApiResponse.success(service.policies());
    }

    @PutMapping("/api/v1/approval-policies/{type}")
    @Operation(summary = "Set the approval steps", description = "Company admin. 1 to 3 different role codes, in order. "
            + "Open requests keep the steps they were raised with.")
    public ApiResponse<PolicyView> setPolicy(@PathVariable ApprovalSubjectType type, @RequestBody PolicyRequest body) {
        return ApiResponse.success(service.setPolicy(type, body.stepRoles(),
                body.adminMayDecideAnyStep() == null || body.adminMayDecideAnyStep()));
    }
}
