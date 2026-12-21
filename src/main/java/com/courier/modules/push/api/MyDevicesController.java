package com.courier.modules.push.api;

import com.courier.modules.push.api.dto.RegisterDeviceRequest;
import com.courier.modules.push.application.DeviceTokenService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's phone push tokens (Firebase Cloud Messaging). */
@RestController
@RequestMapping("/api/v1/me/devices")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "My Devices", description = "Register the phone for push notifications after login; remove it on logout")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class MyDevicesController {

    private final DeviceTokenService service;

    @PostMapping
    @Operation(summary = "Register this phone's push token",
            description = "Upsert: a token already registered (also by another user) moves to the caller.")
    public ApiResponse<Void> register(@Valid @RequestBody RegisterDeviceRequest request) {
        service.register(request.token(), request.platform(), request.app());
        return ApiResponse.success("Device registered");
    }

    @DeleteMapping("/{token}")
    @Operation(summary = "Forget this phone's push token (logout)", description = "Idempotent; only the caller's own token.")
    public ApiResponse<Void> unregister(@PathVariable String token) {
        service.unregister(token);
        return ApiResponse.success("Device removed");
    }
}
