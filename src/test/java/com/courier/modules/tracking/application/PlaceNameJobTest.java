package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.modules.tracking.domain.PlaceNamePort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlaceNameJobTest {

    private final DutySessionRepository sessions = mock(DutySessionRepository.class);
    private final PlaceNamePort names = mock(PlaceNamePort.class);
    private final PlaceNameJob job = new PlaceNameJob(sessions, names);

    private static DutySessionRepository.Position at(String lat) {
        return new DutySessionRepository.Position() {
            @Override
            public BigDecimal getLat() {
                return new BigDecimal(lat);
            }

            @Override
            public BigDecimal getLng() {
                return new BigDecimal("73.856744");
            }
        };
    }

    @Test
    void onePlaceIsAskedForOnceAndEveryoneThereGetsIt() {
        when(sessions.findWithoutAddress(any())).thenReturn(List.of(at("18.520430"), at("18.520441")));
        when(names.addressAt(any(), any())).thenReturn(Optional.of("Shaniwar Peth"));
        job.run();
        verify(names, times(1)).addressAt(any(), any());
        verify(sessions).saveInAddress(any(), eq(new BigDecimal("18.520430")), any(), eq("Shaniwar Peth"));
        verify(sessions).saveOutAddress(any(), eq(new BigDecimal("18.520441")), any(), eq("Shaniwar Peth"));
    }

    @Test
    void oneLookupPerRunAndAMissIsNotAskedAgain() {
        when(sessions.findWithoutAddress(any())).thenReturn(List.of(at("18.1"), at("18.2")));
        when(names.addressAt(any(), any())).thenReturn(Optional.empty());
        job.run();
        verify(names, times(1)).addressAt(any(), any());
        job.run();
        job.run();
        verify(names, times(2)).addressAt(any(), any());
        verify(sessions, never()).saveInAddress(any(), any(), any(), any());
    }
}
