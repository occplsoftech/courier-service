package com.courier.modules.shipment.domain;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.RequiredArgsConstructor;
import org.hibernate.query.criteria.JpaRoot;
import org.hibernate.query.sqm.tree.SqmJoinType;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Picked up by Spring Data as part of {@link ShipmentRepository}, by its name. */
@RequiredArgsConstructor
class ShipmentTotalsQueriesImpl implements ShipmentTotalsQueries {

    private final EntityManager entityManager;

    @Override
    public List<ShipmentTotals> totalsOf(Specification<Shipment> filter) {
        var cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<ShipmentTotals> query = cb.createQuery(ShipmentTotals.class);
        Root<Shipment> s = query.from(Shipment.class);
        var c = ((JpaRoot<Shipment>) s).join(ShipmentCharge.class, SqmJoinType.LEFT);
        c.on(cb.equal(c.get("shipmentId"), s.get("id")), cb.isFalse(c.get("deleted")));
        List<Expression<?>> group = groupOf(s);
        query.select(cb.construct(ShipmentTotals.class,
                s.<UUID>get("bookingBranchId"), s.<UUID>get("deliveryBranchId"), s.<ShipmentStatus>get("status"),
                s.<UUID>get("paymentModeId"), cb.count(s), cb.count(c.get("id")),
                cb.sum(s.<BigDecimal>get("chargeableWeight")), cb.sum(c.<BigDecimal>get("netAmount")),
                cb.sum(c.<BigDecimal>get("commissionOnBasicFreight")), cb.sum(c.<BigDecimal>get("branchCommissionOnOtherAmount")),
                cb.sum(c.<BigDecimal>get("companyCommissionOnBasicFreight")), cb.sum(c.<BigDecimal>get("totalCommission")),
                cb.sum(c.<BigDecimal>get("odaCharge")), cb.sum(c.<BigDecimal>get("otherCharges"))));
        where(query, filter.toPredicate(s, query, cb));
        query.groupBy(group);
        return entityManager.createQuery(query).getResultList();
    }

    @Override
    public List<ShipmentTotals.Pieces> piecesOf(Specification<Shipment> filter) {
        var cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<ShipmentTotals.Pieces> query = cb.createQuery(ShipmentTotals.Pieces.class);
        Root<Shipment> s = query.from(Shipment.class);
        var item = ((JpaRoot<Shipment>) s).join(ShipmentItem.class, SqmJoinType.INNER);
        item.on(cb.equal(item.get("shipmentId"), s.get("id")), cb.isFalse(item.get("deleted")));
        query.select(cb.construct(ShipmentTotals.Pieces.class,
                s.<UUID>get("bookingBranchId"), s.<UUID>get("deliveryBranchId"), s.<ShipmentStatus>get("status"),
                s.<UUID>get("paymentModeId"), cb.sumAsLong(item.<Integer>get("quantity"))));
        where(query, filter.toPredicate(s, query, cb));
        query.groupBy(groupOf(s));
        return entityManager.createQuery(query).getResultList();
    }

    private static List<Expression<?>> groupOf(Root<Shipment> s) {
        return List.of(s.get("bookingBranchId"), s.get("deliveryBranchId"), s.get("status"), s.get("paymentModeId"));
    }

    private static void where(CriteriaQuery<?> query, Predicate filter) {
        if (filter != null) {
            query.where(filter);
        }
    }
}
