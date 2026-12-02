package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySession;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DutyService {

    /** Caller goes on duty; returns the already-open session if there is one. DELIVERY_PERSON only. */
    DutySession start();

    /** Caller ends duty; empty when they were not on duty. DELIVERY_PERSON only. */
    Optional<DutySession> end();

    /** Caller's open session, if any. DELIVERY_PERSON only. */
    Optional<DutySession> current();

    /** The user's open session, if any. Explicit ids, no caller check, for internal use. */
    Optional<DutySession> openSession(UUID companyId, UUID userId);

    /** The user's sessions overlapping the given Asia/Kolkata calendar day, earliest first. */
    List<DutySession> sessionsOn(UUID companyId, UUID userId, LocalDate dayIst);

    /** Closes every open session older than 16 h (cross-company); returns how many. */
    int autoCloseExpired();
}
