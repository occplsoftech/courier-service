package com.courier.modules.tracking.api.dto;

import com.courier.modules.tracking.domain.DutySession;

import java.time.Instant;
import java.util.UUID;

public record DutyResponse(UUID id, Instant startedAt, Instant endedAt, String endReason, UUID branchId) {

    public static DutyResponse of(DutySession s) {
        return new DutyResponse(s.getId(), s.getStartedAt(), s.getEndedAt(), s.getEndReason(), s.getBranchId());
    }
}
