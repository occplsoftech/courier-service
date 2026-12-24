package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.application.BranchPincodeMappingService;
import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.command.CreateBranchCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.CreateFranchiseBranchRequest;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.FranchiseBranchResponse;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PincodeServices;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.Place;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PlaceSearchResponse;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.RequestedPincode;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.ServiceCutoffs;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.SetupResponse;
import com.courier.modules.partnerapplication.domain.FranchiseServiceArea;
import com.courier.modules.partnerapplication.domain.FranchiseServiceAreaRepository;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns an approved franchise application into a branch: its login, its PIN codes with the services and two cut-off
 * times of each, all in one transaction and once per application. SUPER becomes a hub, BOOKING a channel partner (CP),
 * DELIVERY a pickup-delivery partner (PDP).
 *
 * <p>A PIN code is mapped to one branch only, the one that delivers there. So a DELIVERY franchise must get all of its
 * PIN codes (one held by another branch stops the save, unless its own hub holds it: then it moves), a SUPER franchise
 * gets the free ones and leaves the rest where they are, and a BOOKING franchise is never mapped.
 */
@Service
@RequiredArgsConstructor
public class FranchiseBranchService {

    private static final String COMPANY_ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final PartnerApplicationRepository applications;
    private final PartnerApplicationPincodeRepository requested;
    private final PartnerApplicationHistoryRepository history;
    private final FranchiseServiceAreaRepository serviceAreas;
    private final FranchisePlaces places;
    private final BranchService branchService;
    private final BranchPincodeMappingService mappingService;
    private final BranchPincodeMappingRepository mappings;
    private final CompanyUserRepository users;

