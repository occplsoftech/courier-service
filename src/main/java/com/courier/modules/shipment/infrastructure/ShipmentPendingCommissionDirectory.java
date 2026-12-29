package com.courier.modules.shipment.infrastructure;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.finance.domain.PendingCommissionPort;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.OpenCommission;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Answers Finance's pending-commission question, backed by {@code shipments} and {@code
 * shipment_charges}. Same seam as {@code CompanyBranchDirectory}: Finance owns {@link
 * PendingCommissionPort}, this module supplies the adapter — a direct repository read, no
 * {@code @PreAuthorize}, because the caller's own endpoint already authorised the read this
 * composes into.
 *
 * <p>Mirrors {@code ShipmentServiceImpl.eligibleBranchCommission} exactly (same two charge
 * lines, same {@code instantCommission} gate) so a shipment's pending figure here and its
 * eventual credited amount there never disagree.
 */
@Component
@RequiredArgsConstructor
public class ShipmentPendingCommissionDirectory implements PendingCommissionPort {

    /** Statuses a collect-at-booking shipment sits in before {@code IN_SCAN} at its own
     *  final delivery branch — the status {@code scanOneIn}'s {@code finalDestination}
     *  branch moves it to and fires {@code InScanCommissionEarned} from. */
    private static final Set<ShipmentStatus> PRE_INSCAN =
            EnumSet.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED,
                    ShipmentStatus.DISPATCHED);

    /** Every status short of {@code DELIVERED} — where a collect-at-delivery shipment's
     *  commission fires. Superset of {@link #PRE_INSCAN}, queried once and filtered
     *  below rather than two separate repository calls. */
    private static final Set<ShipmentStatus> PRE_DELIVERY =
            EnumSet.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED,
                    ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY);

    private final ShipmentRepository shipmentRepository;
    private final BranchService branchService;
    private final PaymentModeService paymentModeService;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PendingCommission> pendingCommissionFor(Collection<UUID> bookingBranchIds, UUID companyId) {
        if (bookingBranchIds == null || bookingBranchIds.isEmpty() || companyId == null) {
            return Map.of();
        }
        Map<UUID, Boolean> instant = new HashMap<>();
        Map<UUID, PaymentMode> paymentModes = new HashMap<>();
        Map<UUID, PendingCommission> pending = new HashMap<>();
        for (OpenCommission open : shipmentRepository.sumCommissionByBookingBranch(companyId, bookingBranchIds, PRE_DELIVERY)) {
            UUID branchId = open.bookingBranchId();
            if (!instant.computeIfAbsent(branchId, branchService::instantCommissionOf)) {
                continue;
            }
            PaymentMode mode = paymentModes.computeIfAbsent(open.paymentModeId(), paymentModeService::getById);
            boolean booking = mode.isCollectAtBooking() && PRE_INSCAN.contains(open.status());
            pending.put(branchId, pending.getOrDefault(branchId, PendingCommission.ZERO).plus(
                    booking ? open.total() : BigDecimal.ZERO,
                    mode.isCollectAtDelivery() ? open.total() : BigDecimal.ZERO));
        }
        return pending;
    }
}
