package com.courier.modules.partnerapplication.domain;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The onboarding steps staff work through, in order. The three department approvals ({@link ApprovalStep}) come after
 * {@link #COMMERCIAL_TERMS}, and the branch is created before the steps that need its login.
 */
public enum OnboardingStep {
    SCREENING("Screening call", Phase.BEFORE_APPROVAL, true,
            new Item("FORM_CHECKED", "Form answers checked"),
            new Item("PINCODES_CHECKED", "PIN codes suit the area we need"),
            new Item("HUB_FIT", "A hub can serve this location")),
    INTERVIEW("Virtual meet and interview", Phase.BEFORE_APPROVAL, true,
            new Item("CAPABILITY", "Capability checked: office, vehicles, staff"),
            new Item("INTENT", "Intent and investment discussed")),
    COMMERCIAL_TERMS("Commercial terms", Phase.BEFORE_APPROVAL, true,
            new Item("MODEL_AGREED", "Business model agreed")),
    KYC_SITE_CHECK("KYC and site check", Phase.AFTER_BRANCH, false,
            new Item("SITE_CHECKED", "Office seen, by visit or video")),
    AGREEMENT("Agreement and territory", Phase.AFTER_APPROVAL, true,
            new Item("TERRITORY_FIXED", "Territory fixed"),
            new Item("DEPOSIT_SETTLED", "Deposit received, or none agreed")),
    TRAINING("Training", Phase.AFTER_BRANCH, false,
            new Item("OPERATIONAL", "Operational: booking, packing, pickup and delivery, cut-offs"),
            new Item("TECHNICAL", "Technical: serviceability, rates, manifest, tracking"),
            new Item("IT", "IT: login, mobile app, scanner, reports, support"),
            new Item("ASSESSMENT", "Short assessment passed"),
            new Item("MOCK_SHIPMENTS", "Five mock shipments booked, scanned and tracked")),
    RATE_CARD("Rate card and quotations", Phase.AFTER_BRANCH, false,
            new Item("PREMIUM_RATES", "Premium / Document rates loaded, if offered"),
            new Item("PARCEL_RATES", "Non-document rates loaded, if offered"),
            new Item("REVERSE_RATES", "Reverse pickup rates loaded, if offered"),
            new Item("QUOTATION_CHECKED", "Test quotation matches the rate card")),
    GO_LIVE("Go-live", Phase.AFTER_BRANCH, false,
            new Item("HUB_LINKED", "Source hub linked and cut-offs agreed"),
            new Item("COLOADER_ROUTE", "Coloader route confirmed with transit time and rate"),
            new Item("DELIVERY_ALIGNED", "Delivery hub and delivery partner aligned"),
            new Item("PILOT_DELIVERED", "Pilot shipments delivered within promised time"));

    /** When a step can be worked on. */
    public enum Phase { BEFORE_APPROVAL, AFTER_APPROVAL, AFTER_BRANCH }

    /** One thing to tick; every item must be ticked to finish the step. */
    public record Item(String code, String label) {
    }

    private final String label;
    private final Phase phase;
    private final boolean outsideOwnerOnly;
    private final List<Item> items;

    OnboardingStep(String label, Phase phase, boolean outsideOwnerOnly, Item... items) {
        this.label = label;
        this.phase = phase;
        this.outsideOwnerOnly = outsideOwnerOnly;
        this.items = List.of(items);
    }

    public String label() {
        return label;
    }

    public Phase phase() {
        return phase;
    }

    public List<Item> items() {
        return items;
    }

    /** The company's own franchise has no applicant to screen, terms to agree or agreement to sign. */
    public boolean appliesTo(FranchiseOwnership ownership) {
        return !outsideOwnerOnly || ownership != FranchiseOwnership.SELF;
    }

    /** The steps that must be finished before this one. */
    public Set<OnboardingStep> requires() {
        return switch (this) {
            case INTERVIEW -> EnumSet.of(SCREENING);
            case COMMERCIAL_TERMS -> EnumSet.of(INTERVIEW);
            case GO_LIVE -> EnumSet.complementOf(EnumSet.of(GO_LIVE));
            default -> EnumSet.noneOf(OnboardingStep.class);
        };
    }

    public static List<OnboardingStep> stepsFor(FranchiseOwnership ownership) {
        return Arrays.stream(values()).filter(s -> s.appliesTo(ownership)).toList();
    }
}
