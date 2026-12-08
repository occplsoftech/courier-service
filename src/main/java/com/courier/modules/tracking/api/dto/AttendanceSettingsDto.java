package com.courier.modules.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotNull;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Set;

public record AttendanceSettingsDto(@NotNull @JsonFormat(pattern = "HH:mm") LocalTime shiftStart,
                                    @NotNull Set<@NotNull DayOfWeek> weeklyOff) { }
