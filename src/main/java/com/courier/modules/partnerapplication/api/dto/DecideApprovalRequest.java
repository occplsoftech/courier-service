package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.ApprovalDecision;
import com.courier.modules.partnerapplication.domain.ApprovalStep;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /partner-applications/{id}/approvals}. A reason (remarks) is required to reject. */
public record DecideApprovalRequest(@NotNull(message = "Choose a step") ApprovalStep step,
                                    @NotNull(message = "Approve or reject") ApprovalDecision decision,
                                    @Size(max = 1000) String remarks) {
}