    // ---------------------------------------------------------------- what the form starts with

    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN)
    public SetupResponse setup(UUID id) {
        PartnerApplication a = ready(id);
        List<PartnerApplicationPincode> asked = requested.findByApplication(a.getId(), a.getCompanyId());
        Map<String, Place> byCode = places.withHolders(a.getCompanyId(),
                places.find(asked.stream().map(PartnerApplicationPincode::getPincode).toList())).stream()
                .collect(Collectors.toMap(Place::pincode, Function.identity()));
        String email = blankToNull(a.getEmail());
        boolean taken = email != null && users.findByEmail(email.toLowerCase(Locale.ROOT)).isPresent();
        return new SetupResponse(branchType(a.getFranchiseType()), a.getFirmName() == null ? a.getOwnerName() : a.getFirmName(),
                taken ? null : email, taken, a.getGstNumber(),
                asked.stream().map(p -> new RequestedPincode(p.getPincode(), byCode.get(p.getPincode()),
                        p.services().stream().map(s -> new ServiceCutoffs(s, p.getFirstCutoffTime(), p.getSecondCutoffTime()))
                                .toList())).toList());
    }

    /** By PIN code (or its first digits), else by the name of an area, taluka or district. */
    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN)
    public PlaceSearchResponse searchPlaces(UUID id, String q) {
        UUID companyId = load(id).getCompanyId();
        return places.search(companyId, q);
    }

    // ---------------------------------------------------------------- create

    @Transactional
    @PreAuthorize(COMPANY_ADMIN)
    public FranchiseBranchResponse create(UUID id, CreateFranchiseBranchRequest r) {
        PartnerApplication a = ready(id);
        UUID companyId = a.getCompanyId();
        FranchiseType type = a.getFranchiseType();
        if (a.getLocationTier() == null) {
            throw new BusinessRuleException("Choose the location tier first.");
        }
        if (type == FranchiseType.SUPER && r.hubId() != null) {
            throw new BusinessRuleException("A Super franchise is a hub itself. Leave its hub empty.");
        }
        Map<String, PincodeServices> wanted = FranchisePlaces.validated(r.pincodes());
        Map<String, PincodeRepository.Place> found = places.find(wanted.keySet()).stream()
                .collect(Collectors.toMap(PincodeRepository.Place::getCode, Function.identity()));
        List<String> unknown = wanted.keySet().stream().filter(p -> !found.containsKey(p)).toList();
        if (!unknown.isEmpty()) {
            throw new BusinessRuleException("Not in the pincode master: " + String.join(", ", unknown)
                    + ". Add them there first or remove them here.");
        }

        Map<UUID, BranchPincodeMapping> held = places.held(companyId, found.values());
        List<UUID> toMap = new ArrayList<>();
        List<BranchPincodeMapping> toMove = new ArrayList<>();
        List<String> deliveryPincodes = new ArrayList<>();
        List<String> moved = new ArrayList<>();
        List<String> kept = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        if (type != FranchiseType.BOOKING) {
            Map<UUID, String> names = places.names(companyId, held.values());
            for (String pin : wanted.keySet()) {
                UUID pincodeId = found.get(pin).getId();
                BranchPincodeMapping holder = held.get(pincodeId);
                if (holder != null && type == FranchiseType.SUPER) {
                    kept.add(pin);
                    continue;
                }
                if (holder != null && !holder.getBranchId().equals(r.hubId())) {
                    blocked.add(pin + " (" + names.getOrDefault(holder.getBranchId(), "another branch") + ")");
                    continue;
                }
                if (holder != null) {
                    toMove.add(holder);
                    moved.add(pin);
                }
                toMap.add(pincodeId);
                deliveryPincodes.add(pin);
            }
        }
        if (!blocked.isEmpty()) {
            throw new BusinessRuleException("Already with another branch: " + String.join(", ", blocked)
                    + ". Remove them here, or take them off that branch first.");
        }

        BranchService.BranchCreation made = branchService.create(command(a, r));
        Branch branch = made.branch();
        users.findByIdWithinCompany(made.userId(), companyId).ifPresent(u -> {
            u.setMustChangePassword(true);
            users.save(u);
        });
        if (r.hubId() != null) {
            branchService.assignHub(branch.getId(), r.hubId());
        }
        for (BranchPincodeMapping m : toMove) {
            mappingService.removePincode(m.getBranchId(), m.getId());
        }
        if (!toMove.isEmpty()) {
            mappings.flush(); // the old rows go before the new ones: one branch per PIN code
        }
        if (!toMap.isEmpty()) {
            var result = mappingService.addPincodes(branch.getId(), toMap);
            if (!result.conflicts().isEmpty()) {
                throw new BusinessRuleException("PIN code " + result.conflicts().get(0).pincodeCode()
                        + " was just given to another branch. Check the list and try again.");
            }
        }
        wanted.forEach((pin, services) -> services.services().forEach(s -> {
            FranchiseServiceArea area = new FranchiseServiceArea();
            area.setCompanyId(companyId);
            area.setApplicationId(a.getId());
            area.setBranchId(branch.getId());
            area.setPincodeId(found.get(pin).getId());
            area.setPincode(pin);
            area.setService(s.service());
            area.setFirstCutoffTime(s.firstCutoff());
            area.setSecondCutoffTime(s.secondCutoff());
            serviceAreas.save(area);
        }));

        // The version check on this row makes a second, simultaneous create fail and undo itself.
        a.setBranchId(branch.getId());
        applications.saveAndFlush(a);
        PartnerApplicationHistory h = new PartnerApplicationHistory();
        h.setCompanyId(companyId);
        h.setApplicationId(a.getId());
        h.setAction(PartnerApplicationHistoryAction.BRANCH_CREATED);
        h.setNote("Branch " + branch.getBranchName() + " (" + branch.getBranchCode() + ") with " + wanted.size()
                + (wanted.size() == 1 ? " PIN code" : " PIN codes") + ", login " + made.userEmail());
        h.setChangedByUserId(SecurityUtils.getCurrentUserId().orElse(null));
        history.save(h);
        return new FranchiseBranchResponse(branch.getId(), branch.getBranchCode(), branch.getBranchName(), made.userEmail(),
                made.temporaryPassword(), deliveryPincodes, moved, kept);
    }

    private static CreateBranchCommand command(PartnerApplication a, CreateFranchiseBranchRequest r) {
        FranchiseType type = a.getFranchiseType();
        String address = a.getOfficeAddress() == null ? "" : a.getOfficeAddress().trim();
        String gst = blankToNull(r.gstNumber());
        String pan = gst != null && gst.length() == 15 ? gst.substring(2, 12) : null;
        String[] owner = a.getOwnerName().trim().split("\\s+", 2);
        String remarks = "Franchise application " + a.getReferenceNo() + ". Owned by " + a.getOwnership().label() + ". "
                + a.getLocationTier().label() + ".";
        return new CreateBranchCommand(r.branchCode(), r.branchName(), branchType(type), blankToNull(a.getEmail()),
                a.getMobile(), null, null,
                blankToNull(address.substring(0, Math.min(255, address.length()))),
                address.length() > 255 ? address.substring(255) : null,
                "India", cut(a.getOfficeState()), cut(a.getOfficeCity()), cut(a.getOfficeDistrict()), cut(a.getOfficeTaluka()),
                a.getOfficePincode(), null, null, null, null, null,
                type != FranchiseType.DELIVERY, type != FranchiseType.BOOKING, true, null, null, null, null,
                remarks, gst, pan, null, null, null, null, null, null, null,
                new CreateBranchCommand.NewBranchUser(blankToNull(r.loginEmail()), owner[0], owner.length > 1 ? owner[1] : null,
                        a.getMobile(), null));
    }

    // ---------------------------------------------------------------- helpers

    private static BranchType branchType(FranchiseType type) {
        return switch (type) {
            case SUPER -> BranchType.HUB;
            case BOOKING -> BranchType.CP;
            case DELIVERY -> BranchType.PICKUP_DELIVERY_PARTNER;
            default -> throw new BusinessRuleException("Choose Super, Booking or Delivery franchise first.");
        };
    }

    /** Approved, of one of the three types, and without a branch yet. */
    private PartnerApplication ready(UUID id) {
        PartnerApplication a = load(id);
        if (a.getBranchId() != null) {
            throw new BusinessRuleException("The branch for this application is already created.");
        }
        if (a.getStatus() != PartnerApplicationStatus.APPROVED) {
            throw new BusinessRuleException("Accounts, IT & Tech and Operation must approve this application first.");
        }
        if (a.getFranchiseType() == null || !a.getFranchiseType().isOffered()) {
            throw new BusinessRuleException("Choose Super, Booking or Delivery franchise first.");
        }
        return a;
    }

    private PartnerApplication load(UUID id) {
        return PartnerApplicationService.franchise(applications.findByIdWithinCompany(id, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("PartnerApplication", id)));
    }

    private static String cut(String s) {
        return s == null || s.length() <= 100 ? s : s.substring(0, 100);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
