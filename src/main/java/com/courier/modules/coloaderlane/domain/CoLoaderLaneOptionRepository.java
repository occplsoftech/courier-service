package com.courier.modules.coloaderlane.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CoLoaderLaneOptionRepository extends JpaRepository<CoLoaderLaneOption, UUID> {

    List<CoLoaderLaneOption> findByCompanyIdAndLaneIdIn(UUID companyId, Collection<UUID> laneIds);
}
