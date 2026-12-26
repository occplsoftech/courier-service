package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PincodeServices;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.Place;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PlaceSearchResponse;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.ServiceCutoffs;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** PIN codes for a franchise: found in the shared master, each with the branch that delivers there. No authorization. */
@Component
@RequiredArgsConstructor
class FranchisePlaces {

    static final int MAX_PLACES = 200;
    /** Matches nothing: the half of the place search that is not in use. */
    private static final String NOTHING = "";

    private final PincodeRepository pincodes;
    private final BranchPincodeMappingRepository mappings;
    private final BranchRepository branches;

    /** By PIN code (or its first digits), else by the name of an area, taluka or district. */
    PlaceSearchResponse search(UUID companyId, String q) {
        String text = q == null ? "" : q.trim();
        if (text.length() < 3) {
            throw new BusinessRuleException("Type at least 3 digits or letters.");
        }
        boolean digits = text.chars().allMatch(Character::isDigit);
        String like = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<PincodeRepository.Place> found = CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID,
                () -> pincodes.searchPlaces(GlobalMasters.PLATFORM_COMPANY_ID, digits ? like : NOTHING,
                        digits ? NOTHING : "%" + like, PageRequest.of(0, MAX_PLACES + 1)));
        boolean more = found.size() > MAX_PLACES;
        return new PlaceSearchResponse(withHolders(companyId, more ? found.subList(0, MAX_PLACES) : found), more);
    }

    List<PincodeRepository.Place> find(Collection<String> codes) {
        return codes.isEmpty() ? List.of() : CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID,
                () -> pincodes.findPlaces(GlobalMasters.PLATFORM_COMPANY_ID, codes));
    }

    List<PincodeRepository.Code> byIds(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID,
                () -> pincodes.findCodes(GlobalMasters.PLATFORM_COMPANY_ID, ids));
    }

    Map<UUID, BranchPincodeMapping> held(UUID companyId, Collection<PincodeRepository.Place> places) {
        return places.isEmpty() ? Map.of() : mappings.findByCompanyIdAndPincodeIdIn(companyId,
                        places.stream().map(PincodeRepository.Place::getId).toList()).stream()
                .collect(Collectors.toMap(BranchPincodeMapping::getPincodeId, Function.identity()));
    }

    Map<UUID, String> names(UUID companyId, Collection<BranchPincodeMapping> held) {
        Map<UUID, String> names = new HashMap<>();
        held.stream().map(BranchPincodeMapping::getBranchId).distinct().forEach(b ->
                branches.findByIdWithinCompany(b, companyId).ifPresent(x -> names.put(b, x.getBranchName())));
        return names;
    }

    List<Place> withHolders(UUID companyId, List<PincodeRepository.Place> found) {
        Map<UUID, BranchPincodeMapping> held = held(companyId, found);
        Map<UUID, String> names = names(companyId, held.values());
        return found.stream().map(p -> {
            UUID holder = held.containsKey(p.getId()) ? held.get(p.getId()).getBranchId() : null;
            return new Place(p.getCode(), p.getArea(), p.getTaluka(), p.getDistrict(), p.getState(), p.isServiceable(),
                    holder, holder == null ? null : names.getOrDefault(holder, "Another branch"));
        }).toList();
    }

    /** Every PIN code once, every service once with two cut-offs, the second later than the first. */
    static Map<String, PincodeServices> validated(List<PincodeServices> rows) {
        Map<String, PincodeServices> out = new LinkedHashMap<>();
        for (PincodeServices row : rows) {
            if (out.putIfAbsent(row.pincode(), row) != null) {
                throw new BusinessRuleException("PIN code " + row.pincode() + " is listed twice.");
            }
            Set<PartnerService> seen = EnumSet.noneOf(PartnerService.class);
            for (ServiceCutoffs s : row.services()) {
                if (!seen.add(s.service())) {
                    throw new BusinessRuleException("PIN code " + row.pincode() + " has the same service twice.");
                }
                if (s.firstCutoff() == null || s.secondCutoff() == null) {
                    throw new BusinessRuleException("Enter both cut-off times for every service at PIN code " + row.pincode() + ".");
                }
                if (!s.secondCutoff().isAfter(s.firstCutoff())) {
                    throw new BusinessRuleException("At PIN code " + row.pincode()
                            + ", the second cut-off must be later than the first.");
                }
            }
        }
        return out;
    }
}
