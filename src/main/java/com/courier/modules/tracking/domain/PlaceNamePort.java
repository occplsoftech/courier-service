package com.courier.modules.tracking.domain;

import java.math.BigDecimal;
import java.util.Optional;

/** Names the place at a position. Empty when it cannot; never throws. */
public interface PlaceNamePort {

    Optional<String> addressAt(BigDecimal lat, BigDecimal lng);
}
