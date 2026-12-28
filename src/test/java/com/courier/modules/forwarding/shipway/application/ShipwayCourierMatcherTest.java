package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Carrier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ShipwayCourierMatcherTest {

    private static final List<Carrier> CARRIERS = new ArrayList<>();

    static {
        for (String n : List.of("Bluedart", "Bluedart Surface", "Delhivery", "DTDC", "Trackon", "Trackon Prime", "Fedex", "DHL",
                "UPS", "DPD", "Gati", "Gati KWE", "Ondot", "Xpress Bees", "Ccs Xpress", "Allied Xpress", "Parcel Express",
                "Go Courier", "ST Courier", "Skyking", "Falcon Courier", "Shree Maruti Courier", "Shree Anjani Courier",
                "The Professional Couriers", "Shree Tirupati Courier", "OCCPL Logistics")) {
            CARRIERS.add(new Carrier(CARRIERS.size() + 1, n));
        }
    }

    private static String match(String holder) {
        Carrier c = ShipwayCourierMatcher.match(holder, CARRIERS, "OCCPL COURIER");
        return c == null ? null : c.name();
    }

    @ParameterizedTest
    @CsvSource({"Trackon Couriers Pvt Ltd,Trackon", "Dehradun- Trackon,Trackon", "Trackon Prime - Pune,Trackon Prime",
            "Blue Dart - Baner,Bluedart", "Dns Bluedart,Bluedart", "Bluedart Surface,Bluedart Surface",
            "Delhivery.Com- Hk,Delhivery", "Dtdc - Pcmc,DTDC", "Fedex-M,Fedex", "Atl Dhl,DHL", "Ups - S,UPS",
            "Gati Logistics,Gati", "On Dot- Panipat,Ondot", "Xpressbees.Com,Xpress Bees", "Ccs Express,Ccs Xpress",
            "St Courier,ST Courier", "Dehradun-Skyking,Skyking", "Falcon Courier - Mumbai,Falcon Courier",
            "Ludhiana-Shree Maruti,Shree Maruti Courier", "ANJANI COURRIER,Shree Anjani Courier",
            "Shree Anjani - Pcmc,Shree Anjani Courier", "Professional Courier,The Professional Couriers",
            "Tirupati,Shree Tirupati Courier"})
    void findsTheCourierInTheName(String holder, String carrier) {
        assertThat(match(holder)).isEqualTo(carrier);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPRIYA FALCON", "MARUTI LAVEKAR", "AMIT GREENDART", "Green Dart Courier", "OCCPL", "Occpl Transport Pune",
            "Allied Key Mail Express Rmx", "Geetanjali Courier Delhi", "Bluedart (Rto Shipment)", "Self Drop", "GOPICHAND", "- ."})
    void leavesOtherNamesAlone(String holder) {
        assertThat(match(holder)).isNull();
    }

    @Test
    void twoCouriersThatFitEquallyAreNotGuessed() {
        List<Carrier> two = List.of(new Carrier(1, "Skynet"), new Carrier(2, "SKYNET"));
        assertThat(ShipwayCourierMatcher.match("Skynet", two, null)).isNull();
        assertThat(ShipwayCourierMatcher.match(null, two, null)).isNull();
    }
}
