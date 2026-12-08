package com.courier.modules.customer.api;

import com.courier.modules.customer.application.BranchCustomerAssignmentService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Company admin: which business customers each branch may see (V229). */
@RestController
@RequestMapping("/api/v1/branch-customers")
@RequiredArgsConstructor
@Tag(name = "Branch customers", description = "Assign business customers to branches; branch users see only their own")
public class BranchCustomerAssignmentController {

    private final BranchCustomerAssignmentService service;

    public record Assignment(UUID branchId, UUID customerId) {
    }

    public record AssignRequest(List<UUID> customerIds) {
    }

    @GetMapping
    @Operation(summary = "Every branch ↔ business customer assignment of the company", description = "COMPANY_ADMIN only.")
    public ApiResponse<List<Assignment>> all() {
        return ApiResponse.success(service.all().stream().map(a -> new Assignment(a.getBranchId(), a.getCustomerId())).toList());
    }

    @PutMapping("/{branchId}")
    @Operation(summary = "Set a branch's business customers",
            description = "COMPANY_ADMIN only. The list becomes exactly the business customers this branch's users may see. "
                    + "A business customer assigned to no branch is seen by the company admin only.")
    public ApiResponse<BranchCustomerAssignmentService.Result> replace(@PathVariable UUID branchId,
                                                                      @RequestBody AssignRequest request) {
        var result = service.replace(branchId, request == null ? List.of() : request.customerIds());
        return ApiResponse.success(result, "Saved: %d customer%s for this branch".formatted(result.customerIds().size(),
                result.customerIds().size() == 1 ? "" : "s"));
    }
}
