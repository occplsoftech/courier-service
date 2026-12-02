package com.courier.modules.partnerapi.api;

import com.courier.modules.partnerapi.application.PartnerAdminService;
import com.courier.modules.partnerapi.application.PartnerWebhooks;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Business Customer → API & Webhooks (company admin): settings, keys, serviceable areas, the status update log. */
@RestController
@RequestMapping("/api/v1/partner-api/customers/{customerId}")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Partner API admin", description = "Set up a business customer's API access")
public class PartnerAdminController {

    private final PartnerAdminService service;

    public record KeyName(String name) {
    }

    @GetMapping
    public ApiResponse<PartnerAdminService.SettingsView> settings(@PathVariable UUID customerId) {
        return ApiResponse.success(service.settings(customerId));
    }

    @PutMapping
    public ApiResponse<PartnerAdminService.SettingsView> save(@PathVariable UUID customerId,
                                                              @RequestBody PartnerAdminService.SaveSettings body) {
        return ApiResponse.success(service.save(customerId, body), "Saved");
    }

    @PostMapping("/webhook-secret")
    @Operation(summary = "Create a new status-update signing secret", description = "Shown once; the old one stops working.")
    public ApiResponse<Map<String, String>> webhookSecret(@PathVariable UUID customerId) {
        return ApiResponse.success(Map.of("secret", service.newWebhookSecret(customerId)), "Copy the secret now: it is not shown again");
    }

    @PostMapping("/webhook-test")
    public ApiResponse<PartnerWebhooks.Attempt> webhookTest(@PathVariable UUID customerId) {
        return ApiResponse.success(service.test(customerId));
    }

    @GetMapping("/keys")
    public ApiResponse<List<PartnerAdminService.KeyView>> keys(@PathVariable UUID customerId) {
        return ApiResponse.success(service.keys(customerId));
    }

    @PostMapping("/keys")
    @Operation(summary = "Create an access key + secret", description = "The secret is in this answer only.")
    public ApiResponse<PartnerAdminService.CreatedKey> createKey(@PathVariable UUID customerId, @RequestBody(required = false) KeyName body) {
        return ApiResponse.success(service.createKey(customerId, body == null ? null : body.name()), "Copy the secret now: it is not shown again");
    }

    @PostMapping("/keys/{keyId}/revoke")
    public ApiResponse<PartnerAdminService.KeyView> revoke(@PathVariable UUID customerId, @PathVariable UUID keyId) {
        return ApiResponse.success(service.revokeKey(customerId, keyId), "Revoked");
    }

    @GetMapping("/areas")
    public ApiResponse<List<PartnerAdminService.AreaView>> areas(@PathVariable UUID customerId) {
        return ApiResponse.success(service.areas(customerId));
    }

    @PostMapping("/areas")
    public ApiResponse<PartnerAdminService.AddedAreas> addAreas(@PathVariable UUID customerId, @RequestBody PartnerAdminService.AddAreas body) {
        return ApiResponse.success(service.addAreas(customerId, body));
    }

    @DeleteMapping("/areas/{areaId}")
    public ApiResponse<Void> removeArea(@PathVariable UUID customerId, @PathVariable UUID areaId) {
        service.removeArea(customerId, areaId);
        return ApiResponse.success(null, "Removed");
    }

    @GetMapping("/events")
    public ApiResponse<List<PartnerAdminService.EventView>> events(@PathVariable UUID customerId,
                                                                   @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.success(service.events(customerId, limit));
    }

    @PostMapping("/events/{eventId}/resend")
    public ApiResponse<PartnerWebhooks.Attempt> resend(@PathVariable UUID customerId, @PathVariable UUID eventId) {
        return ApiResponse.success(service.resend(customerId, eventId));
    }
}
