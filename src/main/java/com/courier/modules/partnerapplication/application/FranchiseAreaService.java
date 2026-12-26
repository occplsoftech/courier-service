package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.application.BranchPincodeMappingService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.customer.domain.HomeBranchLookupPort;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PincodeServices;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.Place;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PlaceSearchResponse;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.RequestedPincode;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.ServiceCutoffs;
import com.courier.modules.partnerapplication.api.dto.FranchiseAreaDtos.AreasResponse;
import com.courier.modules.partnerapplication.api.dto.FranchiseAreaDtos.SaveAreasRequest;
import com.courier.modules.partnerapplication.domain.FranchiseServiceArea;
import com.courier.modules.partnerapplication.domain.FranchiseServiceAreaRepository;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A franchise keeps its own PIN codes: it adds more, chooses the services at each and sets their two cut-off times. A
 * company admin does the same for any franchise, and alone may remove a PIN code or move one over from the franchise's
 * hub, because that changes who delivers there. Every save is written on the application's timeline.
 *
 * <p>Which PIN codes the branch delivers follows {@link FranchiseBranchService}: DELIVERY needs a free one, SUPER takes the
 * free ones and leaves the rest, BOOKING is never mapped.
 */
@Service
@RequiredArgsConstructor
public class FranchiseAreaService {

    private static final String BRANCH_HEAD = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.BRANCH_MANAGER + "', '"
            + Roles.HUB_MANAGER + "')";
    private static final int NAMED_PINCODES = 20;

    private final PartnerApplicationRepository applications;
    private final PartnerApplicationHistoryRepository history;
    private final FranchiseServiceAreaRepository serviceAreas;
    private final FranchisePlaces places;
    private final BranchRepository branches;
    private final BranchPincodeMappingRepository mappings;
    private final BranchPincodeMappingService mappingService;
    private final HomeBranchLookupPort homeBranches;

