package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PartnerCollectionRepository extends JpaRepository<PartnerCollection, UUID> {

    @Query("select c from PartnerCollection c where c.companyId = :companyId and c.costLineId = :lineId")
    List<PartnerCollection> findByLine(@Param("companyId") UUID companyId, @Param("lineId") UUID lineId);

    /** The active shares of these delivery lines: what a statement billing them adds. */
    @Query("select c from PartnerCollection c where c.companyId = :companyId and c.costLineId in :lineIds "
            + "and c.status = com.courier.modules.vendorbilling.domain.CollectionStatus.ACTIVE order by c.shipmentRef, c.component")
    List<PartnerCollection> findActiveForLines(@Param("companyId") UUID companyId, @Param("lineIds") Collection<UUID> lineIds);
}
