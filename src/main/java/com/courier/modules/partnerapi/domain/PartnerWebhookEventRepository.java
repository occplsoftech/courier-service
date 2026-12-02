package com.courier.modules.partnerapi.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerWebhookEventRepository extends JpaRepository<PartnerWebhookEvent, UUID> {

    /** Due to send: any company (the sender binds each event's company). */
    @Query("select e from PartnerWebhookEvent e where e.state = 'PENDING' and e.nextAttemptAt <= :now order by e.nextAttemptAt")
    List<PartnerWebhookEvent> findDue(@Param("now") Instant now, org.springframework.data.domain.Pageable page);

    @Query("select coalesce(max(e.sequence), 0) from PartnerWebhookEvent e where e.shipmentId = :shipmentId")
    long lastSequence(@Param("shipmentId") UUID shipmentId);

    @Query("select e from PartnerWebhookEvent e where e.companyId = :companyId and e.customerId = :customerId order by e.createdAt desc")
    List<PartnerWebhookEvent> recent(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId,
                                     org.springframework.data.domain.Pageable page);
}