    /** Asked at every sign-in to decide whether the menu shows, so it never fails: false for anyone else. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public boolean runsFranchise() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (!caller.hasRole(Roles.BRANCH_MANAGER) && !caller.hasRole(Roles.HUB_MANAGER)) {
            return false;
        }
        return CompanyContext.getCompanyId().flatMap(c -> homeBranches.branchOfUser(c, caller.userId())
                .flatMap(b -> applications.findByBranch(b, c))).isPresent();
    }

    @Transactional(readOnly = true)
    @PreAuthorize(BRANCH_HEAD)
    public AreasResponse get(UUID branchId) {
        return view(franchise(branchId));
    }

    @Transactional(readOnly = true)
    @PreAuthorize(BRANCH_HEAD)
    public PlaceSearchResponse searchPlaces(UUID branchId, String q) {
        return places.search(franchise(branchId).app().getCompanyId(), q);
    }

    @Transactional
    @PreAuthorize(BRANCH_HEAD)
    public AreasResponse save(UUID branchId, SaveAreasRequest r) {
        Franchise f = franchise(branchId);
        UUID companyId = f.app().getCompanyId();
        UUID ownId = f.branch().getId();
        if (!r.removed().isEmpty() && !f.office()) {
            throw new ForbiddenException("Only the office can remove a PIN code. Ask them to take it off.");
        }
        List<PincodeServices> rows = new ArrayList<>(r.added());
        rows.addAll(r.changed());
        Map<String, PincodeServices> wanted = FranchisePlaces.validated(rows);
        Set<String> removed = new LinkedHashSet<>(r.removed());
        removed.stream().filter(wanted::containsKey).findFirst().ifPresent(p -> {
            throw new BusinessRuleException("PIN code " + p + " is both changed and removed.");
        });

        // One save at a time per franchise: two at once would add the same PIN code twice.
        applications.findForUpdate(f.app().getId(), companyId);
        Map<String, List<FranchiseServiceArea>> present = present(f);
        List<BranchPincodeMapping> mapped = mappings.findByCompanyIdAndBranchIdOrderByCreatedAtAsc(companyId, ownId);
        Map<UUID, BranchPincodeMapping> own = mapped.stream()
                .collect(Collectors.toMap(BranchPincodeMapping::getPincodeId, Function.identity()));
        Map<String, UUID> known = known(present, own.keySet());

        List<String> twice = r.added().stream().map(PincodeServices::pincode).filter(known::containsKey).toList();
        if (!twice.isEmpty()) {
            throw new BusinessRuleException("Already in the list: " + some(twice) + ". Reload the page to see the latest.");
        }
        List<String> gone = new ArrayList<>(r.changed().stream().map(PincodeServices::pincode).toList());
        gone.addAll(removed);
        gone.removeIf(known::containsKey);
        if (!gone.isEmpty()) {
            throw new BusinessRuleException("No longer in the list: " + some(gone) + ". Reload the page to see the latest.");
        }

        List<String> added = r.added().stream().map(PincodeServices::pincode).toList();
        known.putAll(claim(f, added));
        List<String> changed = new ArrayList<>();
        wanted.forEach((pin, services) -> {
            if (write(f, pin, known.get(pin), present.getOrDefault(pin, List.of()), services.services())
                    && !added.contains(pin)) {
                changed.add(pin);
            }
        });
        for (String pin : removed) {
            present.getOrDefault(pin, List.of()).forEach(this::delete);
            BranchPincodeMapping m = own.get(known.get(pin));
            if (m != null) {
                mappingService.removePincode(ownId, m.getId());
            }
        }
        note(f.app(), added, changed, removed);
        serviceAreas.flush();
        return view(f);
    }

    /** The added PIN codes' master ids, each mapped to the branch as its type asks. */
    private Map<String, UUID> claim(Franchise f, List<String> added) {
        if (added.isEmpty()) {
            return Map.of();
        }
        UUID companyId = f.app().getCompanyId();
        UUID ownId = f.branch().getId();
        FranchiseType type = f.app().getFranchiseType();
        Map<String, PincodeRepository.Place> found = places.find(added).stream()
                .collect(Collectors.toMap(PincodeRepository.Place::getCode, Function.identity()));
        List<String> unknown = added.stream().filter(p -> !found.containsKey(p)).toList();
        if (!unknown.isEmpty()) {
            throw new BusinessRuleException("Not in the PIN code master: " + some(unknown) + ".");
        }
        Map<String, UUID> ids = new LinkedHashMap<>();
        added.forEach(p -> ids.put(p, found.get(p).getId()));
        if (type == FranchiseType.BOOKING) {
            return ids;
        }
        Map<UUID, BranchPincodeMapping> held = places.held(companyId, found.values());
        List<UUID> free = new ArrayList<>();
        List<BranchPincodeMapping> fromHub = new ArrayList<>();
        Map<String, BranchPincodeMapping> blocked = new LinkedHashMap<>();
        ids.forEach((pin, id) -> {
            BranchPincodeMapping holder = held.get(id);
            if (holder == null) {
                free.add(id);
            } else if (type != FranchiseType.SUPER) {
                if (f.office() && holder.getBranchId().equals(f.branch().getAssignedHubId())) {
                    fromHub.add(holder);
                    free.add(id);
                } else {
                    blocked.put(pin, holder);
                }
            }
        });
        if (!blocked.isEmpty()) {
            Map<UUID, String> names = places.names(companyId, blocked.values());
            throw new BusinessRuleException("Another branch delivers there: " + some(blocked.entrySet().stream()
                    .map(e -> e.getKey() + " (" + names.getOrDefault(e.getValue().getBranchId(), "another branch") + ")").toList())
                    + (f.office() ? ". Take them off that branch first." : ". Ask the office if they should be yours."));
        }
        fromHub.forEach(m -> mappingService.removePincode(m.getBranchId(), m.getId()));
        if (!fromHub.isEmpty()) {
            mappings.flush(); // the old rows go before the new ones: one branch per PIN code
        }
        if (!free.isEmpty()) {
            var result = mappingService.addToOwnBranch(ownId, free);
            if (!result.conflicts().isEmpty()) {
                throw new BusinessRuleException("PIN code " + result.conflicts().get(0).pincodeCode()
                        + " was just given to another branch. Reload the page and try again.");
            }
        }
        return ids;
    }

    /** Makes the PIN code's services exactly these. False when they already were. */
    private boolean write(Franchise f, String pin, UUID pincodeId, List<FranchiseServiceArea> now, List<ServiceCutoffs> services) {
        Map<PartnerService, FranchiseServiceArea> left = new EnumMap<>(PartnerService.class);
        now.forEach(a -> left.put(a.getService(), a));
        boolean changed = false;
        for (ServiceCutoffs s : services) {
            FranchiseServiceArea area = left.remove(s.service());
            if (area != null && area.getFirstCutoffTime().equals(s.firstCutoff())
                    && area.getSecondCutoffTime().equals(s.secondCutoff())) {
                continue;
            }
            if (area == null) {
                area = new FranchiseServiceArea();
                area.setCompanyId(f.app().getCompanyId());
                area.setApplicationId(f.app().getId());
                area.setBranchId(f.branch().getId());
                area.setPincodeId(pincodeId);
                area.setPincode(pin);
                area.setService(s.service());
            }
            area.setFirstCutoffTime(s.firstCutoff());
            area.setSecondCutoffTime(s.secondCutoff());
            serviceAreas.save(area);
            changed = true;
        }
        left.values().forEach(this::delete);
        return changed || !left.isEmpty();
    }

