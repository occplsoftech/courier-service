package com.courier.modules.vendorbilling.portal;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.PartnerStatementRepository;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Who may use the partner portal (phase 7): the branch manager of a Pickup-Delivery Partner branch that is linked to a
 * billing partner. They see that partner's own cost lines and its statements once sent (never a draft). Co-loaders have
 * no logins; admins act for them. Used from {@code @PreAuthorize} as {@code @partnerPortalAccess}.
 */
@Component("partnerPortalAccess")
@RequiredArgsConstructor
public class PartnerPortalAccess {

    static final String NOT_A_PARTNER = "Partner billing is for the branch manager of a delivery partner that is set up for billing.";

    private final UserService users;
    private final BranchService branches;
    private final BillingPartnerRepository partners;
    private final PartnerStatementRepository statements;

    /** The billing partner the caller manages, if any. Admins and platform users are not partners. */
    public Optional<BillingPartner> callerPartner() {
        Optional<AuthenticatedUser> caller = SecurityUtils.getCurrentUser();
        if (caller.isEmpty()) return Optional.empty();
        AuthenticatedUser u = caller.get();
        if (u.isPlatformTier() || u.hasRole(Roles.COMPANY_ADMIN) || !u.hasRole(Roles.BRANCH_MANAGER)) return Optional.empty();
        UUID branchId = users.getById(u.userId()).getBranchId();
        if (branchId == null) return Optional.empty();
        if (branches.getById(branchId).getBranchType() != BranchType.PICKUP_DELIVERY_PARTNER) return Optional.empty();
        return partners.findByVendorBranch(CompanyContext.requireCompanyId(), branchId);
    }

    public BillingPartner requirePartner() {
        return callerPartner().orElseThrow(() -> new ForbiddenException(NOT_A_PARTNER));
    }

    /** The caller is the partner on this statement and it has been sent to them (not a draft). */
    public boolean ownsStatement(UUID statementId) {
        Optional<BillingPartner> p = callerPartner();
        if (p.isEmpty() || statementId == null) return false;
        return statements.findWithinCompany(statementId, CompanyContext.requireCompanyId())
                .filter(s -> s.getPartnerId().equals(p.get().getId()) && s.getStatus() != StatementStatus.DRAFT)
                .isPresent();
    }
}
