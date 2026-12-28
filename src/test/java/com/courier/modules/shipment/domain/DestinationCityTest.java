package com.courier.modules.shipment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DestinationCityTest {

    private static String shown(String saved, BookedVia via) {
        return DestinationCity.of(Shipment.builder().toCity(saved).bookedVia(via).build());
    }

    @Test
    @DisplayName("a report shows the city without its area; an international destination is shown whole")
    void cityAlone() {
        assertThat(shown("Bibvewadi, Pune City", BookedVia.QUICK)).isEqualTo("Pune City");
        assertThat(shown("Pune City", BookedVia.PORTAL)).isEqualTo("Pune City");
        assertThat(shown("TOKYO, Japan", BookedVia.INTERNATIONAL)).isEqualTo("TOKYO, Japan");
        assertThat(shown(null, null)).isNull();
    }
}
