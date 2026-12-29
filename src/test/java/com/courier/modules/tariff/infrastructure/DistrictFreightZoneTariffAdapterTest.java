package com.courier.modules.tariff.infrastructure;

import com.courier.modules.districtfreight.domain.ZoneTariffPort;
import com.courier.modules.tariff.application.TariffQuoteService;
import com.courier.modules.tariff.application.TariffZoneService;
import com.courier.modules.tariff.domain.TariffPriceCalculator;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffZone;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The tariff price says which card priced it: the customer's own (V183) or the company's (default rate, V276). */
class DistrictFreightZoneTariffAdapterTest {

    private final TariffQuoteService quotes = mock(TariffQuoteService.class);
    private final DistrictFreightZoneTariffAdapter adapter = new DistrictFreightZoneTariffAdapter(quotes);

    private Optional<ZoneTariffPort.TariffPrice> pricedFrom(TariffRateCard card) {
        TariffPriceCalculator.Price price = new TariffPriceCalculator.Price(new BigDecimal("5"), null, new BigDecimal("5"),
                new TariffPriceCalculator.Freight(new BigDecimal("115.00"), null, null, 0, "Fixed"), List.of(),
                new BigDecimal("115.00"), List.of(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("115.00"));
        TariffZoneService.Resolution where = new TariffZoneService.Resolution(
                TariffZone.builder().code("PUNE").name("Pune").build(), null, null);
        when(quotes.quoteIfApplies(any())).thenReturn(Optional.of(new TariffQuoteService.Quote(card, where, where,
                UUID.randomUUID(), "SURFACE", "Surface", 4, UUID.randomUUID(), "NONDOC", false, price)));
        return adapter.price("411030", "411001", UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("5"), 1, null, null,
                UUID.randomUUID());
    }

    @Test
    void customerCardMarked() {
        assertThat(pricedFrom(TariffRateCard.builder().code("CUST-PUNE").customerId(UUID.randomUUID()).build()))
                .get().extracting(ZoneTariffPort.TariffPrice::customerCard).isEqualTo(true);
    }

    @Test
    void companyCardNotMarked() {
        assertThat(pricedFrom(TariffRateCard.builder().code("PUNE_CASH").build()))
                .get().extracting(ZoneTariffPort.TariffPrice::customerCard).isEqualTo(false);
    }

    @Test
    void odaRatesLineLeftOut() {
        TariffPriceCalculator.Price price = new TariffPriceCalculator.Price(new BigDecimal("5"), null, new BigDecimal("5"),
                new TariffPriceCalculator.Freight(new BigDecimal("115.00"), null, null, 0, "Fixed"),
                List.of(new TariffPriceCalculator.ChargeLine("DOCKET", "Docket", new BigDecimal("50"), true, "Fixed", UUID.randomUUID()),
                        TariffPriceCalculator.ChargeLine.odaRates(new BigDecimal("300"), "60 km")),
                new BigDecimal("465.00"), List.of(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("465.00"));
        TariffZoneService.Resolution where = new TariffZoneService.Resolution(TariffZone.builder().code("PUNE").name("Pune").build(), null, null);
        when(quotes.quoteIfApplies(any())).thenReturn(Optional.of(new TariffQuoteService.Quote(TariffRateCard.builder().code("C").build(),
                where, where, UUID.randomUUID(), "SURFACE", "Surface", 4, UUID.randomUUID(), "NONDOC", false, price)));
        assertThat(adapter.price("411030", "411001", UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("5"), 1, null, null, UUID.randomUUID()))
                .get().satisfies(p -> assertThat(p.extras()).isEqualByComparingTo("50"));
    }
}
