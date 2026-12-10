package com.courier.modules.shipment.api;

import com.courier.modules.manifest.api.ManifestMapper;
import com.courier.modules.manifest.api.dto.ManifestResponse;
import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestShipmentAggregate;
import com.courier.modules.shipment.api.dto.DrsSummaryResponse;
import com.courier.modules.shipment.api.dto.SelfDrsRequest;
import com.courier.modules.shipment.application.SelfDrsService;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** What the signed-in delivery person has been given to do: their own DRS runs and the THCs they drive. */
@RestController
@RequestMapping("/api/v1/me")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "My Work", description = "A delivery person's own runs and load sheets")
public class MyWorkController {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final com.courier.modules.shipment.application.MyDeliveriesService myDeliveries;

    private final ShipmentService shipmentService;
    private final ManifestService manifestService;
    private final ShipmentMapper shipmentMapper;
    private final ManifestMapper manifestMapper;
    private final SelfDrsService selfDrsService;
    private Clock clock = Clock.system(INDIA);

    public MyWorkController(ShipmentService shipmentService, ManifestService manifestService,
                            ShipmentMapper shipmentMapper, ManifestMapper manifestMapper, SelfDrsService selfDrsService,
                            com.courier.modules.shipment.application.MyDeliveriesService myDeliveries) {
        this.myDeliveries = myDeliveries;
        this.shipmentService = shipmentService;
        this.manifestService = manifestService;
        this.shipmentMapper = shipmentMapper;
        this.manifestMapper = manifestMapper;
        this.selfDrsService = selfDrsService;
    }

    /** Test seam: the day {@code /me/drs} defaults to. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    @GetMapping("/drs")
    @PreAuthorize("hasAuthority('DELIVERY_READ')")
    @Operation(summary = "My DRS runs for a day",
            description = "The caller's own runs for `date` (defaults to today, Asia/Kolkata). Runs are bucketed by UTC day, "
                    + "so this returns runs whose runDate is `date` or the day before (an early-morning IST run is stamped "
                    + "with the previous UTC day), newest runDate first. Pass a run's runDate as-is to /shipment-movement/drs/detail.")
    public ApiResponse<List<DrsSummaryResponse>> myDrs(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate day = date != null ? date : LocalDate.now(clock.withZone(INDIA));
        UUID me = SecurityUtils.requireCurrentUser().userId();
        return ApiResponse.success(shipmentService.listDrs(day.minusDays(1), day, null).stream()
                .filter(r -> me.equals(r.deliveryUserId()))
                .sorted(java.util.Comparator.comparing(ShipmentService.DrsSummary::runDate).reversed())
                .map(shipmentMapper::toResponse).toList());
    }

    @GetMapping("/deliveries")
    @PreAuthorize("hasAnyRole('DELIVERY_PERSON','DELIVERY_OPERATOR')")
    @Operation(summary = "My deliveries",
            description = "The caller's own shipments: still out for delivery (any day), delivered in the last 7 days "
                    + "with each one's POD state (NONE, CHECKING, APPROVED, REJECTED, NOT_NEEDED), and the delivered ones "
                    + "still needing a POD photo (rejected first). Counts for the three tabs.")
    public ApiResponse<com.courier.modules.shipment.application.MyDeliveriesService.MyDeliveries> myDeliveries() {
        return ApiResponse.success(myDeliveries.mine());
    }

    @GetMapping("/thc")
    @PreAuthorize("hasAuthority('DELIVERY_READ') and hasAuthority('MANIFEST_READ')")
    @Operation(summary = "My dispatched THCs",
            description = "Dispatched manifests whose driver is the caller; same item shape as GET /api/v1/manifests.")
    public ApiResponse<List<ManifestResponse>> myThc() {
        List<Manifest> manifests = manifestService.findDispatchedForCurrentDriver();
        List<UUID> ids = manifests.stream().map(Manifest::getId).toList();
        Map<UUID, ManifestShipmentAggregate> aggregates = shipmentService.findByManifestIds(ids).stream()
                .collect(Collectors.groupingBy(Shipment::getManifestId,
                        Collectors.collectingAndThen(Collectors.toList(), ManifestShipmentAggregate::of)));
        return ApiResponse.success(manifests.stream()
                .map(m -> manifestMapper.toResponse(m, aggregates.getOrDefault(m.getId(), ManifestShipmentAggregate.EMPTY)))
                .toList());
    }

    private static final String RIDERS = "hasAnyRole('DELIVERY_PERSON', 'DELIVERY_OPERATOR')";

    @GetMapping("/drs/check")
    @PreAuthorize(RIDERS)
    @Operation(summary = "Can I take this shipment on my DRS?",
            description = "Make my DRS: one scanned or typed tracking / shipment number. ok=false carries a short reason; "
                    + "mine=true means it is already on the caller's own DRS. The caller must be on duty.")
    public ApiResponse<SelfDrsService.SelfDrsCheck> checkSelfDrs(@RequestParam String number) {
        return ApiResponse.success(selfDrsService.check(number));
    }

    @PostMapping("/drs")
    @PreAuthorize(RIDERS)
    @Operation(summary = "Put shipments on a new DRS in my name",
            description = "Make my DRS: assigns the shipments of the caller's branch (booked there for local delivery, or "
                    + "in-scanned there) to the caller on one new DRS number. Per-shipment outcome; drsNumber is null when "
                    + "none could be taken.")
    public ApiResponse<SelfDrsService.SelfDrsResult> startSelfDrs(@Valid @RequestBody SelfDrsRequest request) {
        return ApiResponse.success(selfDrsService.start(request.shipmentIds(), request.vehicleId()));
    }
}
