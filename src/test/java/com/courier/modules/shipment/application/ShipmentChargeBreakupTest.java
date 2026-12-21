package com.courier.modules.shipment.application;

import com.courier.modules.customerportal.rates.domain.ChargeComponent;
import com.courier.modules.customerportal.rates.domain.ChargeLine;
import com.courier.modules.customerportal.rates.infrastructure.OccplNetworkAdapterBreakupAccess;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** IS011 (QA 2026-12-21): new bookings keep the rate card's docket, mathadi and packing apart for the tax invoice. */
class ShipmentChargeBreakupTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static FreightCalculationResult zoneResult() {
        return new FreightCalculationResult(null, UUID.randomUUID(), "PNQ", "Pune", null, null, null, null, "411001", "PUNE",
                d("5"), "Zone A", d("20"), d("100"), false, BigDecimal.ZERO, d("100"), "A", d("110"));
    }

    @Test
    @DisplayName("staff booking: the customer zone card's docket / mathadi / packing go on the charge row")
    void staffBookingKeepsCardCharges() {
        FreightCalculationResult r = zoneResult()
                .withCardCharges(new FreightCalculationResult.CardCharges(d("50.00"), d("20.00"), d("30.00")))
                .withTatHours(48).withDefaultRate(false);
        ShipmentCharge charge = ShipmentCharge.builder().build();

        ShipmentServiceImpl.applyCardCharges(charge, r);

        assertThat(charge.getDocketCharge()).isEqualByComparingTo("50");
        assertThat(charge.getMathadiCharge()).isEqualByComparingTo("20");
        assertThat(charge.getPackingCharge()).isEqualByComparingTo("30");
    }

    @Test
    @DisplayName("staff booking without a zone card (District Level Freight): nothing to split, the columns stay null")
    void noCardNoSplit() {
        ShipmentCharge charge = ShipmentCharge.builder().docketCharge(d("5")).build();
        ShipmentServiceImpl.applyCardCharges(charge, zoneResult());
        assertThat(charge.getDocketCharge()).isNull();
        ShipmentServiceImpl.applyCardCharges(charge, null);
        assertThat(charge.getPackingCharge()).isNull();
    }

    @Test
    @DisplayName("portal booking: the quote's DOCKET / MATHADI / PACKING lines are written on the issued shipment's charge row")
    void portalBreakupWritten() {
        ShipmentChargeRepository repo = mock(ShipmentChargeRepository.class);
        UUID company = UUID.randomUUID(), shipment = UUID.randomUUID();
        ShipmentCharge row = ShipmentCharge.builder().handlingCharge(d("100")).build();
        when(repo.findByShipmentIdWithinCompany(shipment, company)).thenReturn(Optional.of(row));

        new ShipmentChargeBreakupService(repo).recordCardCharges(company, shipment, d("50"), d("20"), d("30"));

        assertThat(row.getDocketCharge()).isEqualByComparingTo("50");
        assertThat(row.getMathadiCharge()).isEqualByComparingTo("20");
        assertThat(row.getPackingCharge()).isEqualByComparingTo("30");
        assertThat(row.getHandlingCharge()).isEqualByComparingTo("100");
        verify(repo).save(row);
    }

    @Test
    @DisplayName("portal booking with none of those lines: the charge row is not touched")
    void portalNothingToWrite() {
        ShipmentChargeRepository repo = mock(ShipmentChargeRepository.class);
        new ShipmentChargeBreakupService(repo).recordCardCharges(UUID.randomUUID(), UUID.randomUUID(), null, null, null);
        verify(repo, never()).findByShipmentIdWithinCompany(any(), any());
    }

    @Test
    @DisplayName("the quote's lines are summed by code; a code it lacks is null")
    void chargeCodeSums() {
        List<ChargeLine> lines = List.of(new ChargeLine("FREIGHT", "Freight", ChargeComponent.FREIGHT, d("100")),
                new ChargeLine("DOCKET", "Docket charge", ChargeComponent.HANDLING, d("50")),
                new ChargeLine("PACKING", "Packing charge", ChargeComponent.HANDLING, d("30")));
        assertThat(OccplNetworkAdapterBreakupAccess.chargeCode(lines, "DOCKET")).isEqualByComparingTo("50");
        assertThat(OccplNetworkAdapterBreakupAccess.chargeCode(lines, "MATHADI")).isNull();
    }
}
