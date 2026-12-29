package com.courier.modules.shipment.infrastructure;

import com.courier.modules.finance.domain.BranchUserActivityPort;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.application.DeliveryCollectionService;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Answers Finance's {@link BranchUserActivityPort} from {@code shipments}, {@code shipment_payments},
 * {@code shipment_charges} and {@code delivery_assignment}. Direct repository reads, no {@code @PreAuthorize}: the
 * User Performance Report's own service already decided which branch the caller may read (same seam as
 * {@link ShipmentPendingCommissionDirectory}).
 *
 * <p>The amount a delivery boy collects mirrors {@code ShipmentServiceImpl.deliver}: a portal COD shipment collects the
 * customer's COD amount, a counter COD or To-Pay shipment collects its freight (net amount).
 */
@Component
@RequiredArgsConstructor
public class ShipmentUserActivityDirectory implements BranchUserActivityPort {

    static final int OWNERS_BATCH = 500;

    private final ShipmentRepository shipmentRepository;
    private final ShipmentPaymentRepository paymentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final DeliveryAssignmentRepository deliveryAssignmentRepository;
    private final PaymentModeService paymentModeService;
    private final PincodeService pincodeService;
    private final com.courier.modules.shipment.domain.DeliveryCollectionRepository deliveryCollectionRepository;

    @Override
    @Transactional(readOnly = true)
    public List<Booking> bookings(UUID companyId, UUID branchId, LocalDate from, LocalDate to) {
        return domesticBookings(companyId, branchId, from, to);
    }

