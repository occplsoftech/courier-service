package com.courier.modules.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Set;

/**
 * One person's own shift. Each absent value = the company's.
 *
 * @param shiftEnd  not after {@code shiftStart} = the next day (night shift)
 * @param weeklyOff empty = no weekly off at all
 */
public record ShiftDto(@JsonFormat(pattern = "HH:mm") LocalTime shiftStart,
                       @JsonFormat(pattern = "HH:mm") LocalTime shiftEnd,
                       Set<DayOfWeek> weeklyOff) { }
