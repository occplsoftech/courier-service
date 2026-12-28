package com.courier.modules.forwarding.carrierquote.application;

import com.courier.modules.forwarding.carrierquote.domain.CarrierQuote;
import com.courier.modules.forwarding.carrierquote.domain.CarrierQuoteRepository;
import com.courier.modules.shipment.domain.PartnerCarrierPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The stored carrier prices, as a booking uses them. Kept apart from {@link CarrierQuoteService}, which asks the couriers. */
@Component
@RequiredArgsConstructor
public class CarrierQuotes implements PartnerCarrierPort {

    private final CarrierQuoteRepository quotes;

    @Override
    public Carrier require(UUID quoteId, Booking b) {
        CarrierQuote q = quotes.findWithinCompany(quoteId, CompanyContext.requireCompanyId())
                .orElseThrow(() -> new BusinessRuleException("That partner carrier price is no longer there. Check the carriers again."));
        if (q.getExpiresAt().isBefore(Instant.now())) {
            throw new BusinessRuleException("The %s price has expired. Check the carriers again.".formatted(q.getServiceName()));
        }
        if (!same(q, b)) {
            throw new BusinessRuleException("The booking changed after %s was priced. Check the carriers again.".formatted(q.getServiceName()));
        }
        return new Carrier(q.getId(), q.getProviderCode(), q.getProviderName(), q.getServiceCode(), q.getServiceName(),
                q.getEtaMaxDays(), q.getFreight(), q.getCity());
    }

    @Override
    public void booked(UUID quoteId) {
        quotes.findWithinCompany(quoteId, CompanyContext.requireCompanyId()).ifPresent(q -> {
            q.setBooked(true);
            quotes.save(q);
        });
    }

    private static boolean same(CarrierQuote q, Booking b) {
        return Objects.equals(q.getBranchId(), b.branchId()) && Objects.equals(q.getDeliveryPincode(), b.deliveryPincode())
                && Objects.equals(q.getAreaId(), b.areaId()) && Objects.equals(q.getCustomerId(), b.customerId())
                && q.getPieces() == b.pieces() && equal(q.getWeightKg(), b.weightKg()) && near(q.getVolumeCm3(), b.volumeCm3())
                && equal(q.getCodAmount(), b.codAmount());
    }

    private static boolean equal(BigDecimal a, BigDecimal b) {
        return nz(a).compareTo(nz(b)) == 0;
    }

    /** Sizes are stored to two decimals. */
    private static boolean near(BigDecimal a, BigDecimal b) {
        return nz(a).subtract(nz(b)).abs().compareTo(BigDecimal.ONE) < 0;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
