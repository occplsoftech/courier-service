package com.courier.modules.manifest.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A vehicle number typed at dispatch, for a vehicle that may not be in the fleet yet. */
@Schema(name = "UnverifiedVehicleRequest")
public record UnverifiedVehicleRequest(@NotBlank @Size(max = 30) String vehicleNumber) {
}
