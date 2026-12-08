package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.BookingRequest;
import com.courier.modules.shipment.domain.BookingRequestRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** One in-memory key row; a booking that throws rolls the row back, as the shared transaction does. */
class BookingOnceServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final String KEY = "0123456789abcdef";

    private final BookingRequestRepository requests = mock(BookingRequestRepository.class);
    private final ShipmentService shipments = mock(ShipmentService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final BookingOnceService service = new BookingOnceService(requests, shipments, transactions);
    private final AtomicInteger booked = new AtomicInteger();
    private final Shipment shipment = Shipment.builder().build();
    private final Supplier<Shipment> booking = () -> {
        booked.incrementAndGet();
        return shipment;
    };
    private BookingRequest row;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.userId()).thenReturn(USER);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        when(shipments.getById(shipment.getId())).thenReturn(shipment);
        when(requests.findByCompanyIdAndUserIdAndIdempotencyKey(COMPANY, USER, KEY))
                .thenAnswer(i -> Optional.ofNullable(row));
        when(requests.saveAndFlush(any())).thenAnswer(i -> row = i.getArgument(0));
        org.mockito.Mockito.doAnswer(i -> row = null).when(transactions).rollback(any());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("the same booking sent again returns the first shipment")
    void repeatReturnsTheFirst() {
        Shipment first = service.book(KEY, "{a}", booking);

        assertThat(service.book(KEY, "{a}", booking)).isSameAs(first);
        assertThat(booked).hasValue(1);
    }

    @Test
    @DisplayName("the same key with other details is refused")
    void otherDetails() {
        service.book(KEY, "{a}", booking);

        assertThatThrownBy(() -> service.book(KEY, "{b}", booking))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        assertThat(booked).hasValue(1);
    }

    @Test
    @DisplayName("a refused booking can be corrected and sent again with the same key")
    void failedBookingFreesTheKey() {
        assertThatThrownBy(() -> service.book(KEY, "{a}", () -> {
            throw new BusinessRuleException("No rate");
        })).hasMessage("No rate");

        assertThat(service.book(KEY, "{b}", booking)).isSameAs(shipment);
    }

    @Test
    @DisplayName("two at the same moment: the second gets the first one's shipment")
    void raced() {
        service.book(KEY, "{a}", booking);
        BookingRequest theirs = row;
        AtomicInteger lookups = new AtomicInteger();
        when(requests.findByCompanyIdAndUserIdAndIdempotencyKey(COMPANY, USER, KEY))
                .thenAnswer(i -> lookups.getAndIncrement() == 0 ? Optional.empty() : Optional.of(theirs));
        when(requests.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uk_booking_request_key"));

        assertThat(service.book(KEY, "{a}", booking)).isSameAs(shipment);
        assertThat(booked).hasValue(1);
    }

    @Test
    @DisplayName("no key: books as before")
    void withoutKey() {
        service.book(null, "{a}", booking);
        service.book(null, "{a}", booking);

        assertThat(booked).hasValue(2);
    }

    @Test
    @DisplayName("a malformed key is refused before booking")
    void malformedKey() {
        assertThatThrownBy(() -> service.book("short", "{a}", booking)).isInstanceOf(BusinessRuleException.class);
        assertThat(booked).hasValue(0);
    }
}
