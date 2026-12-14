package com.courier.modules.company.api;

import com.courier.modules.company.application.BranchAssignmentService;
import com.courier.modules.company.domain.BranchAssignmentMemberType;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Branches a co-loader, vendor or delivery boy is listed at in the outscan / DRS / manifest pickers (V263). */
@RestController
@RequestMapping("/api/v1/branch-assignments")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Branch assignments", description = "Co-loader, vendor and delivery boy branches for the pickers")
public class BranchAssignmentController {

    private final BranchAssignmentService service;

    public record Assignment(BranchAssignmentMemberType memberType, UUID memberId, UUID branchId) {
    }

    public record AssignRequest(List<UUID> branchIds) {
    }

    @GetMapping
    @Operation(summary = "Every co-loader / vendor / delivery boy ↔ branch assignment of the company",
            description = "Any staff user: the pickers list a member at its assigned branches only. "
                    + "A member with no assignment is listed at every branch.")
    public ApiResponse<List<Assignment>> all() {
        return ApiResponse.success(service.all().stream()
                .map(a -> new Assignment(a.getMemberType(), a.getMemberId(), a.getBranchId())).toList());
    }

    @GetMapping("/delivery-boys")
    @Operation(summary = "Active delivery boys ticked for a branch",
            description = "Any staff user: added to that branch's Delivery Boy picker, so one placed at another branch "
                    + "can be chosen.")
    public ApiResponse<List<BranchAssignmentService.DeliveryBoy>> deliveryBoys(@RequestParam UUID branchId) {
        return ApiResponse.success(service.deliveryBoysAt(branchId));
    }

    @PutMapping("/{memberType}/{memberId}")
    @Operation(summary = "Set the branches of a co-loader, vendor or delivery boy",
            description = "COMPANY_ADMIN only. The list becomes exactly the branches the member is listed at; "
                    + "an empty list lists it at every branch.")
    public ApiResponse<BranchAssignmentService.Result> replace(@PathVariable BranchAssignmentMemberType memberType,
                                                               @PathVariable UUID memberId,
                                                               @RequestBody AssignRequest request) {
        var result = service.replace(memberType, memberId, request == null ? List.of() : request.branchIds());
        int n = result.branchIds().size();
        return ApiResponse.success(result, n == 0 ? "Saved: listed at every branch"
                : "Saved: %d branch%s".formatted(n, n == 1 ? "" : "es"));
    }
}
