package com.courier.modules.vendorbilling.application;

import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.domain.GstType;

import java.math.BigDecimal;
import java.util.UUID;

/** Everything a partner form or import row sets. Null text means empty. */
public record PartnerCommand(
        String name,
        UUID vendorBranchId,
        UUID coLoaderId,
        String contactPerson,
        String mobile,
        String email,
        String city,
        boolean pickupFromOffice,
        Integer creditDays,
        String notes,
        String gstin,
        GstType vendorGstType,
        BigDecimal vendorGstRate,
        GstType coLoaderGstType,
        BigDecimal coLoaderGstRate,
        String pan,
        Constitution constitution,
        String tdsSection,
        BigDecimal tdsRate,
        BigDecimal tdsSingleThreshold,
        BigDecimal tdsAnnualThreshold,
        boolean tdsExempt,
        String tdsExemptReason,
        Boolean carryNegativeBalance
) {
}
