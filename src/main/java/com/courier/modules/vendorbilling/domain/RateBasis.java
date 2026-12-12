package com.courier.modules.vendorbilling.domain;

/** How a rate line works out its freight (design doc, phase 2; spec "Rate bases"). */
public enum RateBasis {
    PER_KG, SLAB_KG, BASE_PLUS_KG, PER_BOX, BOX_MIN_PLUS_KG, PER_LR, PER_TRIP, PCT_OF_VALUE, PCT_OF_FORWARD, FREE,
    /** A fixed amount a month for the ticked business customers' traffic on the leg (phase 6); never a lane price. */
    MONTHLY_FIXED
}
