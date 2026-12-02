package com.courier.modules.tracking.api;

import com.courier.modules.tracking.api.dto.LocationBatchRequest;
import com.courier.modules.tracking.api.dto.LocationBatchResponse;
import com.courier.modules.tracking.application.LocationService;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Batched location upload from the signed-in delivery person's phone while on duty. */
@RestController
@RequestMapping("/api/v1/me/locations")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "My Locations", description = "Location points shared during duty")
@PreAuthorize("hasRole('" + Roles.DELIVERY_PERSON + "')")
@RequiredArgsConstructor
public class MyLocationsController {

    private final LocationService locationService;

    @PostMapping
    @Operation(summary = "Upload a batch of location points",
            description = "1 to 100 points. 409 'Not on duty' when there is no open duty session (the app clears its "
                    + "queue). Points before the session start, more than 2 minutes in the future, or with "
                    + "out-of-range coordinates are dropped and counted in `dropped`.")
    public ApiResponse<LocationBatchResponse> upload(@Valid @RequestBody LocationBatchRequest request) {
        var samples = request.points().stream()
                .map(p -> new LocationService.Sample(p.at(), p.latitude(), p.longitude(),
                        p.accuracyM(), p.speed(), p.battery()))
                .toList();
        var result = locationService.ingest(samples);
        return ApiResponse.success(new LocationBatchResponse(result.accepted(), result.dropped()));
    }
}
