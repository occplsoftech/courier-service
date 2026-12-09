package com.courier.modules.tracking.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DutySessionRepository extends JpaRepository<DutySession, UUID> {

    Optional<DutySession> findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(UUID companyId, UUID userId);

    List<DutySession> findByCompanyIdAndEndedAtIsNull(UUID companyId);

    Optional<DutySession> findByIdAndCompanyIdAndUserId(UUID id, UUID companyId, UUID userId);

    /** Sessions overlapping [from, to): started before {@code to} and ended after {@code from}. */
    @Query("select s from DutySession s where s.companyId = :companyId and s.userId = :userId "
            + "and s.startedAt < :to and (s.endedAt is null or s.endedAt > :from) order by s.startedAt")
    List<DutySession> findOverlapping(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                      @Param("from") Instant from, @Param("to") Instant to);

    /** Cross-company: open sessions started before the cutoff, for {@code DutyAutoCloseJob} on a scheduler thread. */
    @Query("select s from DutySession s where s.endedAt is null and s.startedAt < :cutoff")
    List<DutySession> findAllOpenStartedBefore(@Param("cutoff") Instant cutoff);

    /** One In/Out without the entity around it: the report reads tens of thousands. */
    record InOut(UUID id, UUID userId, Instant startedAt, Instant endedAt, String endReason, BigDecimal inLat,
                 BigDecimal inLng, String inAddress, BigDecimal outLat, BigDecimal outLng, String outAddress,
                 Integer distanceM, Integer waitingSeconds) {
    }

    /** Sessions with {@code from <= In < to}; of one person, or of everyone when {@code userId} is null. */
    @Query("select new com.courier.modules.tracking.domain.DutySessionRepository$InOut(s.id, s.userId, s.startedAt, "
            + "s.endedAt, s.endReason, s.inLat, s.inLng, s.inAddress, s.outLat, s.outLng, s.outAddress, s.distanceM, "
            + "s.waitingSeconds) from DutySession s where s.companyId = :companyId "
            + "and (:userId is null or s.userId = :userId) and s.startedAt >= :from and s.startedAt < :to")
    List<InOut> findStartedBetween(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                   @Param("from") Instant from, @Param("to") Instant to);

    // ---- Background jobs: across companies, plain SQL, so neither the company filter nor the entity version is involved.
    // ---- A figure written by a job must never make a person's own Out fail as "changed meanwhile".

    /** Sessions whose distance may still change: open, or ended after {@code endedAfter}; only those with points. */
    @Query(value = "SELECT s.id FROM duty_sessions s WHERE s.deleted = FALSE AND s.started_at > :startedAfter "
            + "AND (s.ended_at IS NULL OR s.ended_at > :endedAfter) "
            + "AND EXISTS (SELECT 1 FROM location_points p WHERE p.duty_session_id = s.id)", nativeQuery = true)
    List<byte[]> findIdsToMeasure(@Param("startedAfter") Instant startedAfter, @Param("endedAfter") Instant endedAfter);

    @Transactional
    @Modifying
    @Query(value = "UPDATE duty_sessions SET distance_m = :distance, waiting_seconds = :waiting WHERE id = :id", nativeQuery = true)
    int saveTrip(@Param("id") byte[] id, @Param("distance") int distanceM, @Param("waiting") int waitingSeconds);

    interface Position {
        BigDecimal getLat();

        BigDecimal getLng();
    }

    /** Positions of an In or Out since {@code since} that have no address yet, newest first. */
    @Query(value = "(SELECT in_lat AS lat, in_lng AS lng, started_at AS at FROM duty_sessions "
            + "WHERE deleted = FALSE AND started_at > :since AND in_lat IS NOT NULL AND in_address IS NULL) UNION ALL "
            + "(SELECT out_lat, out_lng, ended_at FROM duty_sessions "
            + "WHERE deleted = FALSE AND started_at > :since AND out_lat IS NOT NULL AND out_address IS NULL) "
            + "ORDER BY at DESC LIMIT 500", nativeQuery = true)
    List<Position> findWithoutAddress(@Param("since") Instant since);

    @Transactional
    @Modifying
    @Query(value = "UPDATE duty_sessions SET in_address = :address "
            + "WHERE started_at > :since AND in_lat = :lat AND in_lng = :lng AND in_address IS NULL", nativeQuery = true)
    int saveInAddress(@Param("since") Instant since, @Param("lat") BigDecimal lat, @Param("lng") BigDecimal lng,
                      @Param("address") String address);

    @Transactional
    @Modifying
    @Query(value = "UPDATE duty_sessions SET out_address = :address "
            + "WHERE started_at > :since AND out_lat = :lat AND out_lng = :lng AND out_address IS NULL", nativeQuery = true)
    int saveOutAddress(@Param("since") Instant since, @Param("lat") BigDecimal lat, @Param("lng") BigDecimal lng,
                       @Param("address") String address);
}
