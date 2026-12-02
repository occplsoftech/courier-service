package com.courier.modules.tracking.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DutySessionRepository extends JpaRepository<DutySession, UUID> {

    Optional<DutySession> findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(UUID companyId, UUID userId);

    /** Sessions overlapping [from, to): started before {@code to} and not ended before {@code from}. */
    @Query("select s from DutySession s where s.companyId = :companyId and s.userId = :userId "
            + "and s.startedAt < :to and (s.endedAt is null or s.endedAt >= :from) order by s.startedAt")
    List<DutySession> findOverlapping(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                      @Param("from") Instant from, @Param("to") Instant to);

    /** Cross-company: open sessions started before the cutoff, for {@code DutyAutoCloseJob} on a scheduler thread. */
    @Query("select s from DutySession s where s.endedAt is null and s.startedAt < :cutoff")
    List<DutySession> findAllOpenStartedBefore(@Param("cutoff") Instant cutoff);
}
