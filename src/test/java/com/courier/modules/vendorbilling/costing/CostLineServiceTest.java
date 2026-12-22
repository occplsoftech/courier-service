package com.courier.modules.vendorbilling.costing;

import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.vendorbilling.application.LaneDirectory;
import com.courier.modules.vendorbilling.application.RateCardService;
import com.courier.modules.vendorbilling.application.RateCardService.Loaded;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineBox;
import com.courier.modules.vendorbilling.domain.CostLineBoxRepository;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.CostUnitType;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.RateFixedCustomer;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.shared.company.CompanyContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CostLineServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    private final CostLineRepository lines = mock(CostLineRepository.class);
    private final CostLineBoxRepository lineBoxes = mock(CostLineBoxRepository.class);
    private final CostSources sources = mock(CostSources.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final RateCardService rateCards = mock(RateCardService.class);
    private final ShipmentBoxService boxService = mock(ShipmentBoxService.class);
    private final LaneDirectory lanes = mock(LaneDirectory.class);
    private final CollectionShareService collections = mock(CollectionShareService.class);
    private final List<CostLine> savedLines = new ArrayList<>();
    private final List<CostLineBox> savedBoxes = new ArrayList<>();
    private CostLineService service;
    private final UUID vendorBranch = UUID.randomUUID();
    private final UUID coLoader = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new CostLineService(lines, lineBoxes, sources, partners, rateCards, boxService, lanes, new ObjectMapper(), collections);
        when(lines.save(any())).thenAnswer(i -> {
            CostLine l = i.getArgument(0);
            if (l.getId() == null) l.setId(UUID.randomUUID());
            l.setCompanyId(COMPANY);
            savedLines.add(l);
            return l;
        });
        when(lineBoxes.save(any())).thenAnswer(i -> {
            savedBoxes.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(lines.findUnit(any(), any(), any(), any(), any(), anyInt())).thenReturn(Optional.empty());
        when(lineBoxes.findLive(any(), any(), any(), anyInt(), any())).thenReturn(List.of());
        when(lanes.place(anyString())).thenReturn(Optional.empty());
        when(partners.findByVendorBranch(any(), any())).thenReturn(Optional.empty());
        when(partners.findByCoLoader(any(), any())).thenReturn(Optional.empty());
        when(rateCards.applicable(any(), any(), any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private Shipment shipment(String awb, String kg, String... boxKgs) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setShipmentNumber(awb);
        s.setDeliveryPincode("411001");
        s.setActualWeight(kg == null ? null : new BigDecimal(kg));
        s.setNumberOfPackages(boxKgs.length);
        List<ShipmentBox> bs = new ArrayList<>();
        for (int i = 0; i < boxKgs.length; i++) {
            ShipmentBox b = new ShipmentBox();
            b.setId(UUID.randomUUID());
            b.setLabel(awb + "-" + (i + 1));
            b.setActualKg(boxKgs[i] == null ? null : new BigDecimal(boxKgs[i]));
            b.setStatus(ShipmentBoxStatus.ACTIVE);
            bs.add(b);
        }
        when(boxService.ensure(s.getId())).thenReturn(bs);
        return s;
    }

    private CostWork delivery(Shipment s) {
        return new CostWork(CostSourceType.DELIVERY, s.getId(), Leg.LAST_MILE, PartnerRole.VENDOR, vendorBranch, null, DAY,
                null, null, List.of(s), null, null);
    }

    private BillingPartner partner() {
        BillingPartner p = new BillingPartner();
        p.setId(UUID.randomUUID());
        p.setName("Pune Express");
        return p;
    }

    /** An approved card: one leg, every lane at ₹10/kg, actual weight. */
    private Loaded card(BillingUnit unit, GstType gst, String gstRate) {
        return card(Leg.LAST_MILE, unit, gst, gstRate);
    }

    private Loaded card(Leg leg, BillingUnit unit, GstType gst, String gstRate) {
        RateCard c = new RateCard();
        c.setId(UUID.randomUUID());
        c.setCardVersion(3);
        c.setWeightType(WeightType.ACTUAL);
        c.setBillingUnit(unit);
        c.setGstType(gst);
        c.setGstRate(new BigDecimal(gstRate));
        RateLine l = new RateLine();
        l.setId(UUID.randomUUID());
        l.setLeg(leg);
        l.setBasis(RateBasis.PER_KG);
        l.setRate(new BigDecimal("10"));
        return new Loaded(c, List.of(l), Map.of(), List.of(), List.of());
    }

    @Test
    void withoutABillingPartnerTheLineIsUnpricedAndStillClaimsItsBoxes() {
        Shipment s = shipment("AWB1", "10", "4", "6");
        List<CostLine> out = service.write(delivery(s));

        assertThat(out).hasSize(1);
        CostLine l = out.get(0);
        assertThat(l.getStatus()).isEqualTo(CostLineStatus.UNPRICED);
        assertThat(l.getReason()).contains("No billing partner is linked to this Pickup-Delivery Partner branch")
                .endsWith("Add it under Vendor > Partner Master.");
        assertThat(l.getUnitType()).isEqualTo(CostUnitType.SHIPMENT);
        assertThat(l.getUnitRef()).isEqualTo("AWB1");
        assertThat(savedBoxes).hasSize(2).allSatisfy(b -> assertThat(b.getLive()).isEqualTo(1));
    }

    @Test
    void withoutAnApprovedCardTheReasonNamesThePartnerAndDay() {
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(partner()));
        CostLine l = service.write(delivery(shipment("AWB1", "10", "10"))).get(0);
        assertThat(l.getStatus()).isEqualTo(CostLineStatus.UNPRICED);
        assertThat(l.getReason()).isEqualTo("Pune Express has no approved vendor rate card covering 1 Dec 2026.");
    }

    @Test
    void pricesWithTheCardAndSplitsTheAmountOverTheBoxes() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        Loaded c = card(BillingUnit.SHIPMENT_LR, GstType.FORWARD, "18");
        when(rateCards.applicable(p.getId(), PartnerRole.VENDOR, DAY)).thenReturn(Optional.of(c));

        CostLine l = service.write(delivery(shipment("AWB1", "10", "4", "6"))).get(0);

        assertThat(l.getStatus()).isEqualTo(CostLineStatus.PRICED);
        assertThat(l.getCardId()).isEqualTo(c.card().getId());
        assertThat(l.getCardVersion()).isEqualTo(3);
        assertThat(l.getBilledKg()).isEqualByComparingTo("10");
        assertThat(l.getTaxable()).isEqualByComparingTo("100");
        assertThat(l.getGstAmount()).isEqualByComparingTo("18.00");
        assertThat(l.getWorking()).isNotBlank();
        assertThat(savedBoxes).extracting(CostLineBox::getAmount)
                .satisfiesExactlyInAnyOrder(a -> assertThat(a).isEqualByComparingTo("40"), a -> assertThat(a).isEqualByComparingTo("60"));
    }

    @Test
    void repricingDeletesTheOldLineAndPricesTheNewWeight() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        when(rateCards.applicable(p.getId(), PartnerRole.VENDOR, DAY)).thenReturn(Optional.of(card(BillingUnit.SHIPMENT_LR, GstType.NONE, "0")));
        Shipment s = shipment("AWB1", "10", "10");
        CostLine old = service.write(delivery(s)).get(0);
        assertThat(old.getTaxable()).isEqualByComparingTo("100");
        List<CostLineBox> oldBoxes = List.copyOf(savedBoxes);
        when(lineBoxes.findByLine(COMPANY, old.getId())).thenReturn(oldBoxes);
        s.setActualWeight(new BigDecimal("25"));
        boxService.ensure(s.getId()).get(0).setActualKg(new BigDecimal("25"));
        when(sources.load(CostSourceType.DELIVERY, s.getId())).thenReturn(Optional.of(delivery(s)));

        List<CostLine> now = service.reprice(CostSourceType.DELIVERY, s.getId(), List.of(old)).orElseThrow();

        verify(lineBoxes).deleteAll(oldBoxes);
        verify(collections).deleteFor(old);
        verify(lines).delete(old);
        assertThat(now).hasSize(1);
        assertThat(now.get(0).getBilledKg()).isEqualByComparingTo("25");
        assertThat(now.get(0).getTaxable()).isEqualByComparingTo("250");
        verify(collections).recordFor(now.get(0));
    }

    @Test
    void repricingWorkThatIsNoLongerPartnerWorkChangesNothing() {
        CostLine old = new CostLine();
        UUID id = UUID.randomUUID();
        when(sources.load(CostSourceType.DELIVERY, id)).thenReturn(Optional.empty());

        assertThat(service.reprice(CostSourceType.DELIVERY, id, List.of(old))).isEmpty();
        verify(lines, never()).delete(any());
    }

    @Test
    void quotePricesLikeWritingButWritesNothing() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        when(rateCards.applicable(p.getId(), PartnerRole.VENDOR, DAY)).thenReturn(Optional.of(card(BillingUnit.SHIPMENT_LR, GstType.FORWARD, "18")));

        List<CostLineService.Quote> q = service.quote(delivery(shipment("AWB1", "10", "4", "6")));

        assertThat(q).hasSize(1);
        assertThat(q.get(0).partnerId()).isEqualTo(p.getId());
        assertThat(q.get(0).ref()).isEqualTo("AWB1");
        assertThat(q.get(0).taxable()).isEqualByComparingTo("100");
        assertThat(q.get(0).gst()).isEqualByComparingTo("18.00");
        assertThat(q.get(0).problem()).isNull();
        assertThat(savedLines).isEmpty();
        assertThat(savedBoxes).isEmpty();
    }

    @Test
    void quoteSaysWhyWhenItCannotPrice() {
        List<CostLineService.Quote> none = service.quote(delivery(shipment("AWB1", "10", "10")));
        assertThat(none.get(0).partnerId()).isNull();
        assertThat(none.get(0).problem()).contains("No billing partner");

        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(partner()));
        List<CostLineService.Quote> noCard = service.quote(delivery(shipment("AWB2", "10", "10")));
        assertThat(noCard.get(0).partnerId()).isNotNull();
        assertThat(noCard.get(0).problem()).contains("Pune Express has no approved vendor rate card");
        assertThat(savedLines).isEmpty();
    }

    @Test
    void unweighedBoxesShareTheShipmentWeightWithANote() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        when(rateCards.applicable(any(), any(), any())).thenReturn(Optional.of(card(BillingUnit.SHIPMENT_LR, GstType.RCM, "5")));

        CostLine l = service.write(delivery(shipment("AWB1", "12", null, null))).get(0);

        assertThat(l.getTaxable()).isEqualByComparingTo("120");
        assertThat(l.getWorking()).contains("box weights not captured");
        assertThat(l.getGstAmount()).isEqualByComparingTo("6.00");
    }

    @Test
    void noWeightAtAllLeavesTheLineUnpricedWithTheReason() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        when(rateCards.applicable(any(), any(), any())).thenReturn(Optional.of(card(BillingUnit.SHIPMENT_LR, GstType.NONE, "0")));

        CostLine l = service.write(delivery(shipment("AWB1", null, (String) null))).get(0);

        assertThat(l.getStatus()).isEqualTo(CostLineStatus.UNPRICED);
        assertThat(l.getReason()).isEqualTo("Shipment AWB1 has no weight: weigh its boxes or enter its weight.");
    }

    @Test
    void workAlreadyWrittenIsNotWrittenAgain() {
        Shipment s = shipment("AWB1", "10", "10");
        when(lines.findUnit(eq(COMPANY), eq(Leg.LAST_MILE), eq(CostUnitType.SHIPMENT), eq(s.getId()), eq(s.getId()), eq(1)))
                .thenReturn(Optional.of(new CostLine()));
        assertThat(service.write(delivery(s))).isEmpty();
        assertThat(savedLines).isEmpty();
    }

    @Test
    void boxesAlreadyBilledOnTheLegAreLeftOut() {
        Shipment s = shipment("AWB1", "10", "10");
        CostLineBox live = new CostLineBox();
        live.setBoxId(boxService.ensure(s.getId()).get(0).getId());
        when(lineBoxes.findLive(eq(COMPANY), eq(Leg.LAST_MILE), eq(s.getId()), eq(1), any())).thenReturn(List.of(live));
        assertThat(service.write(delivery(s))).isEmpty();
    }

    @Test
    void aCoLoaderManifestIsOneLineForAllItsShipments() {
        Shipment a = shipment("AWB1", "10", "10");
        Shipment b = shipment("AWB2", "5", "5");
        UUID manifest = UUID.randomUUID();
        CostWork w = new CostWork(CostSourceType.MANIFEST_DISPATCH, manifest, Leg.LINEHAUL, PartnerRole.CO_LOADER, null, coLoader,
                DAY, manifest, "M-9 / LR 77", List.of(a, b), "411001", "400001");

        List<CostLine> out = service.write(w);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).getUnitType()).isEqualTo(CostUnitType.MANIFEST);
        assertThat(out.get(0).getUnitRef()).isEqualTo("M-9 / LR 77");
        assertThat(out.get(0).getReason()).contains("co-loader");
        assertThat(savedBoxes).hasSize(2).allSatisfy(x -> assertThat(x.getSegmentId()).isEqualTo(manifest));
    }

    @Test
    void aCoLoaderCardBilledPerShipmentGivesOneLinePerShipment() {
        BillingPartner p = partner();
        when(partners.findByCoLoader(COMPANY, coLoader)).thenReturn(Optional.of(p));
        when(rateCards.applicable(any(), any(), any())).thenReturn(Optional.of(card(Leg.LINEHAUL, BillingUnit.SHIPMENT_LR, GstType.NONE, "0")));
        Shipment a = shipment("AWB1", "10", "10");
        Shipment b = shipment("AWB2", "5", "5");
        UUID manifest = UUID.randomUUID();
        CostWork w = new CostWork(CostSourceType.MANIFEST_DISPATCH, manifest, Leg.LINEHAUL, PartnerRole.CO_LOADER, null, coLoader,
                DAY, manifest, "M-9", List.of(a, b), "411001", null);

        List<CostLine> out = service.write(w);

        assertThat(out).hasSize(2).allSatisfy(l -> assertThat(l.getStatus()).isEqualTo(CostLineStatus.PRICED));
        assertThat(out).extracting(CostLine::getUnitRef).containsExactly("AWB1 · M-9", "AWB2 · M-9");
        assertThat(out).extracting(CostLine::getTaxable).satisfiesExactly(
                t -> assertThat(t).isEqualByComparingTo("100"), t -> assertThat(t).isEqualByComparingTo("50"));
    }

    @Test
    void cancellingReversesOpenPickupAndDeliveryLinesOnly() {
        UUID shipmentId = UUID.randomUUID();
        CostLine delivery = line(Leg.LAST_MILE, null);
        CostLine linehaul = line(Leg.LINEHAUL, null);
        CostLine onStatement = line(Leg.FIRST_MILE, UUID.randomUUID());
        when(lines.findForShipment(COMPANY, shipmentId)).thenReturn(List.of(delivery, linehaul, onStatement));
        CostLineBox box = new CostLineBox();
        box.setLive(1);
        when(lineBoxes.findByLine(COMPANY, delivery.getId())).thenReturn(List.of(box));

        assertThat(service.reverseForShipment(shipmentId, "Shipment cancelled")).isEqualTo(1);
        assertThat(delivery.getStatus()).isEqualTo(CostLineStatus.REVERSED);
        assertThat(delivery.getReason()).isEqualTo("Shipment cancelled");
        assertThat(delivery.getReversedAt()).isNotNull();
        assertThat(box.getLive()).isNull();
        assertThat(linehaul.getStatus()).isEqualTo(CostLineStatus.PRICED);
        assertThat(onStatement.getStatus()).isEqualTo(CostLineStatus.PRICED);
    }

    // ---------------------------------------------------------------- returns (phase 5)

    private static final LocalDate STARTED = LocalDate.of(2026, 11, 28);

    private CostWork rto(Shipment s, boolean provisional) {
        return new CostWork(CostSourceType.RTO, s.getId(), Leg.RTO, PartnerRole.VENDOR, vendorBranch, null, DAY,
                null, null, List.of(s), null, "400001", STARTED, provisional);
    }

    /** ₹10/kg last mile, and RTO at 50% of the forward freight (or ₹4/kg when that is not known). */
    private Loaded rtoCard(boolean withLastMile) {
        RateCard c = new RateCard();
        c.setId(UUID.randomUUID());
        c.setCardVersion(2);
        c.setWeightType(WeightType.ACTUAL);
        c.setBillingUnit(BillingUnit.SHIPMENT_LR);
        c.setGstType(GstType.NONE);
        c.setGstRate(BigDecimal.ZERO);
        RateLine fwd = new RateLine();
        fwd.setId(UUID.randomUUID());
        fwd.setLeg(Leg.LAST_MILE);
        fwd.setBasis(RateBasis.PER_KG);
        fwd.setRate(new BigDecimal("10"));
        RateLine ret = new RateLine();
        ret.setId(UUID.randomUUID());
        ret.setLeg(Leg.RTO);
        ret.setBasis(RateBasis.PCT_OF_FORWARD);
        ret.setPct(new BigDecimal("50"));
        ret.setFallbackBasis(RateBasis.PER_KG);
        ret.setFallbackRate(new BigDecimal("4"));
        return new Loaded(c, withLastMile ? List.of(fwd, ret) : List.of(ret), Map.of(), List.of(), List.of());
    }

    @Test
    void anRtoOnTheWayIsPricedProvisionallyAtHalfTheForwardFreightWithTheCardOfTheDayItStarted() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        when(rateCards.applicable(p.getId(), PartnerRole.VENDOR, STARTED)).thenReturn(Optional.of(rtoCard(true)));

        CostLine l = service.write(rto(shipment("AWB1", "10", "10"), true)).get(0);

        assertThat(l.getStatus()).isEqualTo(CostLineStatus.PROVISIONAL);
        assertThat(l.getTaxable()).isEqualByComparingTo("50");
        assertThat(l.getWorking()).contains("Return started on 28 Nov 2026").contains("forward (last mile) freight on this card would be 100")
                .contains("Provisional: billed once the booking branch scans the parcel in.");
    }

    @Test
    void withoutALastMileLineTheRtoUsesTheFallbackRate() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        when(rateCards.applicable(p.getId(), PartnerRole.VENDOR, STARTED)).thenReturn(Optional.of(rtoCard(false)));

        CostLine l = service.write(rto(shipment("AWB1", "10", "10"), false)).get(0);

        assertThat(l.getStatus()).isEqualTo(CostLineStatus.PRICED);
        assertThat(l.getTaxable()).isEqualByComparingTo("40");
        assertThat(l.getWorking()).contains("no forward (last mile) freight on this card");
    }

    @Test
    void confirmingAnRtoBillsTheProvisionalLineOnTheDayItCameBack() {
        Shipment s = shipment("AWB1", "10", "10");
        CostLine l = line(Leg.RTO, null);
        l.setStatus(CostLineStatus.PROVISIONAL);
        l.setEventDate(STARTED);
        l.setWorking("Return started on 28 Nov 2026.\nProvisional: billed once the booking branch scans the parcel in.");
        when(lines.findBySource(COMPANY, CostSourceType.RTO, s.getId())).thenReturn(List.of(l));
        when(sources.load(CostSourceType.RTO, s.getId())).thenReturn(Optional.of(rto(s, false)));

        service.confirmRto(s.getId());

        assertThat(l.getStatus()).isEqualTo(CostLineStatus.PRICED);
        assertThat(l.getEventDate()).isEqualTo(DAY);
        assertThat(l.getWorking()).contains("Scanned in at the booking branch on 1 Dec 2026: billable.").doesNotContain("Provisional");
    }

    @Test
    void confirmingAnRtoStillOnItsWayChangesNothingAndAFirstEventWritesTheLine() {
        Shipment s = shipment("AWB1", "10", "10");
        CostLine l = line(Leg.RTO, null);
        l.setStatus(CostLineStatus.PROVISIONAL);
        l.setEventDate(STARTED);
        when(lines.findBySource(COMPANY, CostSourceType.RTO, s.getId())).thenReturn(List.of(l));
        when(sources.load(CostSourceType.RTO, s.getId())).thenReturn(Optional.of(rto(s, true)));
        service.confirmRto(s.getId());
        assertThat(l.getStatus()).isEqualTo(CostLineStatus.PROVISIONAL);
        assertThat(l.getEventDate()).isEqualTo(STARTED);

        Shipment fresh = shipment("AWB2", "10", "10");
        when(lines.findBySource(COMPANY, CostSourceType.RTO, fresh.getId())).thenReturn(List.of());
        when(sources.load(CostSourceType.RTO, fresh.getId())).thenReturn(Optional.of(rto(fresh, true)));
        service.confirmRto(fresh.getId());
        assertThat(savedLines).singleElement().satisfies(x -> assertThat(x.getLeg()).isEqualTo(Leg.RTO));
    }

    @Test
    void recordingADeliveryRecordsItsCollectionSharesAndReversingReleasesThem() {
        Shipment s = shipment("AWB1", "10", "10");
        when(sources.load(CostSourceType.DELIVERY, s.getId())).thenReturn(Optional.of(delivery(s)));
        List<CostLine> out = service.record(CostSourceType.DELIVERY, s.getId());
        verify(collections).recordFor(out.get(0));

        CostLine l = line(Leg.LAST_MILE, null);
        service.reverse(l, "Wrong partner");
        verify(collections).reverseFor(l);
        verify(collections, never()).recordFor(l);
    }

    // ---------------------------------------------------------------- monthly fixed (phase 6)

    /** ₹10/kg on {@code leg}, and a monthly fixed line on it covering {@code customer} from 1 Nov 2026. */
    private Loaded fixedCard(Leg leg, BillingUnit unit, UUID customer) {
        Loaded base = card(leg, unit, GstType.NONE, "0");
        RateLine fixed = new RateLine();
        fixed.setId(UUID.randomUUID());
        fixed.setLeg(leg);
        fixed.setBasis(RateBasis.MONTHLY_FIXED);
        fixed.setFixedMode(FixedMode.PER_CUSTOMER);
        RateFixedCustomer f = new RateFixedCustomer();
        f.setLineId(fixed.getId());
        f.setCustomerId(customer);
        f.setMonthlyAmount(new BigDecimal("15000"));
        f.setCoveredFrom(LocalDate.of(2026, 11, 1));
        return new Loaded(base.card(), List.of(base.lines().get(0), fixed), Map.of(), List.of(), List.of(), Map.of(fixed.getId(), List.of(f)));
    }

    @Test
    void aCoveredCustomersDeliveryIsAZeroLineThatClaimsItsBoxes() {
        BillingPartner p = partner();
        when(partners.findByVendorBranch(COMPANY, vendorBranch)).thenReturn(Optional.of(p));
        UUID apex = UUID.randomUUID();
        when(rateCards.applicable(p.getId(), PartnerRole.VENDOR, DAY)).thenReturn(Optional.of(fixedCard(Leg.LAST_MILE, BillingUnit.SHIPMENT_LR, apex)));
        Shipment covered = shipment("AWB1", "10", "4", "6");
        covered.setBusinessCustomerId(apex);
        Shipment other = shipment("AWB2", "10", "10");
        other.setBusinessCustomerId(UUID.randomUUID());

        CostLine z = service.write(delivery(covered)).get(0);
        assertThat(z.getStatus()).isEqualTo(CostLineStatus.PRICED);
        assertThat(z.getBasis()).isEqualTo(RateBasis.MONTHLY_FIXED);
        assertThat(z.getTaxable()).isEqualByComparingTo("0");
        assertThat(z.getBoxes()).isEqualTo(2);
        assertThat(z.getWorking()).contains("covered by a monthly fixed charge on card v3 from 1 Nov 2026");
        assertThat(savedBoxes).hasSize(2).allSatisfy(b -> {
            assertThat(b.getAmount()).isEqualByComparingTo("0");
            assertThat(b.getLive()).isEqualTo(1);
        });

        CostLine priced = service.write(delivery(other)).get(0);
        assertThat(priced.getBasis()).isEqualTo(RateBasis.PER_KG);
        assertThat(priced.getTaxable()).isEqualByComparingTo("100");
    }

    @Test
    void aCoLoaderManifestLrIsPricedOnTheUncoveredShipmentsOnly() {
        BillingPartner p = partner();
        when(partners.findByCoLoader(COMPANY, coLoader)).thenReturn(Optional.of(p));
        UUID apex = UUID.randomUUID();
        when(rateCards.applicable(p.getId(), PartnerRole.CO_LOADER, DAY)).thenReturn(Optional.of(fixedCard(Leg.LINEHAUL, BillingUnit.MANIFEST_LR, apex)));
        Shipment a = shipment("AWB1", "10", "10");
        a.setBusinessCustomerId(apex);
        Shipment b = shipment("AWB2", "5", "5");
        UUID manifest = UUID.randomUUID();
        CostWork w = new CostWork(CostSourceType.MANIFEST_DISPATCH, manifest, Leg.LINEHAUL, PartnerRole.CO_LOADER, null, coLoader,
                DAY, manifest, "M-9 / LR 77", List.of(a, b), "411001", "400001");

        List<CostLine> out = service.write(w);

        assertThat(out).hasSize(2);
        assertThat(out.get(0).getUnitType()).isEqualTo(CostUnitType.SHIPMENT);
        assertThat(out.get(0).getSegmentId()).isEqualTo(manifest);
        assertThat(out.get(0).getTaxable()).isEqualByComparingTo("0");
        assertThat(out.get(1).getUnitType()).isEqualTo(CostUnitType.MANIFEST);
        assertThat(out.get(1).getBilledKg()).isEqualByComparingTo("5");
        assertThat(out.get(1).getTaxable()).isEqualByComparingTo("50");
    }

    @Test
    void whenEveryShipmentIsCoveredThereIsNoManifestLine() {
        BillingPartner p = partner();
        when(partners.findByCoLoader(COMPANY, coLoader)).thenReturn(Optional.of(p));
        UUID apex = UUID.randomUUID();
        when(rateCards.applicable(p.getId(), PartnerRole.CO_LOADER, DAY)).thenReturn(Optional.of(fixedCard(Leg.LINEHAUL, BillingUnit.MANIFEST_LR, apex)));
        Shipment a = shipment("AWB1", "10", "10");
        a.setBusinessCustomerId(apex);
        UUID manifest = UUID.randomUUID();
        CostWork w = new CostWork(CostSourceType.MANIFEST_DISPATCH, manifest, Leg.LINEHAUL, PartnerRole.CO_LOADER, null, coLoader,
                DAY, manifest, "M-9 / LR 77", List.of(a), "411001", "400001");
        assertThat(service.write(w)).singleElement().satisfies(x -> assertThat(x.getUnitType()).isEqualTo(CostUnitType.SHIPMENT));
    }

    private static CostLine line(Leg leg, UUID statementId) {
        CostLine l = new CostLine();
        l.setId(UUID.randomUUID());
        l.setCompanyId(COMPANY);
        l.setLeg(leg);
        l.setStatus(CostLineStatus.PRICED);
        l.setStatementId(statementId);
        return l;
    }
}
