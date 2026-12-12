package com.courier.modules.manifest.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ManifestRepository extends JpaRepository<Manifest, UUID>,
        JpaSpecificationExecutor<Manifest> {

    @Query("select m from Manifest m where m.id = :id and m.companyId = :companyId")
    Optional<Manifest> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    boolean existsByCompanyIdAndManifestNumber(UUID companyId, String manifestNumber);

    /** Backs the Company Overview "Manifests Awaiting Dispatch" action-required tile. */
    long countByCompanyIdAndStatus(UUID companyId, ManifestStatus status);

    /** Backs the Branch Overview "Manifests Awaiting Dispatch" tile: manifests originating
     *  from the caller's own branch specifically, not the whole company. */
    long countByCompanyIdAndBookingBranchIdAndStatus(UUID companyId, UUID bookingBranchId, ManifestStatus status);

    /** A delivery person's own load sheets: the manifests they were dispatched as driver on, newest first. */
    List<Manifest> findByCompanyIdAndDriverUserIdAndStatusOrderByCreatedAtDesc(
            UUID companyId, UUID driverUserId, ManifestStatus status);

    /**
     * Manifests a vendor hub receives (vendor billing phase 8): the branch is the manifest's vendor or its delivery
     * branch, it has left, and it is not checked in yet or was checked in since {@code since}. Newest first.
     */
    @Query("select m from Manifest m where m.companyId = :companyId "
            + "and (m.vendorBranchId = :branchId or m.deliveryBranchId = :branchId) "
            + "and m.status <> com.courier.modules.manifest.domain.ManifestStatus.CREATED "
            + "and (m.hubReceivedAt is null or m.hubReceivedAt >= :since) "
            + "and m.dispatchedAt >= :leftSince order by m.dispatchedAt desc")
    List<Manifest> findForVendorHub(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId,
                                    @Param("since") java.time.Instant since, @Param("leftSince") java.time.Instant leftSince,
                                    org.springframework.data.domain.Pageable page);
}
