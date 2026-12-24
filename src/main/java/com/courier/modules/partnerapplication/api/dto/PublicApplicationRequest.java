package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.AreaType;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalTime;
import java.util.List;
import java.util.Set;

/**
 * Body of {@code POST /public/partner-applications}: the "Join with us" franchise form; the one-time code sent to
 * {@link #mobile} is optional. {@link #website} is a hidden honeypot field the form leaves empty; anything in it is a bot.
 */
@Schema(name = "PublicPartnerApplicationRequest")
public record PublicApplicationRequest(
        @NotBlank(message = "Enter your mobile number") @Size(max = 20) String mobile,
        @Size(max = 10) String code,
        @NotNull(message = "Choose a franchise type") FranchiseType franchiseType,
        @NotBlank(message = "Enter the applicant's name") @Size(max = 150) String ownerName,
        @Size(max = 150) String firmName,
        @Size(max = 20) String whatsapp,
        @Size(max = 255) String email,
        @NotBlank(message = "Enter the office PIN code") @Size(max = 6) String officePincode,
        @NotBlank(message = "Enter the full office address") @Size(max = 500) String officeAddress,
        @Size(max = 40) String businessExperience,
        Boolean logisticsExperience,
        @Size(max = 40) String monthlyTurnover,
        @Size(max = 40) String annualIncome,
        @Size(max = 15) String gstNumber,
        @Size(max = 30) String udyamNumber,
        Boolean hasOffice,
        Integer officeAreaSqft,
        Boolean hasVehicles,
        Integer twoWheelers,
        Integer threeWheelers,
        Integer fourWheelers,
        Integer staffCount,
        @NotEmpty(message = "Add at least one serviceable PIN code") @Size(max = 50) List<@Valid Pincode> pincodes,
        @Size(max = 2000, message = "Keep the reason under 2000 characters") String reason,
        boolean consent,
        @Size(max = 200) String website,
        AreaType areaType,
        @Size(max = 150) String industryServed,
        @Size(max = 100) String nearestAirport,
        Integer airportDistanceKm,
        @Size(max = 500) String existingTieUps,
        Integer shipmentsPerDay,
        @Size(max = 500) String keyShippers,
        @Size(max = 500) String mapLink,
        @Size(max = 40) String leadSource
) {
    /** {@code firstCutoff} / {@code secondCutoff} ("HH:mm"): the first is required with DOCUMENT (Premium / Document), else optional. */
    public record Pincode(@NotBlank @Size(max = 6) String pincode, @NotEmpty Set<PartnerService> services,
                          LocalTime firstCutoff, LocalTime secondCutoff) {
    }
}
