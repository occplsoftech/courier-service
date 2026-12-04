package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;

import java.time.Instant;
import java.util.UUID;

/** One timeline entry; {@code changedByName} is null for the applicant's own submission. */
public record PartnerApplicationHistoryResponse(
        UUID id,
        PartnerApplicationHistoryAction action,
        PartnerApplicationStatus fromStatus,
        PartnerApplicationStatus toStatus,
        String note,
        UUID changedByUserId,
        String changedByName,
        Instant createdAt
) {
}
