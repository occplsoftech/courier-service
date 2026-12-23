package com.courier.modules.vendorbilling.costing;

import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.charge.domain.ShipmentBookingCharge;
import com.courier.modules.charge.domain.ShipmentBookingChargeRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.CollectionStatus;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostUnitType;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerCollection;
import com.courier.modules.vendorbilling.domain.PartnerCollectionRepository;
import com.courier.modules.vendorbilling.domain.RateCollectionShare;
import com.courier.modules.vendorbilling.domain.RateCollectionShareRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CollectionShareServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final PartnerCollectionRepository collections = mock(PartnerCollectionRepository.class);
    private final RateCollectionShareRepository cardShares = mock(RateCollectionShareRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentChargeRepository charges = mock(ShipmentChargeRepository.class);
    private final ShipmentBookingChargeRepository bookingCharges = mock(ShipmentBookingChargeRepository.class);
    private final PaymentModeRepository modes = mock(PaymentModeRepository.class);
    private final CollectionShareService service =
            new CollectionShareService(collections, cardShares, shipments, charges, bookingCharges, modes);
    private final Shipment shipment = new Shipment();
    private final PaymentMode toPay = new PaymentMode();
    private CostLine line;

    @BeforeEach
    void setUp() {
        shipment.setId(UUID.randomUUID());
        shipment.setShipmentNumber("AWB1");
        toPay.setId(UUID.randomUUID());
        toPay.setCollectAtDelivery(true);
        shipment.setPaymentModeId(toPay.getId());
        when(shipments.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(modes.findByIdWithinCompany(toPay.getId(), COMPANY)).thenReturn(Optional.of(toPay));
        ShipmentCharge c = new ShipmentCharge();
        c.setFreight(new BigDecimal("1000"));
        c.setToPayCharge(new BigDecimal("100"));
        when(charges.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(c));
        ShipmentBookingCharge awb = ShipmentBookingCharge.of(shipment.getId(), BookingChargeCode.AWB, new BigDecimal("100"));
        when(bookingCharges.findForShipment(COMPANY, shipment.getId())).thenReturn(List.of(awb));
        when(collections.findByLine(any(), any())).thenReturn(List.of());
        when(collections.saveAll(anyList())).thenAnswer(i -> i.getArgument(0));

        line = new CostLine();
        line.setId(UUID.randomUUID());
        line.setCompanyId(COMPANY);
        line.setPartnerId(UUID.randomUUID());
        line.setLeg(Leg.LAST_MILE);
        line.setStatus(CostLineStatus.PRICED);
        line.setUnitType(CostUnitType.SHIPMENT);
        line.setUnitId(shipment.getId());
        line.setCardId(UUID.randomUUID());
        line.setGstType(GstType.FORWARD);
        line.setGstRate(new BigDecimal("18"));
        line.setEventDate(LocalDate.of(2026, 12, 1));
        when(cardShares.findByCard(COMPANY, line.getCardId())).thenReturn(List.of(
                pct(CollectionComponent.TOPAY_CHARGE, "50"), pct(CollectionComponent.DOCKET, "50")));
    }

    private RateCollectionShare pct(CollectionComponent c, String p) {
        RateCollectionShare r = new RateCollectionShare();
        r.setComponent(c);
        r.setVendorSharePct(new BigDecimal(p));
        return r;
    }

    @Test
    void aToPayDeliveryRecordsWhatWasCollectedWithTheCardsShareTaxedLikeTheLine() {
        List<PartnerCollection> out = service.recordFor(line);

        assertThat(out).extracting(PartnerCollection::getComponent).containsExactly(
                CollectionComponent.TOPAY_FREIGHT, CollectionComponent.TOPAY_CHARGE, CollectionComponent.DOCKET);
        assertThat(out.stream().map(PartnerCollection::getShareAmount).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100");
        assertThat(out.stream().map(PartnerCollection::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1200");
        assertThat(out).allSatisfy(p -> {
            assertThat(p.getShipmentRef()).isEqualTo("AWB1");
            assertThat(p.getGstType()).isEqualTo(GstType.FORWARD);
            assertThat(p.getPartnerId()).isEqualTo(line.getPartnerId());
            assertThat(p.getStatus()).isEqualTo(CollectionStatus.ACTIVE);
        });
    }

    @Test
    void nothingForAPaidShipmentAnotherLegAnUnpricedLineOrOneAlreadyRecorded() {
        toPay.setCollectAtDelivery(false);
        assertThat(service.recordFor(line)).isEmpty();
        toPay.setCollectAtDelivery(true);

        line.setLeg(Leg.FIRST_MILE);
        assertThat(service.recordFor(line)).isEmpty();
        line.setLeg(Leg.LAST_MILE);

        line.setStatus(CostLineStatus.UNPRICED);
        assertThat(service.recordFor(line)).isEmpty();
        line.setStatus(CostLineStatus.PRICED);

        when(collections.findByLine(COMPANY, line.getId())).thenReturn(List.of(new PartnerCollection()));
        assertThat(service.recordFor(line)).isEmpty();
    }

    @Test
    void aCreditDeliveryRecordsOnlyTheAmountCollectedForTheCustomer() {
        toPay.setCollectAtDelivery(false);
        toPay.setRequiresCreditAccount(true);
        shipment.setCodAmount(new BigDecimal("3500"));

        List<PartnerCollection> out = service.recordFor(line);

        assertThat(out).extracting(PartnerCollection::getComponent).containsExactly(CollectionComponent.COD);
        assertThat(out.get(0).getAmount()).isEqualByComparingTo("3500");
    }

    @Test
    void reversingTheLineReversesItsShares() {
        PartnerCollection p = new PartnerCollection();
        when(collections.findByLine(COMPANY, line.getId())).thenReturn(List.of(p));
        service.reverseFor(line);
        assertThat(p.getStatus()).isEqualTo(CollectionStatus.REVERSED);
    }
}
