package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.AreaType;
import com.courier.modules.partnerapplication.domain.ClientService;
import com.courier.modules.partnerapplication.domain.FranchiseOwnership;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.LocationTier;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.modules.partnerapplication.domain.RiderVehicle;
import com.courier.modules.partnerapplication.domain.WorkType;

import java.time.Instant;
import java.time.LocalTime;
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
        String officeTaluka,
        String officeZone,
        String officeAddress,
        String businessExperience,
        Boolean logisticsExperience,
        String monthlyTurnover,
        String annualIncome,
        String gstNumber,
        String udyamNumber,
        Boolean hasOffice,
        Integer officeAreaSqft,
        Boolean hasVehicles,
        Integer twoWheelers,
        Integer threeWheelers,
        Integer fourWheelers,
        Integer staffCount,
        String reason,
        Instant mobileVerifiedAt,
        Instant createdAt,
        Instant updatedAt,
        FranchiseOwnership ownership,
        LocationTier locationTier,
        /** The branch made from this application; its code and name only on the single-application read. */
        UUID branchId,
        String branchCode,
        String branchName,
        List<Pincode> pincodes,
        AreaType areaType,
        /** What the applicant's area type points to; staff choose the tier itself. */
        LocationTier suggestedTier,
        String industryServed,
        String nearestAirport,
        Integer airportDistanceKm,
        String existingTieUps,
        Integer shipmentsPerDay,
        String keyShippers,
        String mapLink,
        String leadSource,
        // Delivery partner only.
        RiderVehicle vehicleType,
        Boolean hasDrivingLicence,
        Boolean hasSmartphone,
        WorkType workType,
        String canStart,
        // Business client only; services is null for the other kinds.
        String designation,
        String goodsType,
        String usualWeight,
        Set<ClientService> clientServices,
        String shipsTo
) {
    public record Pincode(String pincode, String area, String taluka, String district, String state, String zone,
                          Set<PartnerService> services, LocalTime firstCutoff, LocalTime secondCutoff) {
    }
}
