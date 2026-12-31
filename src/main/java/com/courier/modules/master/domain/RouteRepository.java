package com.courier.modules.master.domain;

import com.courier.shared.lookup.RememberedInRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Routes between two branches. */
@RememberedInRun
public interface RouteRepository extends MasterDataRepository<Route> {

    Optional<Route> findByCompanyIdAndBookingBranchIdAndDeliveryBranchId(
            UUID companyId, UUID bookingBranchId, UUID deliveryBranchId);

    List<Route> findByCompanyIdAndBookingBranchIdOrderByNameAsc(UUID companyId, UUID bookingBranchId);
}