    private void delete(FranchiseServiceArea area) {
        area.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
        serviceAreas.save(area);
    }

    private void note(PartnerApplication a, Collection<String> added, Collection<String> changed, Collection<String> removed) {
        List<String> parts = new ArrayList<>();
        if (!added.isEmpty()) {
            parts.add("Added PIN codes: " + some(added) + ".");
        }
        if (!changed.isEmpty()) {
            parts.add("Changed services or cut-offs at: " + some(changed) + ".");
        }
        if (!removed.isEmpty()) {
            parts.add("Removed PIN codes: " + some(removed) + ".");
        }
        if (parts.isEmpty()) {
            return;
        }
        PartnerApplicationHistory h = new PartnerApplicationHistory();
        h.setCompanyId(a.getCompanyId());
        h.setApplicationId(a.getId());
        h.setAction(PartnerApplicationHistoryAction.AREAS_CHANGED);
        h.setNote(String.join(" ", parts));
        h.setChangedByUserId(SecurityUtils.getCurrentUserId().orElse(null));
        history.save(h);
    }

    // ---------------------------------------------------------------- helpers

    private record Franchise(PartnerApplication app, Branch branch, boolean office) {
    }

    /** The branch a company admin names; for anyone else their own, and naming another one is "not found". */
    private Franchise franchise(UUID requested) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        UUID companyId = CompanyContext.requireCompanyId();
        boolean office = caller.hasRole(Roles.COMPANY_ADMIN);
        Optional<UUID> own = office && requested != null ? Optional.empty() : homeBranches.branchOfUser(companyId, caller.userId());
        if (!office && requested != null && !own.filter(requested::equals).isPresent()) {
            throw new ResourceNotFoundException("Branch", requested);
        }
        UUID branchId = office && requested != null ? requested : own.orElseThrow(() -> new BusinessRuleException(
                office ? "Choose a franchise branch." : "You are not assigned to a branch."));
        Branch branch = branches.findByIdWithinCompany(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
        PartnerApplication app = applications.findByBranch(branchId, companyId).orElseThrow(() -> new BusinessRuleException(
                "This branch was not made from a franchise application, so it has no franchise PIN codes."));
        return new Franchise(app, branch, office);
    }

    private Map<String, List<FranchiseServiceArea>> present(Franchise f) {
        return serviceAreas.findByBranch(f.branch().getId(), f.app().getCompanyId()).stream()
                .collect(Collectors.groupingBy(FranchiseServiceArea::getPincode, TreeMap::new, Collectors.toList()));
    }

    /** Every PIN code of the franchise: with services, or only mapped to its branch by the office. */
    private Map<String, UUID> known(Map<String, List<FranchiseServiceArea>> present, Set<UUID> mapped) {
        Map<String, UUID> known = new TreeMap<>();
        present.forEach((pin, areas) -> known.put(pin, areas.get(0).getPincodeId()));
        Set<UUID> bare = new LinkedHashSet<>(mapped);
        bare.removeAll(known.values());
        places.byIds(bare).forEach(p -> known.put(p.getCode(), p.getId()));
        return known;
    }

    private AreasResponse view(Franchise f) {
        UUID companyId = f.app().getCompanyId();
        Map<String, List<FranchiseServiceArea>> present = present(f);
        Set<UUID> mapped = mappings.findByCompanyIdAndBranchIdOrderByCreatedAtAsc(companyId, f.branch().getId()).stream()
                .map(BranchPincodeMapping::getPincodeId).collect(Collectors.toSet());
        Set<String> pins = known(present, mapped).keySet();
        Map<String, Place> byCode = places.withHolders(companyId, places.find(pins)).stream()
                .collect(Collectors.toMap(Place::pincode, Function.identity()));
        return new AreasResponse(f.branch().getId(), f.branch().getBranchCode(), f.branch().getBranchName(),
                f.app().getFranchiseType(), f.office() ? f.branch().getAssignedHubId() : null, f.office(),
                pins.stream().map(p -> new RequestedPincode(p, byCode.get(p), present.getOrDefault(p, List.of()).stream()
                        .map(a -> new ServiceCutoffs(a.getService(), a.getFirstCutoffTime(), a.getSecondCutoffTime()))
                        .toList())).toList());
    }

    /** The first twenty and how many more: a message, or a note of at most 1000 characters. */
    private static String some(Collection<String> pins) {
        String named = pins.stream().limit(NAMED_PINCODES).collect(Collectors.joining(", "));
        return pins.size() > NAMED_PINCODES ? named + " and " + (pins.size() - NAMED_PINCODES) + " more" : named;
    }
}
