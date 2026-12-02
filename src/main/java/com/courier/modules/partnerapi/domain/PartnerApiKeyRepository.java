package com.courier.modules.partnerapi.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerApiKeyRepository extends JpaRepository<PartnerApiKey, UUID> {

    /** Any company: a call carries only the access key. */
    @Query("select k from PartnerApiKey k where k.accessKey = :accessKey")
    Optional<PartnerApiKey> findByAccessKey(@Param("accessKey") String accessKey);

    @Query("select k from PartnerApiKey k where k.companyId = :companyId and k.customerId = :customerId order by k.createdAt desc")
    List<PartnerApiKey> findForCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);
}
