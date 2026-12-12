package com.courier.modules.vendorbilling.domain;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ManifestBoxExceptionRepository extends JpaRepository<ManifestBoxException, UUID> {

    @Query("select e from ManifestBoxException e where e.companyId = :companyId and e.id = :id")
    Optional<ManifestBoxException> findWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select e from ManifestBoxException e where e.companyId = :companyId and e.manifestId = :manifestId order by e.kind, e.label")
    List<ManifestBoxException> findByManifest(@Param("companyId") UUID companyId, @Param("manifestId") UUID manifestId);

    /** Newest first; open ones only when {@code open} is true. */
    @Query("select e from ManifestBoxException e where e.companyId = :companyId and (:open = false or e.resolvedAt is null) "
            + "order by e.createdAt desc")
    List<ManifestBoxException> findRecent(@Param("companyId") UUID companyId, @Param("open") boolean open, Pageable page);
}
