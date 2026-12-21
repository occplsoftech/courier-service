package com.courier.modules.push.api.dto;

import com.courier.modules.push.domain.DevicePlatform;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param app which app registered the token (optional, e.g. SAARTHI) */
public record RegisterDeviceRequest(
        @NotBlank @Size(max = 512) String token,
        DevicePlatform platform,
        @Size(max = 40) String app) {
}
