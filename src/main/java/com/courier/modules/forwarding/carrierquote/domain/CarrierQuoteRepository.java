package com.courier.modules.forwarding.carrierquote.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CarrierQuoteRepository extends JpaRepository<CarrierQuote, UUID> {

    @Query("select q from CarrierQuote q where q.id = :id and q.companyId = :companyId")
    Optional<CarrierQuote> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Quotes nobody booked are of no use once they have expired. */
    @Modifying
    @Transactional
    @Query("delete from CarrierQuote q where q.companyId = :companyId and q.booked = false and q.expiresAt < :before")
    int deleteUnbooked(@Param("companyId") UUID companyId, @Param("before") Instant before);
}
