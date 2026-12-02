package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.customerportal.rates.domain.RateQuote;
import com.courier.modules.customerportal.rates.domain.RateQuoteRepository;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.command.CustomerInstallationChargeCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PortalInstallationChargeServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();

    @Mock private PortalBookingRepository bookings;
    @Mock private RateQuoteRepository quotes;
    @Mock private CustomerPortalLookup customers;
    @Mock private WalletService wallet;
    @Mock private org.springframework.transaction.PlatformTransactionManager txManager;

    private PortalInstallationChargeService service;
    private PortalBooking booking;

    @BeforeEach
    void setUp() {
        CustomerPortalProperties properties = new CustomerPortalProperties();
        properties.getWalletPayment().setEnabled(true);
        service = new PortalInstallationChargeService(bookings, quotes, customers, properties, wallet, txManager);
        booking = PortalBooking.builder().customerId(CUSTOMER).quoteId(UUID.randomUUID()).providerCode("OCCPL_NETWORK")
                .status(PortalBooking.Status.BOOKED).awbNumber("2612000001").build();
        booking.setId(UUID.randomUUID());
        booking.setCompanyId(COMPANY);
        when(bookings.findByShipment(COMPANY, SHIPMENT)).thenReturn(List.of(booking));
        when(bookings.findById(booking.getId())).thenReturn(Optional.of(booking));
        paymentMode("PREPAID");
        customerMode(CustomerPaymentMode.PAID);
    }

    private void paymentMode(String mode) {
        when(quotes.findById(booking.getQuoteId())).thenReturn(Optional.of(RateQuote.builder().paymentMode(mode).build()));
    }

    private void customerMode(CustomerPaymentMode mode) {
        when(customers.findActiveBusinessCustomer(COMPANY, CUSTOMER))
                .thenReturn(Optional.of(Customer.builder().defaultPaymentMode(mode).build()));
    }

    @Test
    @DisplayName("a booking paid from the wallet is debited the installation charge once, with GST, and the booking keeps it")
    void walletPaidBookingIsDebitedOnce() {
        service.chargeForShipment(COMPANY, SHIPMENT, new BigDecimal("708.00"));

        ArgumentCaptor<CustomerInstallationChargeCommand> cmd = ArgumentCaptor.forClass(CustomerInstallationChargeCommand.class);
        verify(wallet).debitInstallationForCustomer(cmd.capture());
        assertThat(cmd.getValue().amount()).isEqualByComparingTo("708.00");
        assertThat(cmd.getValue().customerId()).isEqualTo(CUSTOMER);
        assertThat(cmd.getValue().reference()).isEqualTo("2612000001");
        assertThat(booking.getInstallationCharge()).isEqualByComparingTo("708.00");
        assertThat(booking.getInstallationChargedAt()).isNotNull();

        service.chargeForShipment(COMPANY, SHIPMENT, new BigDecimal("708.00"));
        verify(wallet).debitInstallationForCustomer(any()); // still once
    }

    @Test
    @DisplayName("a Credit customer is not debited: the charge is on the shipment for the invoice")
    void creditCustomerIsNotDebited() {
        customerMode(CustomerPaymentMode.CREDIT);
        service.chargeForShipment(COMPANY, SHIPMENT, new BigDecimal("708.00"));
        verify(wallet, never()).debitInstallationForCustomer(any());
        assertThat(booking.getInstallationChargedAt()).isNull();
    }

    @Test
    @DisplayName("a To Pay booking is not debited from the wallet")
    void toPayIsNotDebited() {
        paymentMode("TOPAY");
        service.chargeForShipment(COMPANY, SHIPMENT, new BigDecimal("708.00"));
        verify(wallet, never()).debitInstallationForCustomer(any());
    }

    @Test
    @DisplayName("with wallet payment switched off, nothing is debited")
    void walletPaymentOffIsNotDebited() {
        CustomerPortalProperties off = new CustomerPortalProperties();
        service = new PortalInstallationChargeService(bookings, quotes, customers, off, wallet, txManager);
        service.chargeForShipment(COMPANY, SHIPMENT, new BigDecimal("708.00"));
        verify(wallet, never()).debitInstallationForCustomer(any());
    }
}
