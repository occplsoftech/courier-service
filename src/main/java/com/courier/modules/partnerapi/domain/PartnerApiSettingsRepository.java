package com.courier.modules.partnerapi.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerApiSettingsRepository extends JpaRepository<PartnerApiSettings, UUID> {

    @Query("select s from PartnerApiSettings s where s.companyId = :companyId and s.customerId = :customerId")
    Optional<PartnerApiSettings> findForCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);

    /** Locks the row: the AWB serial is taken under it, so two bookings never get the same number. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PartnerApiSettings s where s.id = :id")
    Optional<PartnerApiSettings> lockById(@Param("id") UUID id);

    @Query("select s from PartnerApiSettings s where s.companyId = :companyId and s.awbPrefix = :prefix")
    Optional<PartnerApiSettings> findByPrefix(@Param("companyId") UUID companyId, @Param("prefix") String prefix);
}
