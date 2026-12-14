package com.courier.modules.company.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.UUID;

/**
 * A branch a co-loader, vendor or delivery boy is listed at in the outscan / DRS / manifest pickers (V265). A member
 * with no assignment is listed at every branch. Removing an assignment deletes the row.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "branch_assignments",
        uniqueConstraints = @UniqueConstraint(name = "uk_branch_assignments",
                columnNames = {"company_id", "member_type", "member_id", "branch_id"}))
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
public class BranchAssignment extends CompanyOwnedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "member_type", length = 20, nullable = false, updatable = false)
    private BranchAssignmentMemberType memberType;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "member_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID memberId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID branchId;
}
