package com.courier.modules.master.application;

import com.courier.modules.master.domain.NetworkCoverage;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.ServiceNetwork;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Pincode Master Sheet's per-network switches (all six networks). */
class PincodeSheetSwitchTest {

    @Test
    @DisplayName("switching on keeps the network's ODA and TAT; an unset ODA reads as not ODA")
    void onKeepsOdaAndTat() {
        assertThat(PincodeServiceImpl.changed(new NetworkCoverage(false, true, 48), true, null, null)).isEqualTo(new NetworkCoverage(true, true, 48));
        assertThat(PincodeServiceImpl.changed(new NetworkCoverage(null, null, null), true, null, null)).isEqualTo(new NetworkCoverage(true, false, null));
    }

    @Test
    @DisplayName("switching off changes only on/off")
    void offOnlyFlag() {
        assertThat(PincodeServiceImpl.changed(new NetworkCoverage(true, false, 24), false, null, null)).isEqualTo(new NetworkCoverage(false, false, 24));
    }

    @Test
    @DisplayName("ODA and TAT change on their own, leaving on/off as it is")
    void odaAndTat() {
        assertThat(PincodeServiceImpl.changed(new NetworkCoverage(true, false, 24), null, true, null)).isEqualTo(new NetworkCoverage(true, true, 24));
        assertThat(PincodeServiceImpl.changed(new NetworkCoverage(true, false, 24), null, null, 72)).isEqualTo(new NetworkCoverage(true, false, 72));
    }

    @Test
    @DisplayName("all six networks can be switched from the sheet; a missing network cannot")
    void allSixNetworks() {
        for (ServiceNetwork n : ServiceNetwork.values()) {
            assertThatCode(() -> PincodeServiceImpl.requireSwitchable(n)).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> PincodeServiceImpl.requireSwitchable(null)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a network switched on at a pincode that is off switches the pincode on, prepaid and pickup back, COD left off")
    void switchingOnOpensThePincode() {
        Pincode p = new Pincode();
        p.setServiceable(false);
        p.setCodAvailable(false);
        p.setPrepaidAvailable(false);
        p.setPickupAvailable(false);
        PincodeServiceImpl.switchPincodeOn(p);
        assertThat(p.isServiceable()).isTrue();
        assertThat(p.isPrepaidAvailable()).isTrue();
        assertThat(p.isPickupAvailable()).isTrue();
        assertThat(p.isCodAvailable()).isFalse();
    }

    @Test
    @DisplayName("a pincode already on keeps its own COD / prepaid / pickup flags")
    void alreadyOnUntouched() {
        Pincode p = new Pincode();
        p.setServiceable(true);
        p.setCodAvailable(true);
        p.setPrepaidAvailable(true);
        p.setPickupAvailable(false);
        PincodeServiceImpl.switchPincodeOn(p);
        assertThat(p.isPickupAvailable()).isFalse();
        assertThat(p.isCodAvailable()).isTrue();
    }

    @Test
    @DisplayName("Document, Surface and Air switches land in their own coverage columns")
    void classicNetworksStored() {
        Pincode p = new Pincode();
        for (ServiceNetwork n : new ServiceNetwork[]{ServiceNetwork.DOCUMENT, ServiceNetwork.SURFACE, ServiceNetwork.AIR}) {
            p.setCoverage(n, new NetworkCoverage(false, false, null));
            p.setCoverage(n, PincodeServiceImpl.changed(p.coverage(n), true, null, 48));
            assertThat(p.coverage(n)).isEqualTo(new NetworkCoverage(true, false, 48));
        }
        assertThat(p.coverage(ServiceNetwork.PREMIUM).serviceable()).isNull();
    }
}
