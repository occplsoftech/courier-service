package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxRepository;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.WeighSource;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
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
    private final FileStoragePort storage;
    private final AuditService audit;

    static final String WEIGHERS = "hasAnyAuthority('SHIPMENT_UPDATE', 'MANIFEST_DISPATCH', 'HUB_IN_SCAN')";
    static final BigDecimal MAX_KG = new BigDecimal("9999");
    static final BigDecimal MAX_CM = new BigDecimal("999");
    static final int MAX_PHOTO_BYTES = 5 * 1024 * 1024;

    /** The active box with this printed label (shipment no-NNN), for scanning it to weigh. Same access as the shipment. */
    @Transactional
    @PreAuthorize("hasAuthority('SHIPMENT_READ')" + OpsMenuAccess.BOX_READ)
    public ShipmentBox findByLabel(String label) {
        String l = label == null ? "" : label.replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
        UUID companyId = CompanyContext.requireCompanyId();
        ShipmentBox b = boxes.findActiveByLabel(companyId, l).orElse(null);
        if (b == null) {
            // A box label not used yet: make the shipment's boxes first (labels are made on first use).
            int dash = l.lastIndexOf('-');
            String number = dash > 0 ? l.substring(0, dash) : l;
            Shipment s = shipments.findByCompanyIdAndShipmentNumber(companyId, number)
                    .orElseThrow(() -> new BusinessRuleException("No box or shipment has the label " + label + "."));
            List<ShipmentBox> active = ensure(s.getId()).stream().filter(x -> x.getStatus() == ShipmentBoxStatus.ACTIVE).toList();
            b = dash > 0 ? active.stream().filter(x -> x.getLabel().equalsIgnoreCase(l)).findFirst().orElse(null)
                    : active.size() == 1 ? active.get(0) : null;
            if (b == null) {
                throw new BusinessRuleException(dash > 0 ? "Shipment %s has no box %s.".formatted(number, label)
                        : "Shipment %s has %d boxes: scan a box label.".formatted(number, active.size()));
            }
        }
        shipmentService.getById(b.getShipmentId());
        return b;
    }

    /**
     * Records a box's weight and size (vendor billing phase 8). A weight typed in by hand needs a photo of the reading
     * (JPEG or PNG, at most 5 MB); a scale reading needs none. Weights already priced on a cost line stay as priced.
     */
    @Transactional
    @PreAuthorize(WEIGHERS + OpsMenuAccess.BOX_WEIGH)
    public ShipmentBox weigh(UUID boxId, BigDecimal kg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm,
                             WeighSource source, byte[] photo) {
        UUID companyId = CompanyContext.requireCompanyId();
        ShipmentBox b = boxes.findById(boxId).filter(x -> companyId.equals(x.getCompanyId()) && x.getStatus() == ShipmentBoxStatus.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("Box", boxId));
        shipmentService.getById(b.getShipmentId());
        if (kg == null || kg.signum() <= 0 || kg.compareTo(MAX_KG) > 0) throw new BusinessRuleException("Enter a weight above 0 and up to 9,999 kg.");
        for (BigDecimal cm : new BigDecimal[] {lengthCm, widthCm, heightCm}) {
            if (cm != null && (cm.signum() < 0 || cm.compareTo(MAX_CM) > 0)) throw new BusinessRuleException("Sizes are 0 to 999 cm.");
        }
        int sizes = (lengthCm == null ? 0 : 1) + (widthCm == null ? 0 : 1) + (heightCm == null ? 0 : 1);
        if (sizes != 0 && sizes != 3) throw new BusinessRuleException("Enter all three sizes, or none.");
        WeighSource src = source == null ? WeighSource.MANUAL : source;
        String photoUrl = null;
        if (photo != null && photo.length > 0) {
            String ext = imageExtension(photo);
            photoUrl = storage.upload(new FileStoragePort.UploadRequest(photo, "weight-" + UUID.randomUUID() + "." + ext,
                    "jpg".equals(ext) ? "image/jpeg" : "image/png", "box-weights/" + companyId + "/" + b.getShipmentId())).url();
        } else if (src == WeighSource.MANUAL) {
            throw new BusinessRuleException("A weight typed in by hand needs a photo of the scale reading.");
        }
        b.setActualKg(kg.setScale(3, java.math.RoundingMode.HALF_UP));
        b.setLengthCm(lengthCm);
        b.setWidthCm(widthCm);
        b.setHeightCm(heightCm);
        b.setWeighSource(src);
        b.setWeighPhotoUrl(photoUrl);
        b.setWeighedAt(Instant.now());
        b.setWeighedBy(SecurityUtils.requireCurrentUser().userId());
        ShipmentBox saved = boxes.save(b);
        audit.record(AuditAction.SHIPMENT_BOX_WEIGHED, "ShipmentBox", saved.getId(),
                Map.of("label", saved.getLabel(), "kg", saved.getActualKg().toPlainString(), "source", src.name()));
        return saved;
    }

    /** A short-lived link to the photo of a typed-in weight; null when there is none. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public String weighPhotoLink(UUID boxId) {
        UUID companyId = CompanyContext.requireCompanyId();
        ShipmentBox b = boxes.findById(boxId).filter(x -> companyId.equals(x.getCompanyId()))
                .orElseThrow(() -> new ResourceNotFoundException("Box", boxId));
        shipmentService.getById(b.getShipmentId());
        return b.getWeighPhotoUrl() == null ? null : storage.presignGet(b.getWeighPhotoUrl(), Duration.ofMinutes(10));
    }

    /** JPEG or PNG, read from the first bytes; at most 5 MB. */
    static String imageExtension(byte[] b) {
        if (b.length > MAX_PHOTO_BYTES) throw new BusinessRuleException("The photo is larger than 5 MB.");
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "jpg";
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        throw new BusinessRuleException("The photo must be a JPEG or PNG.");
    }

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
