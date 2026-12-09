package com.courier.modules.finance.domain;

/** What a branch spent its cash in hand on (V206). */
public enum ExpenseCategory {
    PETROL("Petrol / Fuel"),
    REFRESHMENTS("Tea & Refreshments"),
    STATIONERY("Stationery"),
    LOCAL_CONVEYANCE("Local Conveyance"),
    REPAIRS("Repairs & Maintenance"),
    UTILITIES("Electricity / Phone"),
    OTHER("Other");

    private final String label;

    ExpenseCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Everyday spends (owner, 2026-12-09): petrol / fuel and tea & refreshments need no approval. */
    public boolean autoApproved() {
        return this == PETROL || this == REFRESHMENTS;
    }
}
