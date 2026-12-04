package com.courier.modules.partnerapplication.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddNoteRequest(@NotBlank(message = "Write a note") @Size(max = 1000) String note) {
}
