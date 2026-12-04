package com.courier.modules.partnerapplication.api;

import com.courier.modules.partnerapplication.api.dto.AddNoteRequest;
import com.courier.modules.partnerapplication.api.dto.ChangeStatusRequest;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationHistoryResponse;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationResponse;
import com.courier.modules.partnerapplication.application.PartnerApplicationService;
import com.courier.modules.partnerapplication.domain.FranchiseType;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Partner Applications in the admin app: review "Join with us" applications. PARTNER_APPLICATION_READ / _UPDATE. */
@RestController
@RequestMapping("/api/v1/partner-applications")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Partner Applications", description = "Review franchise applications from the website")
public class PartnerApplicationController {

    private final PartnerApplicationService service;

    @GetMapping
    @Operation(summary = "Search applications", description = "Newest first by default. q matches reference, name, "
            + "firm, mobile, office PIN code or district.")
    public ApiResponse<PageResponse<PartnerApplicationResponse>> list(
            @RequestParam(required = false) PartnerApplicationStatus status,
            @RequestParam(required = false) FranchiseType franchiseType,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        var page = service.search(new PartnerApplicationService.Criteria(status, franchiseType, q, from, to), pageable);
        return ApiResponse.success(PageResponse.from(page, PartnerApplicationMapper::toResponse));
    }

    @GetMapping("/summary")
    @Operation(summary = "How many applications are in each status")
    public ApiResponse<Map<PartnerApplicationStatus, Long>> summary() {
        return ApiResponse.success(service.summary());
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
            + "REJECTED need a reason (note).")
    public ApiResponse<PartnerApplicationResponse> changeStatus(@PathVariable UUID id, @Valid @RequestBody ChangeStatusRequest r) {
        return ApiResponse.success(PartnerApplicationMapper.toResponse(service.changeStatus(id, r.status(), r.note())),
                "Status updated");
    }

    @PostMapping("/{id}/notes")
    @Operation(summary = "Add a note to the timeline")
    public ApiResponse<PartnerApplicationHistoryResponse> addNote(@PathVariable UUID id, @Valid @RequestBody AddNoteRequest r) {
        return ApiResponse.success(PartnerApplicationMapper.toResponse(service.addNote(id, r.note()), null), "Note added");
    }
}
