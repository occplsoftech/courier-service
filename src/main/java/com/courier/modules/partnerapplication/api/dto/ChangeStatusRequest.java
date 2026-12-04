package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code PATCH /partner-applications/{id}/status}. A reason is required for ON_HOLD and REJECTED. */
public record ChangeStatusRequest(@NotNull(message = "Choose a status") PartnerApplicationStatus status,
                                  @Size(max = 1000) String note) {
}
