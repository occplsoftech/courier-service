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
import com.courier.shared.security.Roles;
import jakarta.persistence.EntityManager;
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
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Which branches a co-loader, vendor or delivery boy is listed at in the outscan / DRS / manifest pickers (V263). The
 * company admin ticks them; any staff user reads them so their pickers can be narrowed. A member with none is listed at
 * every branch. Nothing else (log-in, duty, self-DRS, billing) reads these.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BranchAssignmentService {

    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final BranchAssignmentRepository assignments;
    private final BranchRepository branches;
    private final EntityManager em;
    private final AuditService auditService;

    /** One member's change: how many branches were added and removed, and its branches after it. */
    public record Result(BranchAssignmentMemberType memberType, UUID memberId, int added, int removed,
                         List<UUID> branchIds) {
    }

    /** Every assignment of the company, for the pickers and the admin screens. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<BranchAssignment> all() {
        return assignments.findByCompanyId(requireCompany());
    }

    /** An active delivery boy ticked for a branch, for that branch's Delivery Boy picker. */
    public record DeliveryBoy(UUID id, String name, UUID homeBranchId) {
    }

    /**
     * The active delivery boys ticked for {@code branchId}. A branch manager's user list holds only users placed at the
     * branch; these are added to the picker so a delivery boy from another branch can still be chosen.
     */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<DeliveryBoy> deliveryBoysAt(UUID branchId) {
        UUID companyId = requireCompany();
        if (branchId == null) return List.of();
        List<UUID> ids = assignments.findMemberIds(companyId, BranchAssignmentMemberType.DELIVERY_BOY, branchId);
        if (ids.isEmpty()) return List.of();
        return em.createQuery("select u.id, u.displayName, u.firstName, u.lastName, u.branchId from CompanyUser u "
                        + "where u.companyId = :companyId and u.id in :ids and u.status = com.courier.modules.company.domain.UserStatus.ACTIVE",
                        Object[].class)
                .setParameter("companyId", companyId).setParameter("ids", ids).getResultList().stream()
                .map(r -> new DeliveryBoy((UUID) r[0], name((String) r[1], (String) r[2], (String) r[3]), (UUID) r[4]))
                .sorted(java.util.Comparator.comparing(DeliveryBoy::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static String name(String display, String first, String last) {
        if (display != null && !display.isBlank()) return display;
        return ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
    }

    /** Makes {@code branchIds} exactly the branches the member is listed at; empty = every branch. */
    @Transactional
    @PreAuthorize(ADMIN)
    public Result replace(BranchAssignmentMemberType memberType, UUID memberId, Collection<UUID> branchIds) {
        UUID companyId = requireCompany();
        if (memberType == null) throw new BusinessRuleException("Say whose branches these are.");
        requireMember(companyId, memberType, memberId);

        Set<UUID> wanted = branchIds == null ? Set.of()
                : branchIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        for (UUID branchId : wanted) {
            Branch b = branches.findByIdWithinCompany(branchId, companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
            if (b.getStatus() != BranchStatus.ACTIVE) {
                throw new BusinessRuleException("Branch " + b.getBranchName() + " is not active.");
            }
        }

        Set<UUID> current = assignments.findByCompanyIdAndMemberTypeAndMemberId(companyId, memberType, memberId).stream()
                .map(BranchAssignment::getBranchId).collect(Collectors.toSet());
        Set<UUID> toRemove = new HashSet<>(current);
        toRemove.removeAll(wanted);
        Set<UUID> toAdd = new HashSet<>(wanted);
        toAdd.removeAll(current);

        if (!toRemove.isEmpty()) {
            assignments.deleteAssignments(companyId, memberType, memberId, toRemove);
        }
        for (UUID branchId : toAdd) {
            BranchAssignment a = BranchAssignment.builder().memberType(memberType).memberId(memberId).branchId(branchId).build();
            a.setCompanyId(companyId);
            assignments.save(a);
        }

        if (!toAdd.isEmpty() || !toRemove.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("memberType", memberType.name());
            details.put("added", toAdd.size());
            details.put("removed", toRemove.size());
            details.put("total", wanted.size());
            auditService.record(AuditAction.BRANCH_ASSIGNMENTS_CHANGED, label(memberType), memberId, details);
            log.info("{} {} branches: +{} -{} ({} now) in company {}", memberType, memberId, toAdd.size(), toRemove.size(),
                    wanted.size(), companyId);
        }
        return new Result(memberType, memberId, toAdd.size(), toRemove.size(), List.copyOf(wanted));
    }

    private void requireMember(UUID companyId, BranchAssignmentMemberType type, UUID memberId) {
        if (memberId == null) throw new ResourceNotFoundException(label(type), null);
        boolean found = switch (type) {
            case CO_LOADER -> count("select count(c) from CoLoader c where c.id = :id and c.companyId = :companyId",
                    memberId, companyId) > 0;
            case DELIVERY_BOY -> count("select count(u) from CompanyUser u where u.id = :id and u.companyId = :companyId",
                    memberId, companyId) > 0;
            case VENDOR -> branches.findByIdWithinCompany(memberId, companyId)
                    .filter(b -> b.getBranchType() == BranchType.PICKUP_DELIVERY_PARTNER).isPresent();
        };
        if (!found) throw new ResourceNotFoundException(label(type), memberId);
    }

    private long count(String jpql, UUID id, UUID companyId) {
        return em.createQuery(jpql, Long.class).setParameter("id", id).setParameter("companyId", companyId)
                .getSingleResult();
    }

    private static String label(BranchAssignmentMemberType type) {
        return switch (type) {
            case CO_LOADER -> "Co-loader";
            case VENDOR -> "Vendor";
            case DELIVERY_BOY -> "Delivery boy";
        };
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }
}
