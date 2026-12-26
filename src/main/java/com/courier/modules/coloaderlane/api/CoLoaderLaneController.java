package com.courier.modules.coloaderlane.api;

import com.courier.modules.coloaderlane.application.CoLoaderLaneService;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.LaneView;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.Route;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.SaveLane;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.Terms;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.TripView;
import com.courier.modules.coloaderlane.domain.LaneRateBasis;
import com.courier.modules.coloaderlane.domain.LaneType;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Masters → Co-Loader Lanes. */
@RestController
@RequestMapping("/api/v1/co-loader-lanes")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Co-loader lanes", description = "Hub to hub lanes with a primary and a backup co-loader")
public class CoLoaderLaneController {

    private final CoLoaderLaneService service;

    public record TermsRequest(
            @NotNull(message = "Choose the co-loader") UUID coLoaderId,
            @NotNull(message = "Choose per kg or per trip") LaneRateBasis rateBasis,
            @NotNull(message = "Enter the rate") @DecimalMin(value = "0", inclusive = false, message = "The rate must be more than 0")
            @Digits(integer = 10, fraction = 2) BigDecimal rate,
            @DecimalMin(value = "0", message = "The minimum load cannot be below 0") @Digits(integer = 8, fraction = 2) BigDecimal minKg,
            @NotNull(message = "Enter the transit days") @Min(0) @Max(30) Integer transitDays,
            @NotNull(message = "Enter the departure time")
            @Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]", message = "Enter the departure time as HH:mm") String departsAt,
            Set<DayOfWeek> departureDays,
            @Size(max = 300) String liability) {

        Terms toTerms() {
            return new Terms(coLoaderId, rateBasis, rate, minKg, transitDays, departsAt, departureDays, liability);
        }
    }

    public record LaneRequest(UUID fromHubId, UUID toHubId, @NotNull(message = "Choose the lane type") LaneType laneType,
                              LocalDate trialFrom, @Size(max = 500) String notes, @Valid TermsRequest primary,
                              @Valid TermsRequest backup) {

        SaveLane toSave() {
            return new SaveLane(fromHubId, toHubId, laneType, trialFrom, notes, primary == null ? null : primary.toTerms(),
                    backup == null ? null : backup.toTerms());
        }
    }

    @GetMapping
    @Operation(summary = "Every lane with its co-loaders, trial and scorecard over the last days (1 to 365)")
    public ApiResponse<List<LaneView>> list(@RequestParam(defaultValue = "90") int days) {
        return ApiResponse.success(service.list(days));
    }

    @GetMapping("/route")
    @Operation(summary = "The co-loader lanes into the hub that serves a branch")
    public ApiResponse<Route> route(@RequestParam UUID branchId) {
        return ApiResponse.success(service.route(branchId));
    }

    @GetMapping("/{id}/trips")
    @Operation(summary = "The manifests that ran on a lane, newest first, at most 100")
    public ApiResponse<List<TripView>> trips(@PathVariable UUID id, @RequestParam(defaultValue = "90") int days) {
        return ApiResponse.success(service.trips(id, days));
    }

    @PostMapping
    @Operation(summary = "Add a lane (company admin)")
    public ApiResponse<LaneView> create(@Valid @RequestBody LaneRequest r) {
        return ApiResponse.success(service.create(r.toSave()), "Lane added");
    }

    @PutMapping("/{id}")
    @Operation(summary = "Change a lane's co-loaders and terms; its hubs stay (company admin)")
    public ApiResponse<LaneView> update(@PathVariable UUID id, @Valid @RequestBody LaneRequest r) {
        return ApiResponse.success(service.update(id, r.toSave()), "Lane saved");
    }

    @PutMapping("/{id}/live")
    @Operation(summary = "Make a lane live: needs a primary and a backup co-loader and five received trial trips (company admin)")
    public ApiResponse<LaneView> goLive(@PathVariable UUID id) {
        return ApiResponse.success(service.goLive(id), "Lane is live");
    }

    @PutMapping("/{id}/pause")
    @Operation(summary = "Pause a live lane (company admin)")
    public ApiResponse<LaneView> pause(@PathVariable UUID id) {
        return ApiResponse.success(service.pause(id), "Lane paused");
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Remove a lane; its manifests stay (company admin)")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ApiResponse.success(null, "Lane removed");
    }
}
