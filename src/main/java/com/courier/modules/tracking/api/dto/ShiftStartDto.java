package com.courier.modules.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalTime;

/** One person's own shift start; absent = the company's. */
public record ShiftStartDto(@JsonFormat(pattern = "HH:mm") LocalTime shiftStart) { }
