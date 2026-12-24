package com.courier.modules.vendorbilling.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.manifest.application.CoLoaderService;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUser;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUserRepository;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Users → Change to vendor / co-loader: a delivery user who works for an outside partner. The login, roles and DRS picking
 * stay as they are; the user's deliveries from the chosen day are costed as the partner's and show in DRS / Manifest
 * Activities.
 */
@Service
@RequiredArgsConstructor
public class PartnerUserService {

    static final String ADMIN = BillingPartnerService.ADMIN;
    static final int MAX_DAYS_BACK = 62;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final PartnerDeliveryUserRepository links;
    private final CompanyUserRepository users;
    private final CoLoaderService coLoaderService;
    private final CoLoaderRepository coLoaders;
    private final BranchRepository branches;
    private final BillingPartnerRepository partners;
    private final BillingPartnerService partnerService;
    private final CostLineService costLines;
    private final AuditService audit;

    /** Who the user works for. {@code newCoLoaderName}: add this co-loader first. {@code from} null: today. */
    public record LinkCommand(PartnerRole role, UUID coLoaderId, String newCoLoaderName, UUID vendorBranchId, LocalDate from) {
    }

    /** {@code userName}: shown under the partner in Partner Master. */
    public record LinkView(UUID userId, String userName, PartnerRole role, UUID coLoaderId, UUID vendorBranchId, String partnerName, LocalDate from) {
    }

    /** {@code priced} / {@code unpriced}: lines written now for past deliveries. */
    public record LinkResult(LinkView link, int priced, int unpriced) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<LinkView> list() {
        UUID companyId = CompanyContext.requireCompanyId();
        List<PartnerDeliveryUser> all = links.findAllInCompany(companyId);
        if (all.isEmpty()) return List.of();
        // A deleted user is not found, and is left out.
        Map<UUID, String> names = users.findAllByIdInWithinCompany(all.stream().map(PartnerDeliveryUser::getUserId).toList(), companyId)
                .stream().collect(Collectors.toMap(User::getId, User::effectiveDisplayName));
        return all.stream().filter(l -> names.containsKey(l.getUserId()))
                .map(l -> view(l, names.get(l.getUserId()), nameOf(l))).toList();
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public LinkResult link(UUID userId, LinkCommand c) {
        UUID companyId = CompanyContext.requireCompanyId();
        User user = users.findByIdWithinCompany(userId, companyId).orElseThrow(() -> new ResourceNotFoundException("User", userId));
        if (c.role() == null) throw new BusinessRuleException("Choose vendor or co-loader.");
        LocalDate today = LocalDate.now(INDIA);
        LocalDate from = c.from() == null ? today : c.from();
        if (from.isAfter(today)) throw new BusinessRuleException("Choose a start date up to today.");
        if (from.isBefore(today.minusDays(MAX_DAYS_BACK))) {
            throw new BusinessRuleException("Choose a start date at most %d days back.".formatted(MAX_DAYS_BACK));
        }

        UUID coLoaderId = null;
        UUID vendorId = null;
        String name;
        if (c.role() == PartnerRole.CO_LOADER) {
            CoLoader cl = coLoader(c, user);
            coLoaderId = cl.getId();
            name = cl.getName();
            if (partners.findByCoLoader(companyId, coLoaderId).isEmpty()) addPartner(name, null, coLoaderId);
        } else {
            Branch b = vendor(companyId, c.vendorBranchId());
            vendorId = b.getId();
            name = b.getBranchName();
            if (partners.findByVendorBranch(companyId, vendorId).isEmpty()) addPartner(name, vendorId, null);
        }

        PartnerDeliveryUser l = links.findByUser(companyId, userId).orElseGet(() -> {
            PartnerDeliveryUser n = new PartnerDeliveryUser();
            n.setUserId(userId);
            return n;
        });
        l.setCoLoaderId(coLoaderId);
        l.setVendorBranchId(vendorId);
        l.setFromDate(from);
        links.saveAndFlush(l);
        audit.record(AuditAction.PARTNER_USER_LINKED, "User", userId,
                Map.of("user", user.getEmail(), "role", c.role().name(), "partner", name, "from", from.toString()));

        int[] n = costLines.recordForDeliveryUser(userId, from);
        return new LinkResult(view(l, user.effectiveDisplayName(), name), n[0], n[1]);
    }

    /** Back to staff: later deliveries are no longer the partner's. Lines already written stay. */
    @Transactional
    @PreAuthorize(ADMIN)
    public void unlink(UUID userId) {
        if (links.deleteByUser(CompanyContext.requireCompanyId(), userId) > 0) {
            audit.record(AuditAction.PARTNER_USER_UNLINKED, "User", userId);
        }
    }

    private CoLoader coLoader(LinkCommand c, User user) {
        if (c.newCoLoaderName() != null && !c.newCoLoaderName().isBlank()) {
            return coLoaderService.create(c.newCoLoaderName(), null, user.getMobile(), null);
        }
        if (c.coLoaderId() == null) throw new BusinessRuleException("Choose the co-loader, or enter a new one's name.");
        return coLoaderService.requireActive(c.coLoaderId());
    }

    private Branch vendor(UUID companyId, UUID branchId) {
        if (branchId == null) throw new BusinessRuleException("Choose the vendor.");
        Branch b = branches.findByIdWithinCompany(branchId, companyId).orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
        if (b.getBranchType() != BranchType.PICKUP_DELIVERY_PARTNER) {
            throw new BusinessRuleException("%s is not a Pickup-Delivery Partner branch.".formatted(b.getBranchName()));
        }
        return b;
    }

    /** The payee behind the vendor or co-loader, with the usual terms; its rate card, tax and bank are set in Partner Master. */
    private BillingPartner addPartner(String name, UUID vendorBranchId, UUID coLoaderId) {
        return partnerService.create(new PartnerCommand(name, vendorBranchId, coLoaderId, null, null, null, null, false, null, null,
                null, null, null, null, null, null, null, null, null, null, null, false, null, null));
    }

    private String nameOf(PartnerDeliveryUser l) {
        UUID companyId = CompanyContext.requireCompanyId();
        return l.getCoLoaderId() != null
                ? coLoaders.findWithinCompany(l.getCoLoaderId(), companyId).map(CoLoader::getName).orElse(null)
                : branches.findByIdWithinCompany(l.getVendorBranchId(), companyId).map(Branch::getBranchName).orElse(null);
    }

    private static LinkView view(PartnerDeliveryUser l, String userName, String name) {
        return new LinkView(l.getUserId(), userName, l.getCoLoaderId() != null ? PartnerRole.CO_LOADER : PartnerRole.VENDOR, l.getCoLoaderId(),
                l.getVendorBranchId(), name, l.getFromDate());
    }
}
