package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customerportal.application.ActingCustomer;
import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.customerportal.rates.domain.RateQuote;
import com.courier.modules.customerportal.rates.domain.RateQuoteOption;
import com.courier.modules.customerportal.rates.domain.RateQuoteOptionRepository;
import com.courier.modules.customerportal.rates.domain.RateQuoteRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ApiException;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * <b>Temporary (2026-12).</b> Issues the shipment numbers of a customer's portal bookings that were made as pickup requests only
 * (OCCPL Network, booked, no shipment number), from each booking's own quote — same parcel, same price, the number the pickup
 * reserved — at the branch the pickup pincode is mapped to or the customer's home branch. Fixes bookings made before the
 * home-branch fallback existed (reported for customer OCCPL0013). Safe to repeat: a booking that has a number is not looked at,
 * and a pickup that already has a shipment just reports it. Each booking is issued on its own; one failing does not stop the rest.
 * Remove once no such bookings are left.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortalShipmentBackfillService {

    private final PortalBookingRepository bookings;
    private final RateQuoteRepository quotes;
    private final RateQuoteOptionRepository options;
    private final PortalBookingService bookingService;
    private final PortalShipmentIssuer issuer;
    private final AuditService auditService;

    /** One booking's outcome. {@code issued} also when the pickup turned out to have a shipment already. */
    public record Line(UUID bookingId, String pickupNo, boolean issued, String shipmentNumber, String message) {
    }

    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public List<Line> issuePending(UUID customerId) {
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
        if (customerId == null) {
            throw new BusinessRuleException("Choose a customer.");
        }
        ActingCustomer acting = new ActingCustomer(companyId, null, customerId);
        List<Line> lines = new ArrayList<>();
        for (PortalBooking b : bookings.findBookedWithoutShipmentNumber(companyId, customerId)) {
            lines.add(issue(acting, b));
        }
        log.info("Shipment backfill for customer {}: {} booking(s), {} issued", customerId, lines.size(),
                lines.stream().filter(Line::issued).count());
        return lines;
    }

    private Line issue(ActingCustomer acting, PortalBooking b) {
        String pickupNo = b.getProviderOrderRef();
        try {
            RateQuote quote = quotes.findOwned(b.getQuoteId(), acting.companyId(), acting.customerId()).orElse(null);
            RateQuoteOption option = quote == null ? null : options.findByQuote(quote.getId(), acting.companyId()).stream()
                    .filter(o -> o.getId().equals(b.getQuoteOptionId())).findFirst().orElse(null);
            if (option == null) {
                return new Line(b.getId(), pickupNo, false, null, "The booking's quote is no longer stored; book it from the pickup.");
            }
            BookingOutcome outcome = issuer.issueForPickup(bookingService.requestFor(acting, b, quote, option), pickupNo);
            if (outcome.result() != BookingOutcome.Result.BOOKED || outcome.awbNumber() == null) {
                return new Line(b.getId(), pickupNo, false, null, outcome.message());
            }
            b.setAwbNumber(outcome.awbNumber());
            bookings.save(b);
            auditService.record(AuditAction.PORTAL_BOOKING_SHIPMENT_ISSUED, "PortalBooking", b.getId(),
                    Map.of("pickupNo", String.valueOf(pickupNo), "shipmentNumber", outcome.awbNumber()));
            return new Line(b.getId(), pickupNo, true, outcome.awbNumber(), outcome.message());
        } catch (ApiException e) {
            return new Line(b.getId(), pickupNo, false, null, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Shipment backfill failed for booking {} (pickup {})", b.getId(), pickupNo, e);
            return new Line(b.getId(), pickupNo, false, null, "Could not issue this shipment.");
        }
    }
}
