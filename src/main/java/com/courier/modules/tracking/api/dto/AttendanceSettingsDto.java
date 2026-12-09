package com.courier.modules.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotNull;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Set;

/** @param shiftEnd not after {@code shiftStart} = the next day; absent on a change = keep the current one */
public record AttendanceSettingsDto(@NotNull @JsonFormat(pattern = "HH:mm") LocalTime shiftStart,
                                    @JsonFormat(pattern = "HH:mm") LocalTime shiftEnd,
                                    @NotNull Set<@NotNull DayOfWeek> weeklyOff) { }
