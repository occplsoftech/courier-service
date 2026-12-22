package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.BookingRequest;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.customerportal.rates.domain.RateQuote;
import com.courier.modules.customerportal.rates.domain.RateQuoteOption;
import com.courier.modules.customerportal.rates.domain.RateQuoteOptionRepository;
import com.courier.modules.customerportal.rates.domain.RateQuoteRepository;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.pickup.domain.PickupStatus;
import com.courier.shared.audit.application.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PortalPickupIssueServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    private final PickupRequestRepository pickups = mock(PickupRequestRepository.class);
    private final PortalBookingRepository bookings = mock(PortalBookingRepository.class);
    private final RateQuoteRepository quotes = mock(RateQuoteRepository.class);
    private final RateQuoteOptionRepository options = mock(RateQuoteOptionRepository.class);
    private final PortalBookingService bookingService = mock(PortalBookingService.class);
    private final PortalShipmentIssuer issuer = mock(PortalShipmentIssuer.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final SimpleTransactionStatus tx = new SimpleTransactionStatus();
    private final PortalPickupIssueService service = new PortalPickupIssueService(pickups, bookings, quotes, options,
            bookingService, issuer, mock(AuditService.class), transactions);

    private final PickupRequest pickup = PickupRequest.builder().pickupNo("PU-1").shipmentNo("OCC100").build();
    private final PortalBooking booking = new PortalBooking();

    @BeforeEach
    void setUp() {
        when(transactions.getTransaction(any())).thenReturn(tx);
        pickup.setId(UUID.randomUUID());
        when(pickups.findIdsAwaitingShipment(COMPANY, "OCC100")).thenReturn(List.of(pickup.getId()));
        when(pickups.findByIdForUpdate(pickup.getId(), COMPANY)).thenReturn(Optional.of(pickup));
        UUID quoteId = UUID.randomUUID(), optionId = UUID.randomUUID();
        booking.setId(UUID.randomUUID());
        booking.setCustomerId(CUSTOMER);
        booking.setStatus(PortalBooking.Status.BOOKED);
        booking.setQuoteId(quoteId);
        booking.setQuoteOptionId(optionId);
        when(bookings.findByProviderRef(COMPANY, "OCCPL_NETWORK", "PU-1")).thenReturn(Optional.of(booking));
        RateQuote quote = mock(RateQuote.class);
        when(quote.getId()).thenReturn(quoteId);
        RateQuoteOption option = mock(RateQuoteOption.class);
        when(option.getId()).thenReturn(optionId);
        when(quotes.findOwned(quoteId, COMPANY, CUSTOMER)).thenReturn(Optional.of(quote));
        when(options.findByQuote(quoteId, COMPANY)).thenReturn(List.of(option));
        when(bookingService.requestFor(any(), eq(booking), eq(quote), eq(option))).thenReturn(mock(BookingRequest.class));
        when(issuer.issueForPickup(any(), eq("PU-1"), eq(BRANCH))).thenReturn(BookingOutcome.booked("PU-1", "OCC100", null, "ok"));
    }

    @Test
    @DisplayName("a pickup no branch owns is issued at the delivery boy's branch, and the booking keeps its number")
    void unowned() {
        var issued = service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow();
        assertThat(issued.shipmentNumber()).isEqualTo("OCC100");
        assertThat(booking.getAwbNumber()).isEqualTo("OCC100");
        assertThat(tx.isRollbackOnly()).isFalse();
    }

    @Test
    @DisplayName("his own branch's pickup is issued; another branch's is not")
    void ownBranchOnly() {
        pickup.setBookingBranchId(BRANCH);
        assertThat(service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow().reason()).isNull();

        pickup.setBookingBranchId(UUID.randomUUID());
        assertThat(service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow().reason()).isEqualTo("Not at your branch.");
        verify(issuer, org.mockito.Mockito.times(1)).issueForPickup(any(), any(), any());
    }

    @Test
    @DisplayName("issued by someone else a moment ago: the same shipment, not a second one")
    void alreadyIssued() {
        pickup.setShipmentId(UUID.randomUUID());
        assertThat(service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow().shipmentNumber()).isEqualTo("OCC100");
        verify(issuer, never()).issueForPickup(any(), any(), any());
    }

    @Test
    @DisplayName("a refusal is told and rolled back; a cancelled pickup or one without a portal booking is not issued")
    void refusals() {
        when(issuer.issueForPickup(any(), eq("PU-1"), eq(BRANCH))).thenReturn(BookingOutcome.rejected("NO_BRANCH", "No shipment number."));
        assertThat(service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow().reason()).isEqualTo("No shipment number.");
        assertThat(tx.isRollbackOnly()).isTrue();
        assertThat(booking.getAwbNumber()).isNull();

        when(bookings.findByProviderRef(any(), any(), any())).thenReturn(Optional.empty());
        assertThat(service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow().reason()).isEqualTo(PortalPickupIssueService.BRANCH_BOOKS_IT);

        pickup.setStatus(PickupStatus.CANCELLED);
        assertThat(service.issueAt(COMPANY, "OCC100", BRANCH).orElseThrow().reason()).contains("closed");
    }

    @Test
    @DisplayName("no pickup request with this number: nothing to say")
    void unknown() {
        assertThat(service.issueAt(COMPANY, "NOPE", BRANCH)).isEmpty();
    }
}
