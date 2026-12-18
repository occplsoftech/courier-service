package com.courier.modules.shipment.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

/**
 * Criteria API predicates for the shipment search. All combine with {@code AND}; an
 * absent filter contributes nothing. Company scoping is the Hibernate filter's job, not
 * this class's, the same convention {@code CustomerSpecifications} follows.
 */
public final class ShipmentSpecifications {

    private static final char LIKE_ESCAPE = '\\';

    private ShipmentSpecifications() {
    }

    public static Specification<Shipment> matching(ShipmentCriteria criteria) {
        ShipmentCriteria safe = criteria == null ? ShipmentCriteria.none() : criteria;

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (safe.statuses() != null && !safe.statuses().isEmpty()) {
                predicates.add(root.get("status").in(safe.statuses()));
            }
            if (safe.bookingBranchId() != null) {
                predicates.add(cb.equal(root.get("bookingBranchId"), safe.bookingBranchId()));
            }
            if (safe.deliveryBranchId() != null) {
                predicates.add(cb.equal(root.get("deliveryBranchId"), safe.deliveryBranchId()));
            }
            if (safe.currentLocationId() != null) {
                predicates.add(cb.equal(root.get("currentLocationId"), safe.currentLocationId()));
            }
            if (safe.nextLocationId() != null) {
                predicates.add(cb.equal(root.get("nextLocationId"), safe.nextLocationId()));
            }
            if (safe.manifestId() != null) {
                predicates.add(cb.equal(root.get("manifestId"), safe.manifestId()));
            }
            if (safe.bookingDateFrom() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("bookingDate"), safe.bookingDateFrom()));
            }
            if (safe.bookingDateTo() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("bookingDate"), safe.bookingDateTo()));
            }
            if (safe.paymentModeId() != null) {
                predicates.add(cb.equal(root.get("paymentModeId"), safe.paymentModeId()));
            }
            if (hasText(safe.toCity())) {
                predicates.add(cb.equal(cb.lower(root.get("toCity")), safe.toCity().trim().toLowerCase()));
            }
            if (safe.businessCustomerId() != null) {
                predicates.add(cb.equal(root.get("businessCustomerId"), safe.businessCustomerId()));
            }
            if (safe.returnPickup() != null) {
                predicates.add(cb.equal(root.get("returnPickup"), safe.returnPickup()));
            }
            if (safe.flowType() != null) {
                predicates.add(cb.equal(root.get("flowType"), safe.flowType()));
            }
            if (Boolean.TRUE.equals(safe.unassignedDeliveryBranch())) {
                predicates.add(cb.isNull(root.get("deliveryBranchId")));
            }
            if (hasText(safe.search())) {
                String pattern = "%" + escapeLike(safe.search().trim().toLowerCase()) + "%";
                List<Predicate> any = new ArrayList<>(List.of(
                        cb.like(cb.lower(root.get("shipmentNumber")), pattern, LIKE_ESCAPE),
                        cb.like(cb.lower(root.get("trackingNumber")), pattern, LIKE_ESCAPE),
                        cb.like(cb.lower(root.get("forwarderNumber")), pattern, LIKE_ESCAPE)));
                // A scanned label's package id (AWB-002) also finds its shipment by AWB.
                PackageId.parse(safe.search()).ifPresent(p ->
                        any.add(cb.equal(cb.lower(root.get("trackingNumber")), p.awb().toLowerCase())));
                predicates.add(cb.or(any.toArray(Predicate[]::new)));
            }

            return predicates.isEmpty()
                    ? cb.conjunction()
                    : cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String escapeLike(String raw) {
        return raw.replace(String.valueOf(LIKE_ESCAPE), LIKE_ESCAPE + "\\")
                .replace("%", LIKE_ESCAPE + "%")
                .replace("_", LIKE_ESCAPE + "_");
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
