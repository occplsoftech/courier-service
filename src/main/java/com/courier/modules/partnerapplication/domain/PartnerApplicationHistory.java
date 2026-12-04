package com.courier.modules.partnerapplication.domain;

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

import java.util.UUID;

/** One entry in an application's timeline: submitted, a status change or a note. Never edited, only added. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_application_history")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerApplicationHistory extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "application_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID applicationId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "action", nullable = false, length = 20, updatable = false)
    private PartnerApplicationHistoryAction action;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "from_status", length = 20, updatable = false)
    private PartnerApplicationStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "to_status", length = 20, updatable = false)
    private PartnerApplicationStatus toStatus;

    @Column(name = "note", length = 1000, updatable = false)
    private String note;

    /** Null for the applicant's own submission. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "changed_by_user_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID changedByUserId;
}
