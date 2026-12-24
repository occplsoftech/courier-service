package com.courier.modules.pincodedemand.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.UUID;

/** What the office decided for a PIN code people ask for and we do not serve. One per PIN code, changed in place. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "pincode_plans")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PincodePlan extends CompanyOwnedEntity {

    @Column(name = "pincode", nullable = false, length = 6, updatable = false)
    private String pincode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 10)
    private PincodePlanStatus status;

    /** Who will deliver there. Only for a planned switch-on. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)")
    private UUID branchId;

    @Column(name = "starts_on")
    private LocalDate startsOn;

    @Column(name = "note", length = 300)
    private String note;
}
