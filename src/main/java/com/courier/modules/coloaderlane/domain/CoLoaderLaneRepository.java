package com.courier.modules.coloaderlane.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CoLoaderLaneRepository extends JpaRepository<CoLoaderLane, UUID> {

    List<CoLoaderLane> findByCompanyId(UUID companyId);

    List<CoLoaderLane> findByCompanyIdAndToHubId(UUID companyId, UUID toHubId);

    @Query("select l from CoLoaderLane l where l.id = :id and l.companyId = :companyId")
    Optional<CoLoaderLane> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    boolean existsByCompanyIdAndFromHubIdAndToHubId(UUID companyId, UUID fromHubId, UUID toHubId);
}
