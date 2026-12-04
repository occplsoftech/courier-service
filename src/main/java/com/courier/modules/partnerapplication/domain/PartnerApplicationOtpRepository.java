package com.courier.modules.partnerapplication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PartnerApplicationOtpRepository extends JpaRepository<PartnerApplicationOtp, UUID> {

    /** Codes sent to this mobile since {@code since}, newest first. */
    @Query("select o from PartnerApplicationOtp o where o.companyId = :companyId and o.mobile = :mobile "
            + "and o.createdAt >= :since order by o.createdAt desc")
    List<PartnerApplicationOtp> findRecent(@Param("companyId") UUID companyId, @Param("mobile") String mobile,
                                           @Param("since") Instant since);
}
