package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customerportal.application.ActingCustomer;
import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.customerportal.rates.domain.RateQuote;
import com.courier.modules.customerportal.rates.domain.RateQuoteOption;
import com.courier.modules.customerportal.rates.domain.RateQuoteOptionRepository;
import com.courier.modules.customerportal.rates.domain.RateQuoteRepository;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.shipment.domain.PortalPickupPort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Issues the shipment of a portal booking that is still only a pickup request, from the customer's own quote (same parcel,
 * same price, the number the pickup reserved), for the delivery boy who has the parcel in hand.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortalPickupIssueService implements PortalPickupPort {

    private static final String PROVIDER = "OCCPL_NETWORK";
    static final String BRANCH_BOOKS_IT = "Only a pickup request: the branch has to book it first.";

    private final PickupRequestRepository pickups;
    private final PortalBookingRepository bookings;
    private final RateQuoteRepository quotes;
    private final RateQuoteOptionRepository options;
    private final PortalBookingService bookingService;
    private final PortalShipmentIssuer issuer;
    private final AuditService auditService;
    private final PlatformTransactionManager transactions;

    @Override
    public Optional<Issued> issueAt(UUID companyId, String number, UUID branchId) {
        List<UUID> ids = pickups.findIdsAwaitingShipment(companyId, number);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        if (ids.size() > 1) {
            return Optional.of(new Issued(null, "More than one pickup request has this number. Ask the branch."));
        }
        try {
            // All or nothing: a refused issue rolls back whatever it had written, and is still answered with its reason.
            return Optional.ofNullable(new TransactionTemplate(transactions).execute(status -> {
                Issued issued = issue(companyId, ids.get(0), branchId);
                if (issued.reason() != null) {
                    status.setRollbackOnly();
                }
                return issued;
            }));
        } catch (ApiException e) {
            return Optional.of(new Issued(null, e.getMessage()));
        }
    }

    private Issued issue(UUID companyId, UUID pickupId, UUID branchId) {
        // Locked: two delivery boys scanning the same parcel must not issue it twice.
        PickupRequest p = pickups.findByIdForUpdate(pickupId, companyId).orElse(null);
        if (p == null || !p.getStatus().isOpen()) {
            return new Issued(null, "This pickup request is closed.");
        }
        if (p.getShipmentId() != null) {
            return new Issued(p.getShipmentNo(), null);
        }
        if (p.getBookingBranchId() != null && !p.getBookingBranchId().equals(branchId)) {
            return new Issued(null, "Not at your branch.");
        }
        PortalBooking b = bookings.findByProviderRef(companyId, PROVIDER, p.getPickupNo())
                .filter(x -> x.getStatus() == PortalBooking.Status.BOOKED).orElse(null);
        if (b == null) {
            return new Issued(null, BRANCH_BOOKS_IT);
        }
        ActingCustomer acting = new ActingCustomer(companyId, null, b.getCustomerId());
        RateQuote quote = quotes.findOwned(b.getQuoteId(), companyId, b.getCustomerId()).orElse(null);
        RateQuoteOption option = quote == null ? null : options.findByQuote(quote.getId(), companyId).stream()
                .filter(o -> o.getId().equals(b.getQuoteOptionId())).findFirst().orElse(null);
        if (option == null) {
            return new Issued(null, BRANCH_BOOKS_IT);
        }
        BookingOutcome outcome = issuer.issueForPickup(bookingService.requestFor(acting, b, quote, option), p.getPickupNo(), branchId);
        if (outcome.result() != BookingOutcome.Result.BOOKED || outcome.awbNumber() == null) {
            return new Issued(null, outcome.message());
        }
        b.setAwbNumber(outcome.awbNumber());
        bookings.save(b);
        auditService.record(AuditAction.PORTAL_BOOKING_SHIPMENT_ISSUED, "PortalBooking", b.getId(),
                Map.of("pickupNo", p.getPickupNo(), "shipmentNumber", outcome.awbNumber(), "source", "DELIVERY_SCAN"));
        log.info("Shipment {} issued for pickup {} at branch {} on a delivery boy's scan", outcome.awbNumber(), p.getPickupNo(), branchId);
        return new Issued(outcome.awbNumber(), null);
    }
}
