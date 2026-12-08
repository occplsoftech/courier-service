package com.courier.modules.company.infrastructure;

import com.courier.modules.company.application.geocoding.GeocodingPort;
import com.courier.modules.tracking.domain.PlaceNamePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

/** Attendance's place names come from the geocoder that branches use. */
@Component
@RequiredArgsConstructor
public class AttendancePlaceNames implements PlaceNamePort {

    private final GeocodingPort geocoding;

    @Override
    public Optional<String> addressAt(BigDecimal lat, BigDecimal lng) {
        return geocoding.addressAt(lat, lng);
    }
}
