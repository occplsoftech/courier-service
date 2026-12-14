package com.courier.modules.company.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchAssignment;
import com.courier.modules.company.domain.BranchAssignmentMemberType;
import com.courier.modules.company.domain.BranchAssignmentRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.company.domain.BranchType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.courier.modules.company.domain.BranchAssignmentMemberType.CO_LOADER;
import static com.courier.modules.company.domain.BranchAssignmentMemberType.DELIVERY_BOY;
import static com.courier.modules.company.domain.BranchAssignmentMemberType.VENDOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BranchAssignmentServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();
    private static final UUID NASHIK = UUID.randomUUID();

    @Mock private BranchAssignmentRepository assignments;
    @Mock private BranchRepository branches;
    @Mock private EntityManager em;
    @Mock private AuditService auditService;
    @SuppressWarnings("unchecked")
    private final TypedQuery<Long> query = mock(TypedQuery.class);

    private BranchAssignmentService service;

    @BeforeEach
    void setUp() {
        service = new BranchAssignmentService(assignments, branches, em, auditService);
        CompanyContext.setCompanyId(COMPANY);
        for (UUID id : List.of(PUNE, MUMBAI, NASHIK)) {
            when(branches.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(branch(id, BranchType.BRANCH, BranchStatus.ACTIVE)));
        }
        when(em.createQuery(anyString(), eq(Long.class))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getSingleResult()).thenReturn(1L);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static Branch branch(UUID id, BranchType type, BranchStatus status) {
        Branch b = new Branch();
        b.setId(id);
        b.setCompanyId(COMPANY);
        b.setBranchName("B-" + id.toString().substring(0, 4));
        b.setBranchType(type);
        b.setStatus(status);
        return b;
    }

    private static BranchAssignment assigned(BranchAssignmentMemberType type, UUID branchId) {
        BranchAssignment a = BranchAssignment.builder().memberType(type).memberId(MEMBER).branchId(branchId).build();
        a.setCompanyId(COMPANY);
        return a;
    }

    @Test
    void savingAddsNewlyTickedBranchesAndRemovesUnticked() {
        when(assignments.findByCompanyIdAndMemberTypeAndMemberId(COMPANY, CO_LOADER, MEMBER))
                .thenReturn(List.of(assigned(CO_LOADER, PUNE), assigned(CO_LOADER, MUMBAI)));

        var result = service.replace(CO_LOADER, MEMBER, List.of(PUNE, NASHIK));

        assertThat(result.added()).isEqualTo(1);
        assertThat(result.removed()).isEqualTo(1);
        assertThat(result.branchIds()).containsExactlyInAnyOrder(PUNE, NASHIK);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> removed = ArgumentCaptor.forClass(Collection.class);
        verify(assignments).deleteAssignments(eq(COMPANY), eq(CO_LOADER), eq(MEMBER), removed.capture());
        assertThat(removed.getValue()).containsExactly(MUMBAI);
        ArgumentCaptor<BranchAssignment> saved = ArgumentCaptor.forClass(BranchAssignment.class);
        verify(assignments).save(saved.capture());
        assertThat(saved.getValue().getBranchId()).isEqualTo(NASHIK);
        assertThat(saved.getValue().getCompanyId()).isEqualTo(COMPANY);
        verify(auditService).record(eq(AuditAction.BRANCH_ASSIGNMENTS_CHANGED), eq("Co-loader"), eq(MEMBER), anyMap());
    }

    @Test
    void emptyListClearsEveryBranch_andNoChangeWritesNoAudit() {
        when(assignments.findByCompanyIdAndMemberTypeAndMemberId(COMPANY, DELIVERY_BOY, MEMBER))
                .thenReturn(List.of(assigned(DELIVERY_BOY, PUNE)));
        var cleared = service.replace(DELIVERY_BOY, MEMBER, List.of());
        assertThat(cleared.branchIds()).isEmpty();
        verify(assignments).deleteAssignments(COMPANY, DELIVERY_BOY, MEMBER, Set.of(PUNE));

        when(assignments.findByCompanyIdAndMemberTypeAndMemberId(COMPANY, CO_LOADER, MEMBER))
                .thenReturn(List.of(assigned(CO_LOADER, PUNE)));
        service.replace(CO_LOADER, MEMBER, List.of(PUNE));
        verify(auditService, never()).record(eq(AuditAction.BRANCH_ASSIGNMENTS_CHANGED), eq("Co-loader"), any(), anyMap());
    }

    @Test
    void vendorMustBeAPickupAndDeliveryPartnerBranch() {
        when(branches.findByIdWithinCompany(MEMBER, COMPANY)).thenReturn(Optional.of(branch(MEMBER, BranchType.BRANCH, BranchStatus.ACTIVE)));
        assertThatThrownBy(() -> service.replace(VENDOR, MEMBER, List.of(PUNE))).isInstanceOf(ResourceNotFoundException.class);

        when(branches.findByIdWithinCompany(MEMBER, COMPANY))
                .thenReturn(Optional.of(branch(MEMBER, BranchType.PICKUP_DELIVERY_PARTNER, BranchStatus.ACTIVE)));
        assertThat(service.replace(VENDOR, MEMBER, List.of(PUNE)).branchIds()).containsExactly(PUNE);
    }

    @Test
    void unknownMemberOrInactiveBranchIsRefused() {
        when(query.getSingleResult()).thenReturn(0L);
        assertThatThrownBy(() -> service.replace(CO_LOADER, MEMBER, List.of(PUNE))).isInstanceOf(ResourceNotFoundException.class);

        when(query.getSingleResult()).thenReturn(1L);
        when(branches.findByIdWithinCompany(NASHIK, COMPANY)).thenReturn(Optional.of(branch(NASHIK, BranchType.BRANCH, BranchStatus.INACTIVE)));
        assertThatThrownBy(() -> service.replace(DELIVERY_BOY, MEMBER, List.of(NASHIK)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not active");
        verify(assignments, never()).save(any());
    }
}
