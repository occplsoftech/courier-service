package com.courier.modules.vendorbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/**
 * A delivery user who works for an outside partner (V289): a co-loader or a vendor (Pickup-Delivery Partner branch), never
 * both. The user keeps the login and is picked on a DRS like staff; deliveries from {@link #fromDate} are costed as the
 * partner's. No row: the user is staff.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_delivery_users")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerDeliveryUser extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "user_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID userId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "co_loader_id", columnDefinition = "BINARY(16)")
    private UUID coLoaderId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "vendor_branch_id", columnDefinition = "BINARY(16)")
    private UUID vendorBranchId;

    /** The first day (India) whose deliveries count as the partner's work. */
    @Column(name = "from_date", nullable = false)
    private LocalDate fromDate;
}
