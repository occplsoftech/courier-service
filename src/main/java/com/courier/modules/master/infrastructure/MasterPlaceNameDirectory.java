package com.courier.modules.master.infrastructure;

import com.courier.modules.master.application.MasterNameResolver;
import com.courier.modules.master.domain.City;
import com.courier.modules.master.domain.CityRepository;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.DistrictRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataSpecifications;
import com.courier.modules.master.domain.RegionalZoneRepository;
import com.courier.modules.master.domain.StateRepository;
import com.courier.modules.tariff.application.PlaceNamePort;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** Batch name lookups of global places, one query per kind, for Zone Tariff's zones and rates. */
@Component
@RequiredArgsConstructor
public class MasterPlaceNameDirectory implements PlaceNamePort {

    private static final UUID PLATFORM = GlobalMasters.PLATFORM_COMPANY_ID;

    private final MasterNameResolver names;
    private final StateRepository states;
    private final DistrictRepository districts;
    private final CityRepository cities;
    private final RegionalZoneRepository regionalZones;

    @Override
    public Map<UUID, String> stateNames(Collection<UUID> ids) {
        return names.globalNamesById(states, ids);
    }

    @Override
    public Map<UUID, String> districtNames(Collection<UUID> ids) {
        return names.globalNamesById(districts, ids);
    }

    @Override
    public Map<UUID, String> cityNames(Collection<UUID> ids) {
        return names.globalNamesById(cities, ids);
    }

    @Override
    public Map<UUID, String> regionalZoneNames(Collection<UUID> ids) {
        return names.globalNamesById(regionalZones, ids);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> states() {
        return CompanyContext.runAs(PLATFORM, () -> {
            Map<UUID, String> found = new LinkedHashMap<>();
            states.findAll(MasterDataSpecifications.matching(MasterDataCriteria.none().withCompanyId(PLATFORM)))
                    .forEach(s -> found.put(s.getId(), s.getName()));
            return found;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> districtsOf(UUID stateId) {
        return CompanyContext.runAs(PLATFORM, () -> {
            Map<UUID, String> found = new LinkedHashMap<>();
            districts.findByCompanyIdAndStateIdOrderByDisplayOrderAscNameAsc(PLATFORM, stateId).forEach(d -> found.put(d.getId(), d.getName()));
            return found;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DistrictPlace> district(UUID districtId) {
        return CompanyContext.runAs(PLATFORM, () -> districts.findByIdWithinCompany(districtId, PLATFORM)
                .map(d -> new DistrictPlace(d.getId(), d.getName(), d.getStateId())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CityPlace> citiesOf(UUID stateId) {
        return CompanyContext.runAs(PLATFORM, () -> {
            Map<UUID, District> byId = districts.findByCompanyIdAndStateIdOrderByDisplayOrderAscNameAsc(PLATFORM, stateId).stream()
                    .collect(Collectors.toMap(District::getId, d -> d));
            return byId.isEmpty() ? List.of() : cities.findByCompanyIdAndDistrictIdIn(PLATFORM, byId.keySet()).stream()
                    .map(c -> place(c, byId.get(c.getDistrictId()))).toList();
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CityPlace> city(UUID cityId) {
        return CompanyContext.runAs(PLATFORM, () -> cities.findByIdWithinCompany(cityId, PLATFORM)
                .flatMap(c -> districts.findByIdWithinCompany(c.getDistrictId(), PLATFORM).map(d -> place(c, d))));
    }

    private static CityPlace place(City city, District district) {
        return new CityPlace(city.getId(), city.getName(), district.getName(), district.getStateId());
    }
}