    private List<Booking> domesticBookings(UUID companyId, UUID branchId, LocalDate from, LocalDate to) {
        List<ShipmentRepository.BookingRow> shipments = shipmentRepository.findBookingsOfBranch(companyId, branchId, from, to);
        if (shipments.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = shipments.stream().map(ShipmentRepository.BookingRow::getId).toList();
        Map<UUID, BigDecimal> net = netAmounts(ids);
        Map<UUID, ShipmentPayment> payments = paymentRepository.findAllByShipmentIdIn(ids).stream()
                .collect(Collectors.toMap(ShipmentPayment::getShipmentId, Function.identity(), (a, b) -> a));
        Map<UUID, PaymentMode> modes = new HashMap<>();

        return shipments.stream().map(s -> {
            PaymentMode mode = modes.computeIfAbsent(s.getPaymentModeId(), paymentModeService::getById);
            PaymentKind kind = kindOf(mode);
            BigDecimal amount = net.getOrDefault(s.getId(), BigDecimal.ZERO);
            String method = null;
            boolean paid = false;
            BigDecimal taken = BigDecimal.ZERO;
            if (kind == PaymentKind.PAID) {
                ShipmentPayment p = payments.get(s.getId());
                if (p == null && s.getIntlPayBy() != null) {
                    // An international cash bill (V261) is paid at the counter by its pay-by: all of it is in hand.
                    method = s.getIntlPayBy();
                    paid = true;
                    taken = amount;
                } else if (p == null) {
                    // Booked before counter payments were recorded (shipment_payments): those were cash at the counter.
                    method = ShipmentPayment.Method.CASH.name();
                    paid = true;
                    taken = amount;
                } else {
                    method = p.getMethod().name();
                    paid = p.getStatus() == ShipmentPayment.Status.PAID;
                    taken = paid ? (p.getPaidAmount() != null ? p.getPaidAmount() : p.getAmount()) : BigDecimal.ZERO;
                }
            }
            return new Booking(s.getId(), s.getShipmentNumber(), s.getBookingDate(), s.getCreatedAt(), s.getCreatedBy(),
                    s.getStatus().name(), s.getStatus() == ShipmentStatus.CANCELLED, mode.getName(), kind,
                    amount, s.getChargeableWeight() == null ? BigDecimal.ZERO : s.getChargeableWeight(),
                    method, paid, taken);
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Delivery> deliveries(UUID companyId, UUID branchId, Instant from, Instant to) {
        List<DeliveryAssignment> runs = deliveryAssignmentRepository
                .findForBranchAssignedOrDeliveredBetween(companyId, branchId, from, to);
        if (runs.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = runs.stream().map(DeliveryAssignment::getShipmentId).distinct().toList();
        Map<UUID, ShipmentRepository.CollectionRow> shipments = shipmentRepository.findCollections(companyId, ids).stream()
                .collect(Collectors.toMap(ShipmentRepository.CollectionRow::getId, Function.identity()));
        Map<UUID, BigDecimal> net = netAmounts(ids);
        Map<UUID, PaymentMode> modes = new HashMap<>();
        // Paid online = an ONLINE collection that is PAID; no row (deliveries before this feature) or CASH is cash.
        java.util.Set<UUID> paidOnline = deliveryCollectionRepository.findAllByShipmentIdIn(ids).stream()
                .filter(c -> c.getMethod() == com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE && c.isPaid())
                .map(com.courier.modules.shipment.domain.DeliveryCollection::getShipmentId)
                .collect(Collectors.toSet());

        return runs.stream()
                .filter(d -> d.getDeliveryUserId() != null && shipments.containsKey(d.getShipmentId()))
                .map(d -> {
                    ShipmentRepository.CollectionRow s = shipments.get(d.getShipmentId());
                    PaymentMode mode = modes.computeIfAbsent(s.getPaymentModeId(), paymentModeService::getById);
                    PaymentKind kind = DeliveryCollectionService.kindOf(s.getCodAmount(), mode);
                    BigDecimal collect = DeliveryCollectionService.amountToCollect(s.getCodAmount(), kind,
                            net.getOrDefault(s.getId(), BigDecimal.ZERO));
                    Instant deliveredAt = d.getStatus() == DeliveryAssignmentStatus.DELIVERED ? d.getDeliveredAt() : null;
                    return new Delivery(s.getId(), s.getShipmentNumber(), d.getDeliveryUserId(), d.getDrsNumber(),
                            d.getAssignedAt(), deliveredAt, s.getFailedAttempts(), mode.getName(), kind, collect,
                            paidOnline.contains(s.getId()));
                }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> counterCash(UUID companyId, UUID branchId, LocalDate from, LocalDate to) {
        Map<UUID, BigDecimal> cash = new HashMap<>();
        for (Object[] row : shipmentRepository.sumCounterCash(companyId, branchId, from, to, ShipmentStatus.CANCELLED,
                ShipmentPayment.Method.CASH, ShipmentPayment.Status.PAID)) {
            if (kindOf(paymentModeService.getById((UUID) row[1])) == PaymentKind.PAID) {
                cash.merge((UUID) row[0], (BigDecimal) row[2], BigDecimal::add);
            }
        }
        return cash;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> deliveryCash(UUID companyId, UUID branchId, Instant from, Instant to) {
        Map<UUID, BigDecimal> cash = new HashMap<>();
        for (Object[] row : deliveryAssignmentRepository.sumDeliveryCash(companyId, branchId, from, to,
                DeliveryAssignmentStatus.DELIVERED, com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE,
                com.courier.modules.shipment.domain.DeliveryCollection.Status.PAID)) {
            PaymentKind kind = kindOf(paymentModeService.getById((UUID) row[1]));
            BigDecimal collected = switch (kind) {
                case TO_PAY -> (BigDecimal) row[2];
                case COD -> (BigDecimal) row[3];
                case CREDIT -> (BigDecimal) row[4]; // only bookings with a collection amount: their freight is billed
                case PAID -> BigDecimal.ZERO;
            };
            if (collected.signum() > 0) {
                cash.merge((UUID) row[0], collected, BigDecimal::add);
            }
        }
        return cash;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, ShipmentOwners> ownersOf(UUID companyId, Collection<String> shipmentNumbers) {
        if (shipmentNumbers == null || shipmentNumbers.isEmpty()) {
            return Map.of();
        }
        // By shipment number alone and in batches, so MySQL uses the (company, shipment number) index: with "or tracking
        // number", or thousands of numbers in one list, it reads every shipment of the company.
        List<ShipmentRepository.OwnerRow> shipments = new ArrayList<>();
        List<String> numbers = List.copyOf(shipmentNumbers);
        for (int i = 0; i < numbers.size(); i += OWNERS_BATCH) {
            shipmentRepository.findOwnersByShipmentNumbers(companyId,
                            numbers.subList(i, Math.min(i + OWNERS_BATCH, numbers.size()))).stream()
                    .filter(s -> shipmentNumbers.contains(s.getShipmentNumber()))
                    .forEach(shipments::add);
        }
        Map<UUID, DeliveryAssignment> runs = deliveryAssignmentRepository
                .findByShipmentIdIn(shipments.stream().map(ShipmentRepository.OwnerRow::getId).toList()).stream()
                .collect(Collectors.toMap(DeliveryAssignment::getShipmentId, Function.identity(), (a, b) -> a));
        Map<String, ShipmentOwners> owners = new HashMap<>();
        for (ShipmentRepository.OwnerRow s : shipments) {
            DeliveryAssignment run = runs.get(s.getId());
            owners.put(s.getShipmentNumber(), new ShipmentOwners(s.getShipmentNumber(), s.getCreatedBy(),
                    s.getBookingBranchId(), run == null ? null : run.getDeliveryUserId(),
                    run == null ? s.getDeliveryBranchId() : run.getDeliveryBranchId()));
        }
        return owners;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Receiver> receiversOf(UUID companyId, Collection<String> shipmentNumbers) {
        if (shipmentNumbers == null || shipmentNumbers.isEmpty()) {
            return Map.of();
        }
        Map<String, java.util.Optional<PincodeGeography>> places = new HashMap<>();
        Map<String, Receiver> receivers = new HashMap<>();
        for (Shipment s : shipmentRepository
                .findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(companyId, shipmentNumbers)) {
            if (!shipmentNumbers.contains(s.getShipmentNumber())) {
                continue;
            }
            PincodeGeography place = s.getDeliveryPincode() == null ? null
                    : places.computeIfAbsent(s.getDeliveryPincode() + "|" + s.getDestinationAreaId(),
                            k -> pincodeService.geography(s.getDeliveryPincode(), s.getDestinationAreaId()))
                    .orElse(null);
            String city = s.getToCity() != null && !s.getToCity().isBlank() ? s.getToCity()
                    : place == null ? null : place.cityName();
            receivers.put(s.getShipmentNumber(), new Receiver(s.getShipmentNumber(), s.getReceiverName(),
                    place == null ? null : place.areaName(), city));
        }
        return receivers;
    }

    static PaymentKind kindOf(PaymentMode mode) {
        return DeliveryCollectionService.kindOf(mode);
    }

    private Map<UUID, BigDecimal> netAmounts(Collection<UUID> shipmentIds) {
        return chargeRepository.findNetAmounts(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentChargeRepository.NetAmountRow::getShipmentId,
                        c -> c.getNetAmount() == null ? BigDecimal.ZERO : c.getNetAmount(), (a, b) -> a));
    }
}
