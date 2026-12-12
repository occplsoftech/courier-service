package com.courier.modules.tracking.api;

import com.courier.modules.tracking.api.dto.AttendanceReportResponse;
import com.courier.modules.tracking.api.dto.AttendanceSettingsDto;
import com.courier.modules.tracking.api.dto.ShiftDto;
import com.courier.modules.tracking.application.AttendanceExcel;
import com.courier.modules.tracking.application.AttendanceService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/** Attendance of other people. A company admin sees everyone, anyone else only people placed where they are. */
@RestController
@RequestMapping("/api/v1/attendance")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Attendance", description = "Attendance report, its Excel file, and shift times")
@PreAuthorize("hasAuthority('ATTENDANCE_READ')")
@RequiredArgsConstructor
public class AttendanceController {

    private final AttendanceService attendance;

    @GetMapping
    @Operation(summary = "Attendance report", description = "At most 31 days. For today alone, people not In yet come first. "
            + "show (a card: PRESENT, ABSENT, LATE, EARLY, NOT_IN, NOT_MARKED_OUT) and the column filters date, name, branch, "
            + "department, status narrow the rows; the totals stay those of the whole report.")
    public ApiResponse<AttendanceReportResponse> report(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID branchId, @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String show,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String name, @RequestParam(required = false) String branch,
            @RequestParam(required = false) String department, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.success(attendance.report(
                new AttendanceService.Filter(from, to, branchId, departmentId, search),
                new AttendanceService.Narrow(show, date, name, branch, department, status), page, size));
    }

    @GetMapping("/export")
    @Operation(summary = "Attendance report as Excel", description = "Sheets Attendance and Detailed Report, same filters.")
    public ResponseEntity<byte[]> export(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID branchId, @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String show,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String name, @RequestParam(required = false) String branch,
            @RequestParam(required = false) String department, @RequestParam(required = false) String status) {
        byte[] file = AttendanceExcel.write(attendance.companyName(), AttendanceService.narrow(attendance.lines(
                new AttendanceService.Filter(from, to, branchId, departmentId, search)),
                new AttendanceService.Narrow(show, date, name, branch, department, status)));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(AttendanceExcel.fileName(from, to)).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file);
    }

    @GetMapping("/settings")
    @Operation(summary = "Shift start, shift end and weekly off of the company")
    public ApiResponse<AttendanceSettingsDto> settings() {
        return ApiResponse.success(attendance.settings());
    }

    @PutMapping("/settings")
    @Operation(summary = "Change shift start, shift end and weekly off",
            description = "Company admin only. An end not after the start is the next day. Earlier days are shown by the new times too.")
    public ApiResponse<AttendanceSettingsDto> updateSettings(@Valid @RequestBody AttendanceSettingsDto settings) {
        return ApiResponse.success(attendance.updateSettings(settings));
    }

    @GetMapping("/people/{userId}/shift")
    @Operation(summary = "One person's own shift", description = "Company admin only. Each empty value = the company's.")
    public ApiResponse<ShiftDto> shift(@PathVariable UUID userId) {
        return ApiResponse.success(attendance.shift(userId));
    }

    @PutMapping("/people/{userId}/shift")
    @Operation(summary = "Change one person's shift",
            description = "Company admin only. Each empty value = the company's; an empty weekly off list = no weekly off.")
    public ApiResponse<ShiftDto> updateShift(@PathVariable UUID userId, @RequestBody ShiftDto shift) {
        attendance.updateShift(userId, shift);
        return ApiResponse.success(attendance.shift(userId));
    }
}
