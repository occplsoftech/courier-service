package com.courier.modules.tariff.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Global places: display names, many at a time, and the states, districts and cities a rate sheet may name. Implemented in {@code modules/master}. */
public interface PlaceNamePort {

    Map<UUID, String> stateNames(Collection<UUID> ids);

    Map<UUID, String> districtNames(Collection<UUID> ids);

    Map<UUID, String> cityNames(Collection<UUID> ids);

    Map<UUID, String> regionalZoneNames(Collection<UUID> ids);

    /** Every state, by id. */
    Map<UUID, String> states();

    /** Every district of a state, by id. */
    Map<UUID, String> districtsOf(UUID stateId);

    Optional<DistrictPlace> district(UUID districtId);

    /** Every city (taluka) of a state. */
    List<CityPlace> citiesOf(UUID stateId);

    Optional<CityPlace> city(UUID cityId);

    record DistrictPlace(UUID id, String name, UUID stateId) {
    }

    record CityPlace(UUID id, String name, String districtName, UUID stateId) {

        /** As a rate sheet names it without doubt: "Shirur (Pune)". */
        public String sheetName() {
            return name + " (" + districtName + ")";
        }
    }
}
