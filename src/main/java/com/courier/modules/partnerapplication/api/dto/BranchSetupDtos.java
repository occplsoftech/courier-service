package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.company.domain.BranchType;
import com.courier.modules.partnerapplication.domain.PartnerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Turning an approved application into a branch: what the form starts with, and what it sends. */
public final class BranchSetupDtos {

    private BranchSetupDtos() {
    }

    /** {@code holderBranchId}: the branch this PIN code is mapped to today, null when none. */
    public record Place(String pincode, String area, String taluka, String district, String state, boolean serviceable,
                        UUID holderBranchId, String holderBranchName) {
    }

    /** A PIN code the applicant asked for. {@code place} is null when it is not in the pincode master. */
    public record RequestedPincode(String pincode, Place place, List<ServiceCutoffs> services) {
    }

    /** {@code loginEmail} is null when the applicant gave none or it is already somebody's login ({@code loginEmailTaken}). */
    public record SetupResponse(BranchType branchType, String branchName, String loginEmail, boolean loginEmailTaken,
                                String gstNumber, List<RequestedPincode> pincodes) {
    }

    /** {@code more}: further PIN codes match; the search should be narrowed. */
    public record PlaceSearchResponse(List<Place> places, boolean more) {
    }

    public record ServiceCutoffs(@NotNull(message = "Choose a service") PartnerService service,
                                 LocalTime firstCutoff, LocalTime secondCutoff) {
    }

    public record PincodeServices(@NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "must be a 6-digit PIN code") String pincode,
                                  @NotEmpty(message = "Choose at least one service") List<@NotNull @Valid ServiceCutoffs> services) {
    }

    public record CreateFranchiseBranchRequest(
            @NotBlank(message = "Enter a branch code") @Size(max = 50)
            @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$",
                    message = "Branch code: 3-50 letters, digits, space, hyphen or underscore") String branchCode,
            @NotBlank(message = "Enter a branch name") @Size(max = 150) String branchName,
            @Email(message = "Enter a valid login e-mail") @Size(max = 255) String loginEmail,
            @Size(max = 15) String gstNumber,
            UUID hubId,
            @NotEmpty(message = "Add at least one PIN code") @Size(max = 500, message = "Add at most 500 PIN codes at a time")
            List<@NotNull @Valid PincodeServices> pincodes) {
    }

    /** {@code temporaryPassword} is shown this once. {@code keptByOther}: PIN codes that stay with the branch holding them. */
    public record FranchiseBranchResponse(UUID branchId, String branchCode, String branchName, String loginEmail,
                                          String temporaryPassword, List<String> deliveryPincodes, List<String> movedFromHub,
                                          List<String> keptByOther) {
    }
}
