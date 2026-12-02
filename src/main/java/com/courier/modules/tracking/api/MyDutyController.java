package com.courier.modules.tracking.api;

import com.courier.modules.tracking.api.dto.DutyResponse;
import com.courier.modules.tracking.application.DutyService;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in delivery person's own duty session. */
@RestController
@RequestMapping("/api/v1/me/duty")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "My Duty", description = "A delivery person goes on and off duty")
@PreAuthorize("hasRole('" + Roles.DELIVERY_PERSON + "')")
@RequiredArgsConstructor
public class MyDutyController {

    private final DutyService dutyService;

    @PostMapping("/start")
    @Operation(summary = "Go on duty",
            description = "Returns the already-open session unchanged if the caller is already on duty.")
    public ApiResponse<DutyResponse> start() {
        return ApiResponse.success(DutyResponse.of(dutyService.start()));
    }

    @PostMapping("/end")
    @Operation(summary = "End duty", description = "`data` is null when the caller was not on duty.")
    public ApiResponse<DutyResponse> end() {
        return ApiResponse.success(dutyService.end().map(DutyResponse::of).orElse(null));
    }

    @GetMapping
    @Operation(summary = "My open duty session", description = "`data` is null when off duty.")
    public ApiResponse<DutyResponse> current() {
        return ApiResponse.success(dutyService.current().map(DutyResponse::of).orElse(null));
    }
}
