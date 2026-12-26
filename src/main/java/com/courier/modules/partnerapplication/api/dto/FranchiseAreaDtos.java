package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PincodeServices;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.RequestedPincode;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** A franchise's own PIN codes, with the services and two cut-off times of each. */
public final class FranchiseAreaDtos {

    private FranchiseAreaDtos() {
    }

    /** {@code franchise}: the caller runs a franchise branch, so the page is offered to them. */
    public record MineResponse(boolean franchise) {
    }

    /**
     * {@code office}: the caller is a company admin, who alone may remove PIN codes, or take one over from the franchise's
     * own hub ({@code hubId}, only sent to them). A PIN code with no services was given to the branch by the office and
     * still needs its services and cut-offs.
     */
    public record AreasResponse(UUID branchId, String branchCode, String branchName, FranchiseType franchiseType, UUID hubId,
                                boolean office, List<RequestedPincode> pincodes) {
    }

    /** Only what changed. A PIN code in {@code changed} gets exactly the services listed. */
    public record SaveAreasRequest(
            @Size(max = 500, message = "Add at most 500 PIN codes at a time") List<@NotNull @Valid PincodeServices> added,
            @Size(max = 2000, message = "Change at most 2000 PIN codes at a time") List<@NotNull @Valid PincodeServices> changed,
            @Size(max = 2000, message = "Remove at most 2000 PIN codes at a time") List<@NotNull String> removed) {

        public SaveAreasRequest {
            added = added == null ? List.of() : added;
            changed = changed == null ? List.of() : changed;
            removed = removed == null ? List.of() : removed;
        }
    }
}
