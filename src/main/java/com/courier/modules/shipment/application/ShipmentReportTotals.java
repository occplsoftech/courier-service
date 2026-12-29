package com.courier.modules.shipment.application;

import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.BranchCommissionSummary;
import com.courier.modules.shipment.domain.BranchPerformanceSummary;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentSummaryStats;
import com.courier.modules.shipment.domain.ShipmentTotals;
import com.courier.modules.shipment.domain.ShipmentTotals.Pieces;
import com.courier.modules.shipment.domain.VendorAuditRow;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Turns the database's {@link ShipmentTotals} into the rows of the Booking, Commission, Branch and Vendor Audit reports. */
final class ShipmentReportTotals {

    private ShipmentReportTotals() {
    }

    static ShipmentSummaryStats summary(List<ShipmentTotals> totals) {
        return new ShipmentSummaryStats(count(totals), sum(totals, ShipmentTotals::chargeableWeight),
                sum(totals, ShipmentTotals::netAmount),
                totals.stream().collect(Collectors.groupingBy(ShipmentTotals::status,
                        Collectors.summingLong(ShipmentTotals::shipments))));
    }

    static List<BranchCommissionSummary> commission(List<ShipmentTotals> totals) {
        return totals.stream()
                .filter(t -> t.charged() > 0)
                .collect(Collectors.groupingBy(ShipmentTotals::bookingBranchId))
                .entrySet().stream()
                .map(e -> new BranchCommissionSummary(e.getKey(),
                        e.getValue().stream().mapToLong(ShipmentTotals::charged).sum(),
                        sum(e.getValue(), ShipmentTotals::netAmount),
                        sum(e.getValue(), ShipmentTotals::commissionOnBasicFreight),
                        sum(e.getValue(), ShipmentTotals::branchCommissionOnOtherAmount),
                        sum(e.getValue(), ShipmentTotals::companyCommissionOnBasicFreight),
                        sum(e.getValue(), ShipmentTotals::totalCommission)))
                .sorted(Comparator.comparing(BranchCommissionSummary::totalCommission).reversed())
                .toList();
    }

    static List<BranchPerformanceSummary> performance(List<ShipmentTotals> totals) {
        return totals.stream()
                .collect(Collectors.groupingBy(ShipmentTotals::bookingBranchId))
                .entrySet().stream()
                .map(e -> {
                    List<ShipmentTotals> branch = e.getValue();
                    long total = count(branch);
                    long delivered = count(only(branch, ShipmentStatus.DELIVERED));
                    long returned = count(only(branch, ShipmentStatus.RETURNED));
                    long cancelled = count(only(branch, ShipmentStatus.CANCELLED));
                    return new BranchPerformanceSummary(e.getKey(), total, delivered,
                            total - delivered - returned - cancelled, returned, cancelled,
                            sum(branch, ShipmentTotals::chargeableWeight), sum(branch, ShipmentTotals::netAmount));
                })
                .sorted(Comparator.comparing(BranchPerformanceSummary::shipmentCount).reversed())
                .toList();
    }

    /** @param drsRateOf the delivery commission a branch earns per piece */
    static List<VendorAuditRow> vendorAudit(List<ShipmentTotals> totals, List<Pieces> pieces,
                                            Map<UUID, PaymentMode> paymentModes, Function<UUID, BigDecimal> drsRateOf) {
        Set<UUID> deliveryBranches = totals.stream()
                .filter(t -> t.status() == ShipmentStatus.DELIVERED)
                .map(ShipmentTotals::deliveryBranchId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<UUID> branches = totals.stream().map(ShipmentTotals::bookingBranchId).collect(Collectors.toCollection(HashSet::new));
        branches.addAll(deliveryBranches);
        Predicate<UUID> isPaid = mode -> paymentModes.get(mode).isCollectAtBooking();
        Predicate<UUID> isToPay = mode -> paymentModes.get(mode).isCollectAtDelivery();

        return branches.stream().map(branchId -> {
            List<ShipmentTotals> booked = totals.stream().filter(t -> branchId.equals(t.bookingBranchId())).toList();
            List<ShipmentTotals> paid = booked.stream().filter(t -> isPaid.test(t.paymentModeId())).toList();
            List<ShipmentTotals> toPay = booked.stream().filter(t -> isToPay.test(t.paymentModeId())).toList();
            List<Pieces> bookedPieces = pieces.stream().filter(p -> branchId.equals(p.bookingBranchId())).toList();
            long deliveredCount = count(only(totals, ShipmentStatus.DELIVERED).stream()
                    .filter(t -> branchId.equals(t.deliveryBranchId())).toList());
            long deliveredPieces = quantity(pieces, p -> p.status() == ShipmentStatus.DELIVERED
                    && branchId.equals(p.deliveryBranchId()));
            BigDecimal deliveryCommission = (deliveryBranches.contains(branchId) ? drsRateOf.apply(branchId) : BigDecimal.ZERO)
                    .multiply(BigDecimal.valueOf(deliveredPieces));
            return new VendorAuditRow(branchId,
                    count(paid), quantity(bookedPieces, p -> isPaid.test(p.paymentModeId())), sum(paid, ShipmentTotals::netAmount),
                    count(toPay), quantity(bookedPieces, p -> isToPay.test(p.paymentModeId())), sum(toPay, ShipmentTotals::netAmount),
                    sum(paid, ShipmentTotals::totalCommission), deliveryCommission,
                    count(booked), deliveredCount,
                    sum(booked, ShipmentTotals::totalCommission), deliveryCommission,
                    sum(booked, ShipmentTotals::odaCharge), sum(booked, ShipmentTotals::otherCharges),
                    count(only(booked, ShipmentStatus.CANCELLED)));
        })
        .sorted(Comparator.comparing(VendorAuditRow::totalBookedOrderCount).reversed())
        .toList();
    }

    private static List<ShipmentTotals> only(List<ShipmentTotals> totals, ShipmentStatus status) {
        return totals.stream().filter(t -> t.status() == status).toList();
    }

    private static long count(Collection<ShipmentTotals> totals) {
        return totals.stream().mapToLong(ShipmentTotals::shipments).sum();
    }

    private static long quantity(List<Pieces> pieces, Predicate<Pieces> which) {
        return pieces.stream().filter(which).mapToLong(Pieces::quantity).sum();
    }

    private static BigDecimal sum(List<ShipmentTotals> totals, Function<ShipmentTotals, BigDecimal> field) {
        return totals.stream().map(field).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
