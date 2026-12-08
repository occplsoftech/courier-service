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
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Which business customers each branch may see (V229). Company admin only: pick a branch, tick its business customers,
 * save. A customer may be assigned to several branches; one assigned to none is seen by the company admin only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BranchCustomerAssignmentService {

    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final BranchBusinessCustomerRepository assignments;
    private final CustomerRepository customers;
    private final HomeBranchLookupPort branches;
    private final AuditService auditService;

    /** One branch's change: how many customers were added and removed, and the branch's customers after it. */
    public record Result(UUID branchId, int added, int removed, List<UUID> customerIds) {
    }

    /** Every assignment of the company, for the screen (which branches each customer is in). */
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<BranchBusinessCustomer> all() {
        return assignments.findByCompanyId(requireCompany());
    }

    /** Makes {@code customerIds} exactly the business customers {@code branchId} may see. */
    @Transactional
    @PreAuthorize(ADMIN)
    public Result replace(UUID branchId, Collection<UUID> customerIds) {
        UUID companyId = requireCompany();
        if (branchId == null || !branches.isActiveBranch(companyId, branchId)) {
            throw new ResourceNotFoundException("Branch", branchId);
        }
        Set<UUID> wanted = customerIds == null ? Set.of()
                : customerIds.stream().filter(java.util.Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        if (!wanted.isEmpty()) {
            Set<UUID> business = customers.findAllById(wanted).stream()
                    .filter(c -> companyId.equals(c.getCompanyId()) && c.getCustomerType() == CustomerType.BUSINESS)
                    .map(Customer::getId).collect(Collectors.toSet());
            if (business.size() != wanted.size()) {
                throw new BusinessRuleException("Only this company's business customers can be assigned to a branch.");
            }
        }

        Set<UUID> current = assignments.findByCompanyIdAndBranchId(companyId, branchId).stream()
                .map(BranchBusinessCustomer::getCustomerId).collect(Collectors.toSet());
        Set<UUID> toRemove = new HashSet<>(current);
        toRemove.removeAll(wanted);
        Set<UUID> toAdd = new HashSet<>(wanted);
        toAdd.removeAll(current);

        if (!toRemove.isEmpty()) {
            assignments.deleteAssignments(companyId, branchId, toRemove);
        }
        for (UUID customerId : toAdd) {
            BranchBusinessCustomer a = BranchBusinessCustomer.builder().branchId(branchId).customerId(customerId).build();
            a.setCompanyId(companyId);
            assignments.save(a);
        }

        if (!toAdd.isEmpty() || !toRemove.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("branchId", branchId.toString());
            details.put("added", toAdd.size());
            details.put("removed", toRemove.size());
            details.put("total", wanted.size());
            auditService.record(AuditAction.BRANCH_CUSTOMERS_ASSIGNED, "Branch", branchId, details);
            log.info("Branch {} business customers: +{} -{} ({} now) in company {}", branchId, toAdd.size(), toRemove.size(),
                    wanted.size(), companyId);
        }
        return new Result(branchId, toAdd.size(), toRemove.size(), List.copyOf(wanted));
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }
}
