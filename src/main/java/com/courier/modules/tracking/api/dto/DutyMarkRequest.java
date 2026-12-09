package com.courier.modules.tracking.api.dto;

import com.courier.modules.tracking.application.DutyMark;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Optional body of going In or Out. A position that makes no sense is dropped, it never blocks the In or Out. */
public record DutyMarkRequest(UUID sessionId, Instant at, BigDecimal latitude, BigDecimal longitude, Integer accuracyM,
                              @Size(max = 500) String address, @Pattern(regexp = "APP|WEB") String source) {

    public static DutyMark toMark(DutyMarkRequest r) {
        return r == null ? DutyMark.NONE
                : new DutyMark(r.sessionId, r.at, r.latitude, r.longitude, r.accuracyM, r.address, r.source);
    }
}
