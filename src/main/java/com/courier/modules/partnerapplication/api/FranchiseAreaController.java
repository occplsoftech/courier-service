package com.courier.modules.partnerapplication.api;

import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PlaceSearchResponse;
import com.courier.modules.partnerapplication.api.dto.FranchiseAreaDtos.AreasResponse;
import com.courier.modules.partnerapplication.api.dto.FranchiseAreaDtos.MineResponse;
import com.courier.modules.partnerapplication.api.dto.FranchiseAreaDtos.SaveAreasRequest;
import com.courier.modules.partnerapplication.application.FranchiseAreaService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** A franchise's own PIN codes, services and cut-off times, for its login and for the office. */
@RestController
@RequestMapping("/api/v1/franchise-areas")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Franchise PIN codes", description = "What a franchise serves, kept by the franchise itself")
public class FranchiseAreaController {

    private final FranchiseAreaService service;

    @GetMapping("/mine")
    @Operation(summary = "Whether the caller runs a franchise branch")
    public ApiResponse<MineResponse> mine() {
        return ApiResponse.success(new MineResponse(service.runsFranchise()));
    }

    @GetMapping
    @Operation(summary = "The franchise's PIN codes, services and cut-offs", description = "The franchise's manager gets "
            + "their own branch. A company admin names the branch.")
    public ApiResponse<AreasResponse> get(@RequestParam(required = false) UUID branchId) {
        return ApiResponse.success(service.get(branchId));
    }

    @GetMapping("/places")
    @Operation(summary = "Find PIN codes to add, by PIN code, area, taluka or district")
    public ApiResponse<PlaceSearchResponse> places(@RequestParam(required = false) UUID branchId, @RequestParam String q) {
        return ApiResponse.success(service.searchPlaces(branchId, q));
    }

    @PutMapping
    @Operation(summary = "Save added, changed and removed PIN codes", description = "All or nothing. Removing is for a "
            + "company admin. A PIN code another branch delivers cannot be added to a Delivery franchise.")
    public ApiResponse<AreasResponse> save(@RequestParam(required = false) UUID branchId, @Valid @RequestBody SaveAreasRequest r) {
        return ApiResponse.success(service.save(branchId, r), "Changes saved");
    }
}
