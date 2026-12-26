package com.courier.modules.pincodedemand.domain;

/** PLANNED is switched on at its date (then DONE, or FAILED with the reason in the note); WATCH only keeps it in sight. */
public enum PincodePlanStatus {
    PLANNED, WATCH, DONE, FAILED
}
