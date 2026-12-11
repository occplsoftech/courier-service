package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxRepository;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The labelled boxes of a shipment ({@code <shipment no>-001} …), kept in step with its package count. Boxes are made on
 * demand by {@link #ensure}: right after booking, and wherever boxes are read or scanned, since not every booking path
 * announces itself. Vendor and co-loader billing scans, weighs and bills them.
 */
@Service
@RequiredArgsConstructor
public class ShipmentBoxService {

    private final ShipmentBoxRepository boxes;
    private final ShipmentRepository shipments;
    private final ShipmentService shipmentService;

    /** The shipment's active boxes, made or brought in step first. Same access as reading the shipment. */
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public List<ShipmentBox> list(UUID shipmentId) {
        shipmentService.getById(shipmentId);
        return ensure(shipmentId).stream().filter(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE).toList();
    }

    /**
     * Brings the shipment's boxes in step with its package count and returns them all (removed ones too), by number.
     * Idempotent; the shipment row is locked so two callers can't add the same box. No access check: callers check.
     */
    @Transactional
    public List<ShipmentBox> ensure(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment s = shipments.findByIdWithinCompanyForUpdate(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        List<ShipmentBox> existing = boxes.findByShipment(companyId, shipmentId);
        List<ShipmentBox> changed = sync(s.getShipmentNumber(), shipmentId, boxCount(s.getNumberOfPackages()), existing);
        if (!changed.isEmpty()) boxes.saveAll(changed);
        return boxes.findByShipment(companyId, shipmentId);
    }

    static int boxCount(Integer packages) {
        int n = packages == null ? 1 : packages;
        return Math.max(1, Math.min(n, ShipmentBox.MAX_BOXES));
    }

    /**
     * The boxes to save so that boxes 1..count are active and any higher ones removed: new rows for missing numbers,
     * removed ones re-activated, extra active ones removed, labels refreshed if the shipment number changed.
     */
    static List<ShipmentBox> sync(String shipmentNumber, UUID shipmentId, int count, List<ShipmentBox> existing) {
        Map<Integer, ShipmentBox> byNo = existing.stream().collect(Collectors.toMap(ShipmentBox::getBoxNo, Function.identity(), (a, b) -> a));
        List<ShipmentBox> changed = new ArrayList<>();
        for (int no = 1; no <= count; no++) {
            String label = ShipmentBox.labelOf(shipmentNumber, no);
            ShipmentBox b = byNo.get(no);
            if (b == null) {
                b = new ShipmentBox();
                b.setShipmentId(shipmentId);
                b.setBoxNo(no);
                b.setLabel(label);
                changed.add(b);
            } else if (b.getStatus() != ShipmentBoxStatus.ACTIVE || !label.equals(b.getLabel())) {
                b.setStatus(ShipmentBoxStatus.ACTIVE);
                b.setLabel(label);
                changed.add(b);
            }
        }
        for (ShipmentBox b : existing) {
            if (b.getBoxNo() > count && b.getStatus() == ShipmentBoxStatus.ACTIVE) {
                b.setStatus(ShipmentBoxStatus.REMOVED);
                changed.add(b);
            }
        }
        return changed;
    }
}
