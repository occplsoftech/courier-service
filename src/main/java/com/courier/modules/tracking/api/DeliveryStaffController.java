package com.courier.modules.tracking.api;

import com.courier.modules.tracking.api.dto.LiveStaffResponse;
import com.courier.modules.tracking.api.dto.RouteResponse;
import com.courier.modules.tracking.application.DeliveryStaffQueryService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Live location and day routes of delivery staff, for branch managers and company admins. */
@RestController
@RequestMapping("/api/v1/delivery-staff")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Delivery Staff", description = "Live map and day routes of delivery people and other staff who are In")
@PreAuthorize("hasAuthority('DELIVERY_TRACKING_READ')")
@RequiredArgsConstructor
public class DeliveryStaffController {

    private final DeliveryStaffQueryService queryService;

    @GetMapping("/live")
    @Operation(summary = "Staff right now",
            description = "Every active delivery person in scope (`kind` DELIVERY), then every other staff member in scope "
                    + "who is In (`kind` STAFF; `inSource` WEB means no live position). A branch manager sees their own "
                    + "branch (another branch is 404); a company admin sees all branches and head office, or one with `branchId`.")
    public ApiResponse<List<LiveStaffResponse>> live(@RequestParam(required = false) UUID branchId) {
        return ApiResponse.success(queryService.live(branchId));
    }

    @GetMapping("/{userId}/route")
    @Operation(summary = "One person's route for a day",
            description = "`date` defaults to today (Asia/Kolkata); up to 30 days back, otherwise 400.")
    public ApiResponse<RouteResponse> route(@PathVariable UUID userId,
                                            @RequestParam(required = false)
                                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(queryService.route(userId, date));
    }
}
