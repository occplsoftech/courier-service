package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.BookingRequest;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.customerportal.rates.domain.RateQuote;
import com.courier.modules.customerportal.rates.domain.RateQuoteOption;
import com.courier.modules.customerportal.rates.domain.RateQuoteOptionRepository;
import com.courier.modules.customerportal.rates.domain.RateQuoteRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PortalShipmentBackfillServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();

    @Mock private PortalBookingRepository bookings;
    @Mock private RateQuoteRepository quotes;
    @Mock private RateQuoteOptionRepository options;
    @Mock private PortalBookingService bookingService;
    @Mock private PortalShipmentIssuer issuer;
    @Mock private AuditService auditService;

    private PortalShipmentBackfillService service;

    @BeforeEach
    void setUp() {
        service = new PortalShipmentBackfillService(bookings, quotes, options, bookingService, issuer, auditService);
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    /** A booked pickup-only booking with its stored quote and option. */
    private PortalBooking booking(String pickupNo, boolean quoteStored) {
        PortalBooking b = new PortalBooking();
        b.setId(UUID.randomUUID());
        UUID quoteId = UUID.randomUUID(), optionId = UUID.randomUUID();
        b.setQuoteId(quoteId);
        b.setQuoteOptionId(optionId);
        b.setProviderOrderRef(pickupNo);
        if (quoteStored) {
            RateQuote q = mock(RateQuote.class);
            when(q.getId()).thenReturn(quoteId);
            RateQuoteOption o = mock(RateQuoteOption.class);
            when(o.getId()).thenReturn(optionId);
            when(quotes.findOwned(quoteId, COMPANY, CUSTOMER)).thenReturn(Optional.of(q));
            when(options.findByQuote(quoteId, COMPANY)).thenReturn(List.of(o));
            when(bookingService.requestFor(any(), eq(b), eq(q), eq(o))).thenReturn(mock(BookingRequest.class));
        }
        return b;
    }

    @Test
    @DisplayName("each pickup-only booking is issued from its own quote; the number is stored on the booking; one failure does not stop the rest")
    void issuesEachBooking() {
        PortalBooking ok = booking("PU-1", true);
        PortalBooking refused = booking("PU-2", true);
        PortalBooking noQuote = booking("PU-3", false);
        PortalBooking boom = booking("PU-4", true);
        when(bookings.findBookedWithoutShipmentNumber(COMPANY, CUSTOMER)).thenReturn(List.of(ok, refused, noQuote, boom));
        when(issuer.issueForPickup(any(), eq("PU-1"))).thenReturn(BookingOutcome.booked("PU-1", "OCCPL00130001", null, "Shipment OCCPL00130001 issued at Baramati."));
        when(issuer.issueForPickup(any(), eq("PU-2"))).thenReturn(BookingOutcome.rejected("NO_BRANCH", "No shipment number: no home branch is set for this customer."));
        when(issuer.issueForPickup(any(), eq("PU-4"))).thenThrow(new IllegalStateException("db"));

        var lines = service.issuePending(CUSTOMER);

        assertThat(lines).hasSize(4);
        assertThat(lines.get(0).issued()).isTrue();
        assertThat(lines.get(0).shipmentNumber()).isEqualTo("OCCPL00130001");
        assertThat(ok.getAwbNumber()).isEqualTo("OCCPL00130001");
        assertThat(lines.get(1).issued()).isFalse();
        assertThat(lines.get(1).message()).contains("no home branch");
        assertThat(refused.getAwbNumber()).isNull();
        assertThat(lines.get(2).message()).contains("quote is no longer stored");
        assertThat(lines.get(3).issued()).isFalse();
        assertThat(lines.get(3).message()).isEqualTo("Could not issue this shipment.");
        verify(bookings, times(1)).save(ok);
        verify(bookings, never()).save(refused);
        verify(auditService, times(1)).record(eq(AuditAction.PORTAL_BOOKING_SHIPMENT_ISSUED), any(), eq(ok.getId()), any());
    }

    @Test
    @DisplayName("nothing pending: an empty list")
    void nothingPending() {
        when(bookings.findBookedWithoutShipmentNumber(COMPANY, CUSTOMER)).thenReturn(List.of());
        assertThat(service.issuePending(CUSTOMER)).isEmpty();
    }
}
