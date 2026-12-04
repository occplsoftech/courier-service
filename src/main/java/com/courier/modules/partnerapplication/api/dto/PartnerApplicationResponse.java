package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerService;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** An application as the admin app shows it. {@code pincodes} only on the single-application read. */
public record PartnerApplicationResponse(
        UUID id,
        String referenceNo,
        PartnerApplicationKind kind,
        PartnerApplicationStatus status,
        FranchiseType franchiseType,
        String ownerName,
        String firmName,
        String mobile,
        String whatsapp,
        String email,
        String officePincode,
        String officeArea,
        String officeCity,
        String officeDistrict,
        String officeState,
        String officeAddress,
        String businessExperience,
        Boolean logisticsExperience,
        String monthlyTurnover,
        String gstNumber,
        String udyamNumber,
        Instant mobileVerifiedAt,
        Instant createdAt,
        Instant updatedAt,
        List<Pincode> pincodes
) {
    public record Pincode(String pincode, String area, String district, String state, Set<PartnerService> services) {
    }
}
