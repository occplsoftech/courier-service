package com.courier.modules.shipment.domain;

/** Where a box's weight came from: read off a scale, or typed in by hand (then a photo of the reading is kept). */
public enum WeighSource {
    SCALE,
    MANUAL
}
