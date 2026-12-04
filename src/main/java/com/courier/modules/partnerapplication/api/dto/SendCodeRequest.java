package com.courier.modules.partnerapplication.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /public/partner-applications/otp}. */
public record SendCodeRequest(@NotBlank(message = "Enter your mobile number") @Size(max = 20) String mobile) {
}
