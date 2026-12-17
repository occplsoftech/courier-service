package com.courier.modules.districtfreight.api;

import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The /calculate response carries the default-rate mark (V276), false unless the calculation set it. */
class DistrictLevelFreightMapperDefaultRateTest {

    private final DistrictLevelFreightMapper mapper =
            new DistrictLevelFreightMapper(mock(BranchLookupPort.class), mock(DistrictLookupPort.class));

    private static FreightCalculationResult result() {
        return new FreightCalculationResult(UUID.randomUUID(), UUID.randomUUID(), "PUNE", "Pune", UUID.randomUUID(),
                "PUN", "Pune", UUID.randomUUID(), "411001", "Pune", new BigDecimal("5"), "1-15 KG",
                new BigDecimal("20.00"), new BigDecimal("100.00"), false, BigDecimal.ZERO, new BigDecimal("100.00"));
    }

    @Test
    void defaultRateExposedOnCalculateResponse() {
        assertThat(result().defaultRate()).isFalse();
        assertThat(mapper.toResponse(result()).defaultRate()).isFalse();
        assertThat(mapper.toResponse(result().withDefaultRate(true)).defaultRate()).isTrue();
        assertThat(result().withDefaultRate(true).withTatHours(24).defaultRate()).isTrue();
    }
}
