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
import java.util.Set;
import java.util.UUID;

public interface LocationPointRepository extends JpaRepository<LocationPoint, UUID> {

    /** Points with {@code from <= recordedAt < to}, oldest first. */
    @Query("select p from LocationPoint p where p.companyId = :companyId and p.userId = :userId "
            + "and p.recordedAt >= :from and p.recordedAt < :to order by p.recordedAt, p.id")
    List<LocationPoint> findBetween(@Param("companyId") UUID companyId, @Param("userId") UUID userId,
                                    @Param("from") Instant from, @Param("to") Instant to);

    Optional<LocationPoint> findFirstByCompanyIdAndUserIdOrderByRecordedAtDesc(UUID companyId, UUID userId);

    /** Timestamps already stored for a session within [from, to], used to skip points a retried batch repeats. */
    @Query("select p.recordedAt from LocationPoint p where p.dutySessionId = :sessionId "
            + "and p.recordedAt >= :from and p.recordedAt <= :to")
    Set<Instant> findRecordedAtBySession(@Param("sessionId") UUID sessionId,
                                         @Param("from") Instant from, @Param("to") Instant to);

    /**
     * Cross-company purge step: removes up to {@code limit} expired rows and returns how many went. Native
     * because JPQL has no DELETE ... LIMIT; each call is its own short transaction so locks are never held long.
     * A time-based purge needs no company filter, and a native statement bypasses the Hibernate company filter.
     */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM location_points WHERE recorded_at < :cutoff LIMIT :limit", nativeQuery = true)
    int deleteExpiredBatch(@Param("cutoff") Instant cutoff, @Param("limit") int limit);

    interface Fix {
        Instant getRecordedAt();

        BigDecimal getLat();

        BigDecimal getLng();

        Integer getAccuracyM();
    }

    /** One session's points, oldest first, across companies: for {@code TripTotalsJob}. */
    @Query(value = "SELECT recorded_at AS recordedAt, lat, lng, accuracy_m AS accuracyM FROM location_points "
            + "WHERE duty_session_id = :sessionId ORDER BY recorded_at", nativeQuery = true)
    List<Fix> findFixes(@Param("sessionId") byte[] sessionId);
}
