package com.courier.modules.tracking.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record LocationBatchRequest(@NotEmpty @Size(max = 100) List<@NotNull @Valid Point> points) {

    public record Point(@NotNull Instant at, @NotNull BigDecimal latitude, @NotNull BigDecimal longitude,
                        Integer accuracyM, BigDecimal speed, Integer battery) { }
}
