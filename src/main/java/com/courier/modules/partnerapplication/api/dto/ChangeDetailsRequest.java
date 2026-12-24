package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.domain.FranchiseOwnership;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.LocationTier;
import jakarta.validation.constraints.NotNull;

/** Body of {@code PATCH /partner-applications/{id}/details}. {@code locationTier} may be left empty until it is known. */
public record ChangeDetailsRequest(@NotNull(message = "Choose who owns the franchise") FranchiseOwnership ownership,
                                   LocationTier locationTier,
                                   @NotNull(message = "Choose a franchise type") FranchiseType franchiseType) {
}
