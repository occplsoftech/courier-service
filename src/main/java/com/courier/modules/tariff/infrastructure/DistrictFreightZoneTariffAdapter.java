package com.courier.modules.tariff.infrastructure;

import com.courier.modules.districtfreight.domain.ZoneTariffPort;
import com.courier.modules.tariff.application.TariffQuoteService;
import com.courier.modules.tariff.domain.TariffPriceCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Answers District Level Freight's question "does the zone tariff price this booking?" with the tariff's freight and
 * the sum of its charges. GST and rounding are left to booking, which applies the branch's GST to freight and Other
 * Charges alike, so the card's GST and rounding are not used here.
 */
@Component
@RequiredArgsConstructor
public class DistrictFreightZoneTariffAdapter implements ZoneTariffPort {

    private final TariffQuoteService quotes;

    @Override
    public Optional<TariffPrice> price(String originPincode, String destinationPincode, UUID serviceTypeId,
                                       UUID packageTypeId, BigDecimal chargeableWeight, Integer pieces,
                                       BigDecimal declaredValue, LocalDate bookingDate, UUID businessCustomerId) {
        return price(originPincode, destinationPincode, serviceTypeId, packageTypeId, chargeableWeight, pieces, declaredValue,
                bookingDate, businessCustomerId, false);
    }

    @Override
    public Optional<TariffPrice> priceReversePickup(String originPincode, String destinationPincode, UUID serviceTypeId,
                                                    UUID packageTypeId, BigDecimal chargeableWeight, Integer pieces,
                                                    BigDecimal declaredValue, LocalDate bookingDate, UUID businessCustomerId) {
        return price(originPincode, destinationPincode, serviceTypeId, packageTypeId, chargeableWeight, pieces, declaredValue,
                bookingDate, businessCustomerId, true);
    }

    private Optional<TariffPrice> price(String originPincode, String destinationPincode, UUID serviceTypeId, UUID packageTypeId,
                                        BigDecimal chargeableWeight, Integer pieces, BigDecimal declaredValue,
                                        LocalDate bookingDate, UUID businessCustomerId, boolean reversePickup) {
        return quotes.quoteIfApplies(new TariffQuoteService.QuoteInput(originPincode, destinationPincode, serviceTypeId,
                        packageTypeId, chargeableWeight, null, null, null, pieces, declaredValue, false, bookingDate,
                        businessCustomerId, reversePickup))
                .map(q -> new TariffPrice(
                        "Zone tariff %s: %s → %s%s".formatted(q.card().getCode(), q.from().zone().getCode(), q.to().zone().getCode(),
                                q.ratePlace() == null ? "" : " (" + q.ratePlace() + " rate)"),
                        q.price().freight().basis(),
                        q.price().freight().amount(),
                        // Without the ODA rates' line: whoever asks adds the ODA charge itself, in its own column.
                        q.price().charges().stream().filter(c -> !c.fromOdaRates()).map(TariffPriceCalculator.ChargeLine::amount)
                                .reduce(BigDecimal.ZERO, BigDecimal::add),
                        q.card().isCustomerCard(),
                        q.price().billedWeightKg().compareTo(q.price().chargeableWeightKg()) == 0 ? null : q.price().billedWeightKg()));
    }

    @Override
    public boolean hasCustomerCard(String originPincode, LocalDate bookingDate, UUID businessCustomerId) {
        return quotes.hasCustomerCard(originPincode, bookingDate, businessCustomerId);
    }

    @Override
    public boolean hasReverseCard(String originPincode, String destinationPincode, LocalDate bookingDate, UUID businessCustomerId) {
        return quotes.hasReverseCard(originPincode, destinationPincode, bookingDate, businessCustomerId);
    }
}
