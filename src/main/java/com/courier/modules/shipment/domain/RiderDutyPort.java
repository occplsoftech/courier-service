package com.courier.modules.shipment.domain;

import java.util.UUID;

/** Whether a delivery boy is on duty (an open duty session), answered by the tracking module. */
public interface RiderDutyPort {

    boolean onDuty(UUID companyId, UUID userId);
}
