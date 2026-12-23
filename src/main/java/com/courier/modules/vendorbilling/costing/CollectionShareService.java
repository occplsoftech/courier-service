package com.courier.modules.vendorbilling.costing;

import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.charge.domain.ShipmentBookingCharge;
import com.courier.modules.charge.domain.ShipmentBookingChargeRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.application.DeliveryCollectionService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.CollectionStatus;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostUnitType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerCollection;
import com.courier.modules.vendorbilling.domain.PartnerCollectionRepository;
import com.courier.modules.vendorbilling.domain.RateCollectionShare;
import com.courier.modules.vendorbilling.domain.RateCollectionShareRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the to-pay and COD amounts a partner collected on a shipment it delivered, with its card's share of each, when
 * the delivery line is priced (see {@link CollectionShares}); reverses them with the line. Nothing is written for a
 * shipment paid at booking.
 */
@Service
@RequiredArgsConstructor
public class CollectionShareService {

    private final PartnerCollectionRepository collections;
    private final RateCollectionShareRepository cardShares;
    private final ShipmentRepository shipments;
    private final ShipmentChargeRepository charges;
    private final ShipmentBookingChargeRepository bookingCharges;
    private final PaymentModeRepository paymentModes;

    @Transactional
    public List<PartnerCollection> recordFor(CostLine l) {
        if (l.getLeg() != Leg.LAST_MILE || l.getStatus() != CostLineStatus.PRICED || l.getUnitType() != CostUnitType.SHIPMENT
                || l.getCardId() == null || l.getPartnerId() == null) return List.of();
        if (!collections.findByLine(l.getCompanyId(), l.getId()).isEmpty()) return List.of();
        Shipment s = shipments.findByIdWithinCompany(l.getUnitId(), l.getCompanyId()).orElse(null);
        if (s == null || s.getPaymentModeId() == null) return List.of();
        PaymentMode mode = paymentModes.findByIdWithinCompany(s.getPaymentModeId(), l.getCompanyId()).orElse(null);
        if (mode == null) return List.of();
        boolean forCustomer = DeliveryCollectionService.collectsForCustomer(s, mode);
        if (!mode.isCollectAtDelivery() && !forCustomer) return List.of();
        ShipmentCharge c = charges.findByShipmentIdWithinCompany(s.getId(), l.getCompanyId()).orElse(null);
        BigDecimal docket = bookingCharges.findForShipment(l.getCompanyId(), s.getId()).stream()
                .filter(b -> b.getCode() == BookingChargeCode.AWB).map(ShipmentBookingCharge::getAmount)
                .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        CollectionShares.Booked booked = new CollectionShares.Booked(mode.isCashOnDelivery() || forCustomer, s.getCodAmount(),
                c == null ? null : c.getFreight(), c == null ? null : c.getToPayCharge(), docket, c == null ? null : c.getCodCharge());
        Map<CollectionComponent, BigDecimal> pct = new EnumMap<>(CollectionComponent.class);
        for (RateCollectionShare r : cardShares.findByCard(l.getCompanyId(), l.getCardId())) pct.put(r.getComponent(), r.getVendorSharePct());
        List<PartnerCollection> out = CollectionShares.shares(CollectionShares.collected(booked), pct).stream().map(sh -> {
            PartnerCollection p = new PartnerCollection();
            p.setPartnerId(l.getPartnerId());
            p.setCostLineId(l.getId());
            p.setShipmentId(s.getId());
            p.setShipmentRef(s.getShipmentNumber() == null ? s.getId().toString() : s.getShipmentNumber());
            p.setComponent(sh.component());
            p.setAmount(sh.amount());
            p.setSharePct(sh.pct());
            p.setShareAmount(sh.share());
            p.setGstType(l.getGstType());
            p.setGstRate(l.getGstRate());
            p.setEventDate(l.getEventDate());
            return p;
        }).toList();
        return collections.saveAll(out);
    }

    /** The delivery line is being priced again (refresh rates): its shares go with it and are worked out afresh. */
    @Transactional
    public void deleteFor(CostLine l) {
        collections.deleteAll(collections.findByLine(l.getCompanyId(), l.getId()));
    }

    /** The delivery line was reversed: its shares are no longer owed. */
    @Transactional
    public void reverseFor(CostLine l) {
        List<PartnerCollection> cs = collections.findByLine(l.getCompanyId(), l.getId());
        cs.forEach(c -> c.setStatus(CollectionStatus.REVERSED));
        collections.saveAll(cs);
    }
}
