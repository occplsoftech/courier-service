package com.courier.modules.master.application;

import com.courier.modules.master.application.port.PincodePostalLookupProvider;
import com.courier.modules.master.domain.Area;
import com.courier.modules.master.domain.AreaRepository;
import com.courier.modules.master.domain.City;
import com.courier.modules.master.domain.CityRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeArea;
import com.courier.modules.master.domain.PincodeAreaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PincodeAreaMoveTest {

    private static final UUID PLATFORM = GlobalMasters.PLATFORM_COMPANY_ID;

    private final PincodeAreaRepository links = mock(PincodeAreaRepository.class);
    private final AreaRepository areas = mock(AreaRepository.class);
    private final CityRepository cities = mock(CityRepository.class);
    private final PincodeAreaService service = new PincodeAreaService(links, areas, cities, mock(MasterNameResolver.class),
            mock(PincodePostalLookupProvider.class), mock(GeographyAutoResolver.class), mock(AreaService.class));

    private final Pincode pincode = new Pincode();
    private final PincodeArea old = new PincodeArea();
    private final UUID ganganagar = UUID.randomUUID();
    private final UUID tiruvallur = UUID.randomUUID();

    @BeforeEach
    void filedUnderTheOldArea() {
        pincode.setId(UUID.randomUUID());
        old.setPincodeId(pincode.getId());
        old.setAreaId(area(ganganagar));
        old.setPrimary(true);
        when(links.findByCompanyIdAndPincodeIdOrderByPrimaryDescCreatedAtAsc(PLATFORM, pincode.getId())).thenReturn(List.of(old));
        when(links.findByCompanyIdAndPincodeIdAndAreaId(any(), any(), any())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("moved to another district (602103: Rajasthan to Tamil Nadu): the old area leaves the pincode")
    void anotherDistrict() {
        UUID moved = area(tiruvallur);
        pincode.setAreaId(moved);

        service.syncAreas(pincode);

        verify(links).delete(old);
        verify(links).saveAndFlush(argThat(l -> l.getAreaId().equals(moved) && l.isPrimary()));
    }

    @Test
    @DisplayName("moved within the district: the old area stays, no longer primary")
    void sameDistrict() {
        pincode.setAreaId(area(ganganagar));

        service.syncAreas(pincode);

        verify(links, never()).delete(any());
        assertThat(old.isPrimary()).isFalse();
    }

    @Test
    @DisplayName("an edit that keeps the area leaves its link alone")
    void sameArea() {
        pincode.setAreaId(old.getAreaId());

        service.syncAreas(pincode);

        verify(links, never()).delete(any());
        assertThat(old.isPrimary()).isTrue();
    }

    private UUID area(UUID districtId) {
        City city = new City();
        city.setId(UUID.randomUUID());
        city.setDistrictId(districtId);
        Area area = new Area();
        area.setId(UUID.randomUUID());
        area.setCityId(city.getId());
        when(cities.findByIdWithinCompany(city.getId(), PLATFORM)).thenReturn(Optional.of(city));
        when(areas.findByIdWithinCompany(area.getId(), PLATFORM)).thenReturn(Optional.of(area));
        return area.getId();
    }
}
