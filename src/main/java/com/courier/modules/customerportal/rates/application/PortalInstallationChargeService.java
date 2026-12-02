package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.customerportal.rates.domain.RateQuoteRepository;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.command.CustomerInstallationChargeCommand;
import com.courier.shared.company.CompanyContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The installation charge of a portal booking (V218), paid the way the booking was: when the booking was paid from the customer's
 * wallet (prepaid / COD freight, not a To Pay booking, not a Credit customer) the wallet is debited once. Otherwise nothing happens
 * here: the charge is already on the shipment's charges, which the customer's invoice bills.
 */
@Slf4j
@Service
public class PortalInstallationChargeService {

    private final PortalBookingRepository bookings;
    private final RateQuoteRepository quotes;
    private final CustomerPortalLookup customers;
    private final CustomerPortalProperties properties;
    private final WalletService walletService;
    /** A transaction of its own: it runs after the installation was committed (an AFTER_COMMIT listener). */
    private final TransactionTemplate tx;

    public PortalInstallationChargeService(PortalBookingRepository bookings, RateQuoteRepository quotes, CustomerPortalLookup customers,
                                           CustomerPortalProperties properties, WalletService walletService,
                                           PlatformTransactionManager transactionManager) {
        this.bookings = bookings;
        this.quotes = quotes;
        this.customers = customers;
        this.properties = properties;
        this.walletService = walletService;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Charges the portal booking the shipment was issued for (none for a counter shipment). A failure is logged, not thrown. */
    public void chargeForShipment(UUID companyId, UUID shipmentId, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        List<PortalBooking> found = CompanyContext.runAs(companyId, () -> bookings.findByShipment(companyId, shipmentId));
        for (PortalBooking b : found) {
            try {
                CompanyContext.runAs(companyId, () -> tx.executeWithoutResult(s -> charge(companyId, b.getId(), amount)));
            } catch (RuntimeException e) {
                log.error("The installation of portal booking {} could not be charged to the customer's wallet; charge it manually",
                        b.getId(), e);
            }
        }
    }

    private void charge(UUID companyId, UUID bookingId, BigDecimal amount) {
        PortalBooking b = bookings.findById(bookingId).filter(x -> companyId.equals(x.getCompanyId())).orElse(null);
        if (b == null || b.getInstallationChargedAt() != null || b.getStatus() != PortalBooking.Status.BOOKED || !paidFromWallet(companyId, b)) {
            return;
        }
        BigDecimal due = amount.setScale(2, RoundingMode.HALF_UP);
        walletService.debitInstallationForCustomer(new CustomerInstallationChargeCommand(b.getCustomerId(), due, b.getId(),
                Optional.ofNullable(b.getAwbNumber()).orElse(b.getId().toString())));
        b.setInstallationCharge(due);
        b.setInstallationChargedAt(Instant.now());
        bookings.save(b);
    }

    /** The same rule the booking was paid by (PortalBookingService): wallet-paid provider, not To Pay, not a Credit customer. */
    boolean paidFromWallet(UUID companyId, PortalBooking b) {
        if (!properties.getWalletPayment().covers(b.getProviderCode())) {
            return false;
        }
        String mode = quotes.findById(b.getQuoteId()).map(q -> q.getPaymentMode()).orElse(null);
        if ("TOPAY".equals(mode)) {
            return false;
        }
        boolean credit = customers.findActiveBusinessCustomer(companyId, b.getCustomerId())
                .map(c -> c.getDefaultPaymentMode() == CustomerPaymentMode.CREDIT).orElse(false);
        return !credit;
    }
}
