package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.kyc.domain.KycStatus;
import com.courier.modules.partnerapplication.domain.OnboardingStep;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** Franchise onboarding: what each step needs and how far it is. */
public final class OnboardingDtos {

    private OnboardingDtos() {
    }

    /** DONE; READY: can be worked on now; WAITING: see {@code waitingFor}. */
    public enum StepState { DONE, READY, WAITING }

    public record ItemView(String code, String label, boolean checked) {
    }

    /** {@code canReopen}: finished, and nothing that builds on it is. */
    public record StepView(OnboardingStep step, String label, StepState state, String waitingFor, List<ItemView> items,
                           Instant scheduledAt, String note, Instant completedAt, String completedByName, boolean canReopen) {
    }

    /** {@code kycStatus}: the branch's own KYC; null until its login first opens it. {@code termsPending}: approvals cannot start. */
    public record OnboardingResponse(List<StepView> steps, BigDecimal marginPercent, BigDecimal depositAmount,
                                     LocalDate agreementSignedOn, LocalDate agreementValidTill, KycStatus kycStatus,
                                     boolean termsPending) {
    }

    /**
     * The step as it should now read. Margin and deposit count for COMMERCIAL_TERMS only, the two dates for AGREEMENT only.
     * {@code complete}: also finish it, which needs everything filled in.
     */
    public record SaveStepRequest(
            @Size(max = 20) Set<@NotBlank @Size(max = 40) String> checkedItems,
            Instant scheduledAt,
            @Size(max = 1000, message = "Keep the note under 1000 characters") String note,
            @DecimalMin(value = "0", message = "Enter a margin from 0 to 100") @DecimalMax(value = "100", message = "Enter a margin from 0 to 100")
            @Digits(integer = 3, fraction = 2, message = "Enter the margin with at most 2 decimals") BigDecimal marginPercent,
            @DecimalMin(value = "0", message = "The deposit cannot be negative")
            @Digits(integer = 10, fraction = 2, message = "Enter the deposit in rupees with at most 2 decimals") BigDecimal depositAmount,
            LocalDate agreementSignedOn,
            LocalDate agreementValidTill,
            boolean complete) {
    }

    public record ReopenStepRequest(@NotBlank(message = "Give a reason for reopening this step") @Size(max = 1000) String reason) {
    }
}
