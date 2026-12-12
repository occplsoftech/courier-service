package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.costing.ManifestCostCheck;
import com.courier.modules.vendorbilling.forwarding.HubReceiptService;
import com.courier.modules.vendorbilling.forwarding.HubReceiptService.Detail;
import com.courier.modules.vendorbilling.forwarding.HubReceiptService.ExceptionView;
import com.courier.modules.vendorbilling.forwarding.HubReceiptService.HubManifest;
import com.courier.modules.vendorbilling.forwarding.HubReceiptService.Receipt;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;
import java.util.UUID;

/**
 * The forwarding manifest (vendor billing phase 8): its cost estimate before it leaves, and the vendor hub's box
 * check-in with short and excess boxes.
 */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Forwarding Manifests", description = "Cost estimate, close check and vendor hub check-in")
public class ForwardingManifestController {

    private final ManifestCostCheck costCheck;
    private final HubReceiptService hub;

    public record ReceiveRequest(@NotEmpty @Size(max = 5000) List<@Size(max = 80) String> labels) {
    }

    public record ResolveRequest(@Size(max = 300) String resolution) {
    }

    @GetMapping("/api/v1/manifests/{id}/cost-estimate")
    @Operation(summary = "What the manifest would cost if it left now",
            description = "Linehaul for the co-loader given (or none) and each shipment's last mile for the manifest's "
                    + "vendor, priced from today's approved cards without writing anything. blocked = a billing partner "
                    + "could not be paid for a parcel, so dispatch will refuse it; the parcels are named.")
    public ApiResponse<ManifestCostCheck.Estimate> estimate(@PathVariable UUID id, @RequestParam(required = false) UUID coLoaderId) {
        return ApiResponse.success(costCheck.estimate(id, coLoaderId));
    }

    @GetMapping("/api/v1/partner-portal/manifests")
    @Operation(summary = "Manifests coming to the vendor's hub", description = "On their way, or checked in within a week.")
    public ApiResponse<List<HubManifest>> mine() {
        return ApiResponse.success(hub.mine());
    }

    @GetMapping("/api/v1/forwarding/manifests/{id}/hub")
    @Operation(summary = "A manifest's boxes and check-in", description = "The vendor of the manifest, or a company admin.")
    public ApiResponse<Detail> detail(@PathVariable UUID id) {
        return ApiResponse.success(hub.detail(id));
    }

    @PostMapping("/api/v1/forwarding/manifests/{id}/hub-receipt")
    @Operation(summary = "Check the manifest in at the vendor hub",
            description = "The box labels scanned in. Boxes on the manifest not scanned are SHORT, labels not on it EXCESS; "
                    + "both are kept as exceptions. Once per manifest.")
    public ApiResponse<Receipt> receive(@PathVariable UUID id, @Valid @RequestBody ReceiveRequest request) {
        return ApiResponse.success(hub.receive(id, request.labels()), "Checked in");
    }

    @GetMapping("/api/v1/forwarding/box-exceptions")
    @Operation(summary = "Short and excess boxes found at vendor hubs", description = "Company admin. Newest first.")
    public ApiResponse<List<ExceptionView>> exceptions(@RequestParam(defaultValue = "true") boolean open) {
        return ApiResponse.success(hub.exceptions(open));
    }

    @PostMapping("/api/v1/forwarding/box-exceptions/{id}/resolve")
    @Operation(summary = "Resolve a short or excess box", description = "Company admin; says what was done.")
    public ApiResponse<ExceptionView> resolve(@PathVariable UUID id, @Valid @RequestBody ResolveRequest request) {
        return ApiResponse.success(hub.resolve(id, request.resolution()));
    }
}
