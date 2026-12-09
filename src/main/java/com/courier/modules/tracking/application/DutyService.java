package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySession;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DutyService {

    /** Caller goes In (a delivery person: on duty); returns the already-open session unchanged if there is one. Staff only. */
    DutySession start(DutyMark mark);

    default DutySession start() {
        return start(DutyMark.NONE);
    }

    /**
     * Caller goes Out; empty when there was nothing to end. With a session id only that session is touched: ended if
     * open, or given its real Out if it had been closed after 16 h.
     */
    Optional<DutySession> end(DutyMark mark);

    default Optional<DutySession> end() {
        return end(DutyMark.NONE);
    }

    /** Caller's open session, if any. Staff only. */
    Optional<DutySession> current();

    /** The user's open session, if any. Explicit ids, no caller check, for internal use. */
    Optional<DutySession> openSession(UUID companyId, UUID userId);

    /** Every open session of the company. Explicit ids, no caller check, for internal use. */
    List<DutySession> openSessions(UUID companyId);

    /** The user's sessions overlapping the given Asia/Kolkata calendar day, earliest first. */
    List<DutySession> sessionsOn(UUID companyId, UUID userId, LocalDate dayIst);

    /** Closes every open session older than 16 h (cross-company); returns how many. */
    int autoCloseExpired();
}
