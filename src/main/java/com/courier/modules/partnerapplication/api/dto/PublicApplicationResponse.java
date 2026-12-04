package com.courier.modules.partnerapplication.api.dto;

/** The applicant's reference number; {@code alreadyApplied} when this mobile already had an open application. */
public record PublicApplicationResponse(String referenceNo, boolean alreadyApplied) {
}
