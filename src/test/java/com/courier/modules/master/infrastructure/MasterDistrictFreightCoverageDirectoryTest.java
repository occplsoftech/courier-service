package com.courier.modules.master.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.courier.modules.master.domain.Area;
import com.courier.modules.master.domain.AreaRepository;
import com.courier.modules.master.domain.City;
import com.courier.modules.master.domain.CityRepository;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.DistrictRepository;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MasterDistrictFreightCoverageDirectoryTest {

    @Test
    @DisplayName("the destination names the area and its city, once when they share a name")
    void place() {
        assertThat(MasterDistrictFreightCoverageDirectory.place("Bibvewadi", "Pune City")).isEqualTo("Bibvewadi, Pune City");
        assertThat(MasterDistrictFreightCoverageDirectory.place("Chiplun", "Chiplun")).isEqualTo("Chiplun");
        assertThat(MasterDistrictFreightCoverageDirectory.place("CHIPLUN ", "Chiplun")).isEqualTo("Chiplun");
        assertThat(MasterDistrictFreightCoverageDirectory.place("Pune", "Pune City")).isEqualTo("Pune, Pune City");
    }

    @Test
    @DisplayName("the city shown is the town, not the locality or taluka its city record is named after")
    void cityShown() {
        assertThat(PincodeCityName.of("122016", "Industrial Complex Dundahera", "Industrial Complex Dundahera", "Gurgaon")).isEqualTo("Gurgaon");
        assertThat(PincodeCityName.of("122002", "DLF QE", "Dlf Qe", "Gurgaon")).isEqualTo("Gurgaon");
        assertThat(PincodeCityName.of("122103", "Sohna", "Sohna", "Gurgaon")).isEqualTo("Sohna");
        assertThat(PincodeCityName.of("416005", "Gur Market Yard", "Karvir", "Kolhapur")).isEqualTo("Kolhapur");
        assertThat(PincodeCityName.of("462001", "Bhopal", "Huzur", "Bhopal")).isEqualTo("Bhopal");
        assertThat(PincodeCityName.of("474008", "Gwalior Fort", "Gird", "Gwalior")).isEqualTo("Gwalior");
        // Left as they are.
        assertThat(PincodeCityName.of("413520", "Ausa", "Ausa", "Latur")).isEqualTo("Ausa");
        assertThat(PincodeCityName.of("411045", "N.I.A.", "Pune City", "Pune")).isEqualTo("Pune City");
        assertThat(PincodeCityName.of("440019", "C.R.P.F. Nagpur", "Nagpur (Urban)", "Nagpur")).isEqualTo("Nagpur (Urban)");
        assertThat(PincodeCityName.of("415010", "Satararoad", "Koregaon", "Satara")).isEqualTo("Koregaon");
        assertThat(PincodeCityName.of(null, null, "Chiplun", null)).isEqualTo("Chiplun");
    }

    @Test
    @DisplayName("a booking without a picked area still saves the city after the pincode's own name")
    void pincodeWithoutArea() {
        UUID id = UUID.randomUUID();
        var pincode = mock(Pincode.class);
        var area = mock(Area.class);
        var city = mock(City.class);
        var district = mock(District.class);
        when(pincode.getCode()).thenReturn("122016");
        when(pincode.getName()).thenReturn("Industrial Complex Dundahera");
        when(pincode.getAreaId()).thenReturn(id);
        when(area.getCityId()).thenReturn(id);
        when(city.getName()).thenReturn("Industrial Complex Dundahera");
        when(city.getDistrictId()).thenReturn(id);
        when(district.getName()).thenReturn("Gurgaon");
        var pincodes = mock(PincodeRepository.class);
        var areas = mock(AreaRepository.class);
        var cities = mock(CityRepository.class);
        var districts = mock(DistrictRepository.class);
        when(pincodes.findByCodeWithinCompany(eq("122016"), any())).thenReturn(Optional.of(pincode));
        when(areas.findByIdWithinCompany(any(), any())).thenReturn(Optional.of(area));
        when(cities.findByIdWithinCompany(any(), any())).thenReturn(Optional.of(city));
        when(districts.findByIdWithinCompany(any(), any())).thenReturn(Optional.of(district));
        var directory = new MasterDistrictFreightCoverageDirectory(pincodes, areas, cities, districts, null);
        assertThat(directory.findByPincode("122016").orElseThrow().cityName()).isEqualTo("Industrial Complex Dundahera, Gurgaon");
    }
}
