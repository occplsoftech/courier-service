package com.courier.modules.vendorbilling.application;

import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.Constitution;

import java.math.BigDecimal;

/**
 * The TDS rate a partner's payments are deducted at, before thresholds. Exempt (e.g. a transporter's declaration of 10 or
 * fewer goods vehicles, with PAN): 0. No PAN: 20%. A rate set on the partner wins; otherwise 1% for an individual or HUF
 * and 2% for others. Thresholds are applied on the statement (phase 4). Section numbers and rates are settings the CA
 * confirms, not law encoded here.
 */
public final class TdsRules {

    public static final BigDecimal NO_PAN_RATE = new BigDecimal("20.00");
    public static final BigDecimal INDIVIDUAL_RATE = new BigDecimal("1.00");
    public static final BigDecimal OTHERS_RATE = new BigDecimal("2.00");

    private TdsRules() {
    }

    public static BigDecimal effectiveRate(BillingPartner p) {
        if (p.isTdsExempt()) return BigDecimal.ZERO.setScale(2);
        if (p.getPan() == null || p.getPan().isBlank()) return NO_PAN_RATE;
        if (p.getTdsRate() != null) return p.getTdsRate();
        return defaultRate(p.getConstitution());
    }

    public static BigDecimal defaultRate(Constitution c) {
        return c == Constitution.INDIVIDUAL || c == Constitution.HUF ? INDIVIDUAL_RATE : OTHERS_RATE;
    }
}
