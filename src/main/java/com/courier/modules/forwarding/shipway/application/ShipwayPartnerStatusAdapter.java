package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.shipment.domain.PartnerStatus;
import com.courier.modules.shipment.domain.PartnerStatusPort;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Answers the shipment module's partner-status question from the Shipway tracking rows of the current company. */
@Component
@RequiredArgsConstructor
public class ShipwayPartnerStatusAdapter implements PartnerStatusPort {

    private final ShipwayTrackingRepository repository;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PartnerStatus> forShipments(Collection<UUID> shipmentIds) {
        if (shipmentIds == null || shipmentIds.isEmpty()) {
            return Map.of();
        }
        UUID companyId = CompanyContext.getCompanyId().orElse(null);
        if (companyId == null) {
            return Map.of();
        }
        return repository.findByShipmentIds(companyId, shipmentIds).stream()
                .collect(Collectors.toMap(ShipwayTracking::getShipmentId, ShipwayPartnerStatusAdapter::of, (a, b) -> a));
    }

    static PartnerStatus of(ShipwayTracking t) {
        return new PartnerStatus(t.getCourier(), t.getStatusCode(), t.getStatusText(), t.getStatusAt(), t.getCheckedAt(),
                t.getOutcome() == null ? null : t.getOutcome().name(), t.getPushError());
    }
}
