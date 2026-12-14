package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.ApprovalDecision;
import com.courier.modules.partnerapplication.domain.ApprovalStep;

import java.time.Instant;
import java.util.UUID;

/** One of the three department approvals. {@code decision} is null while pending; {@code canDecide} is for the caller. */
public record ApprovalStepResponse(ApprovalStep step, String label, ApprovalDecision decision, String remarks,
                                   UUID decidedBy, String decidedByName, Instant decidedAt, boolean canDecide) {
}
