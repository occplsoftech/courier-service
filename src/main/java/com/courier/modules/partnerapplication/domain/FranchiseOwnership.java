package com.courier.modules.partnerapplication.domain;

/** Who owns the franchise: SELF is the company's own, OTHER an outside person or firm. */
public enum FranchiseOwnership {
    SELF("Self"),
    OTHER("Other");

    private final String label;

    FranchiseOwnership(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
