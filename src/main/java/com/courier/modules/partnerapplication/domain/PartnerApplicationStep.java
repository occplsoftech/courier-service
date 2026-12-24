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

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Progress of one onboarding step of an application. No row until staff first save something for the step. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_application_steps")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerApplicationStep extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "application_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID applicationId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "step", nullable = false, length = 20, updatable = false)
    private OnboardingStep step;

    /** Codes of the ticked {@link OnboardingStep.Item}s, comma separated. */
    @Column(name = "checked_items", length = 500)
    private String checkedItems;

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "note", length = 1000)
    private String note;

    @Column(name = "completed_at")
    private Instant completedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "completed_by", columnDefinition = "BINARY(16)")
    private UUID completedBy;

    public boolean isCompleted() {
        return completedAt != null;
    }

    public Set<String> checked() {
        return checkedItems == null || checkedItems.isBlank() ? Set.of() : new LinkedHashSet<>(List.of(checkedItems.split(",")));
    }

    public void check(Collection<String> codes) {
        this.checkedItems = codes.isEmpty() ? null : String.join(",", codes);
    }
}
