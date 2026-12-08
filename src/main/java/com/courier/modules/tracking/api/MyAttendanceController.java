package com.courier.modules.tracking.api;

import com.courier.modules.tracking.api.dto.MyAttendanceResponse;
import com.courier.modules.tracking.application.AttendanceService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;

@RestController
@RequestMapping("/api/v1/me/attendance")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "My Attendance", description = "A staff member's own In and Out")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class MyAttendanceController {

    private final AttendanceService attendance;

    @GetMapping
    @Operation(summary = "My month", description = "`month` as 2026-12, this month (Asia/Kolkata) when left out. "
            + "403 for anyone who is not company staff: customers, vendors, platform staff.")
    public ApiResponse<MyAttendanceResponse> month(@RequestParam(required = false)
                                                   @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.success(attendance.myMonth(month));
    }
}
