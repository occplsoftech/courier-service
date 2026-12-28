package com.courier.modules.master.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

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
}
