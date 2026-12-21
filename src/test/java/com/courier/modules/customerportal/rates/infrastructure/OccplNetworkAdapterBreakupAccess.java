package com.courier.modules.customerportal.rates.infrastructure;

import com.courier.modules.customerportal.rates.domain.ChargeLine;

import java.math.BigDecimal;
import java.util.List;

/** Test access to the adapter's package-private charge-code helper. */
public final class OccplNetworkAdapterBreakupAccess {

    private OccplNetworkAdapterBreakupAccess() {
    }

    public static BigDecimal chargeCode(List<ChargeLine> lines, String code) {
        return OccplNetworkAdapter.chargeCode(lines, code);
    }
}
