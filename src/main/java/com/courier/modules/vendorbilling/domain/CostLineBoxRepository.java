package com.courier.modules.vendorbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CostLineBoxRepository extends JpaRepository<CostLineBox, UUID> {

    @Query("select b from CostLineBox b where b.companyId = :companyId and b.costLineId = :lineId")
    List<CostLineBox> findByLine(@Param("companyId") UUID companyId, @Param("lineId") UUID lineId);

    /** Boxes already billed (live) on this leg, segment and attempt: they are not billed again. */
    @Query("select b from CostLineBox b where b.companyId = :companyId and b.leg = :leg and b.segmentId = :segmentId "
            + "and b.attempt = :attempt and b.live = 1 and b.boxId in :boxIds")
    List<CostLineBox> findLive(@Param("companyId") UUID companyId, @Param("leg") Leg leg, @Param("segmentId") UUID segmentId,
                               @Param("attempt") int attempt, @Param("boxIds") Collection<UUID> boxIds);
}
