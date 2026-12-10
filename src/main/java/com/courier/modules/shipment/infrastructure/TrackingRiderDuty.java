package com.courier.modules.shipment.infrastructure;

import com.courier.modules.shipment.domain.RiderDutyPort;
import com.courier.modules.tracking.application.DutyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** {@link RiderDutyPort} from the tracking module's duty sessions. */
@Component
@RequiredArgsConstructor
public class TrackingRiderDuty implements RiderDutyPort {

    private final DutyService dutyService;

    @Override
    public boolean onDuty(UUID companyId, UUID userId) {
        return dutyService.openSession(companyId, userId).isPresent();
    }
}
