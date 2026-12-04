package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Set;

/**
 * Body of {@code POST /public/partner-applications}: the "Join with us" franchise form, with the one-time code sent
 * to {@link #mobile}. {@link #website} is a hidden honeypot field the form leaves empty; anything in it is a bot.
 */
@Schema(name = "PublicPartnerApplicationRequest")
public record PublicApplicationRequest(
        @NotBlank(message = "Enter your mobile number") @Size(max = 20) String mobile,
        @NotBlank(message = "Enter the code sent to your mobile") @Size(max = 10) String code,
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
        @Size(max = 15) String gstNumber,
        @Size(max = 30) String udyamNumber,
        @NotEmpty(message = "Add at least one serviceable PIN code") @Size(max = 50) List<@Valid Pincode> pincodes,
        boolean consent,
        @Size(max = 200) String website
) {
    public record Pincode(@NotBlank @Size(max = 6) String pincode, @NotEmpty Set<PartnerService> services) {
    }
}
