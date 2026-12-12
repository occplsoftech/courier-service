package com.courier.modules.vendorbilling.application;

import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort.CoverageRef;
import com.courier.modules.master.domain.CityRepository;
import com.courier.modules.master.domain.DistrictRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Reads the shared geography (owned by the platform company) for rate lanes: what a pincode resolves to, and the names
 * of cities and districts.
 */
@Component
@RequiredArgsConstructor
public class LaneDirectory {

    private final PincodeCoverageLookupPort coverage;
    private final PincodeRepository pincodes;
    private final CityRepository cities;
    private final DistrictRepository districts;

    /** A pincode as lanes see it. */
    public record PlaceRef(String pincode, String placeName, UUID cityId, String cityName, UUID districtId,
                           String districtName, String zone, boolean oda) {
    }

    @Transactional(readOnly = true)
    public Optional<PlaceRef> place(String pincode) {
        if (pincode == null || pincode.isBlank()) return Optional.empty();
        String code = pincode.trim();
        Optional<CoverageRef> ref = coverage.findByPincode(code);
        if (ref.isEmpty()) return Optional.empty();
        CoverageRef r = ref.get();
        String zone = CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () -> pincodes
                .findByCodeWithinCompany(code, GlobalMasters.PLATFORM_COMPANY_ID).map(p -> p.getZone()).orElse(null));
        return Optional.of(new PlaceRef(r.pincodeCode(), r.cityName(), r.cityId(), cityName(r.cityId()), r.districtId(),
                r.districtName(), zone, r.odaApplicable()));
    }

    @Transactional(readOnly = true)
    public String cityName(UUID id) {
        if (id == null) return null;
        return CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () -> cities
                .findByIdWithinCompany(id, GlobalMasters.PLATFORM_COMPANY_ID).map(c -> c.getName()).orElse(null));
    }

    @Transactional(readOnly = true)
    public String districtName(UUID id) {
        if (id == null) return null;
        return CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () -> districts
                .findByIdWithinCompany(id, GlobalMasters.PLATFORM_COMPANY_ID).map(d -> d.getName()).orElse(null));
    }
}
