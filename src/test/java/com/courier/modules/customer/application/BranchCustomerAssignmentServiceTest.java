package com.courier.modules.customer.application;

import com.courier.modules.customer.domain.BranchBusinessCustomer;
import com.courier.modules.customer.domain.BranchBusinessCustomerRepository;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customer.domain.HomeBranchLookupPort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BranchCustomerAssignmentServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    @Mock private BranchBusinessCustomerRepository assignments;
    @Mock private CustomerRepository customers;
    @Mock private HomeBranchLookupPort branches;
    @Mock private AuditService auditService;

    private BranchCustomerAssignmentService service;

    @BeforeEach
    void setUp() {
        service = new BranchCustomerAssignmentService(assignments, customers, branches, auditService);
        CompanyContext.setCompanyId(COMPANY);
        when(branches.isActiveBranch(COMPANY, BRANCH)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static Customer customer(UUID id, CustomerType type, UUID company) {
        Customer c = new Customer();
        c.setId(id);
        c.setCompanyId(company);
        c.setCustomerType(type);
        return c;
    }

    private static BranchBusinessCustomer assigned(UUID customerId) {
        BranchBusinessCustomer a = BranchBusinessCustomer.builder().branchId(BRANCH).customerId(customerId).build();
        a.setCompanyId(COMPANY);
        return a;
    }

    @Test
    @DisplayName("saving a branch adds the newly ticked customers and removes the unticked ones")
    @SuppressWarnings("unchecked")
    void replaceAddsAndRemoves() {
        UUID keep = UUID.randomUUID(), drop = UUID.randomUUID(), add = UUID.randomUUID();
        when(assignments.findByCompanyIdAndBranchId(COMPANY, BRANCH)).thenReturn(List.of(assigned(keep), assigned(drop)));
        when(customers.findAllById(any())).thenReturn(List.of(customer(keep, CustomerType.BUSINESS, COMPANY),
                customer(add, CustomerType.BUSINESS, COMPANY)));

        var result = service.replace(BRANCH, List.of(keep, add));

        assertThat(result.added()).isEqualTo(1);
        assertThat(result.removed()).isEqualTo(1);
        ArgumentCaptor<Collection<UUID>> removed = ArgumentCaptor.forClass(Collection.class);
        verify(assignments).deleteAssignments(eq(COMPANY), eq(BRANCH), removed.capture());
        assertThat(removed.getValue()).containsExactly(drop);
        ArgumentCaptor<BranchBusinessCustomer> saved = ArgumentCaptor.forClass(BranchBusinessCustomer.class);
        verify(assignments).save(saved.capture());
        assertThat(saved.getValue().getCustomerId()).isEqualTo(add);
        assertThat(saved.getValue().getCompanyId()).isEqualTo(COMPANY);
        verify(auditService).record(eq(AuditAction.BRANCH_CUSTOMERS_ASSIGNED), eq("Branch"), eq(BRANCH), anyMap());
    }

    @Test
    @DisplayName("an empty list unassigns every customer of the branch")
    @SuppressWarnings("unchecked")
    void emptyListClearsBranch() {
        UUID a = UUID.randomUUID();
        when(assignments.findByCompanyIdAndBranchId(COMPANY, BRANCH)).thenReturn(List.of(assigned(a)));

        var result = service.replace(BRANCH, List.of());

        assertThat(result.removed()).isEqualTo(1);
        verify(assignments).deleteAssignments(eq(COMPANY), eq(BRANCH), eq(Set.of(a)));
    }

    @Test
    @DisplayName("an individual customer, or another company's, cannot be assigned")
    void refusesNonBusinessOrForeign() {
        UUID ind = UUID.randomUUID(), foreign = UUID.randomUUID();
        when(customers.findAllById(any())).thenReturn(List.of(customer(ind, CustomerType.INDIVIDUAL, COMPANY),
                customer(foreign, CustomerType.BUSINESS, UUID.randomUUID())));

        assertThatThrownBy(() -> service.replace(BRANCH, List.of(ind)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("business customers");
        assertThatThrownBy(() -> service.replace(BRANCH, List.of(foreign)))
                .isInstanceOf(BusinessRuleException.class);
        verify(assignments, never()).save(any());
    }

    @Test
    @DisplayName("an unknown or inactive branch is not found")
    void unknownBranch() {
        UUID other = UUID.randomUUID();
        assertThatThrownBy(() -> service.replace(other, List.of())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("saving the same list again changes nothing and audits nothing")
    void noChangeNoAudit() {
        UUID keep = UUID.randomUUID();
        when(assignments.findByCompanyIdAndBranchId(COMPANY, BRANCH)).thenReturn(List.of(assigned(keep)));
        when(customers.findAllById(any())).thenReturn(List.of(customer(keep, CustomerType.BUSINESS, COMPANY)));

        var result = service.replace(BRANCH, List.of(keep));

        assertThat(result.added()).isZero();
        assertThat(result.removed()).isZero();
        verify(auditService, never()).record(any(), any(), any(), anyMap());
    }
}
