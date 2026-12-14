package com.courier.modules.company.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Co-loader / vendor / delivery boy ↔ branch assignments (V265). */
public interface BranchAssignmentRepository extends JpaRepository<BranchAssignment, UUID> {

    List<BranchAssignment> findByCompanyId(UUID companyId);

    List<BranchAssignment> findByCompanyIdAndMemberTypeAndMemberId(UUID companyId, BranchAssignmentMemberType memberType,
                                                                   UUID memberId);

    boolean existsByCompanyIdAndMemberTypeAndMemberIdAndBranchId(UUID companyId, BranchAssignmentMemberType memberType,
                                                                 UUID memberId, UUID branchId);

    @Query("select a.memberId from BranchAssignment a where a.companyId = :companyId and a.memberType = :memberType "
            + "and a.branchId = :branchId")
    List<UUID> findMemberIds(@Param("companyId") UUID companyId, @Param("memberType") BranchAssignmentMemberType memberType,
                             @Param("branchId") UUID branchId);

    @Modifying
    @Query("delete from BranchAssignment a where a.companyId = :companyId and a.memberType = :memberType "
            + "and a.memberId = :memberId and a.branchId in :branchIds")
    int deleteAssignments(@Param("companyId") UUID companyId, @Param("memberType") BranchAssignmentMemberType memberType,
                          @Param("memberId") UUID memberId, @Param("branchIds") Collection<UUID> branchIds);
}
