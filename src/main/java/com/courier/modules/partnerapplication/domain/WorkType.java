package com.courier.modules.partnerapplication.domain;

/** How a delivery partner wants to work. */
public enum WorkType {
    FULL_TIME("Full time"),
    PART_TIME("Part time");

    private final String label;

    WorkType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
