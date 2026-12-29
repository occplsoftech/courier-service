package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoicePaymentRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The unbilled shipments report, and billing only the shipments ticked on it. */
class UnbilledShipmentsReportTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DEC_29 = LocalDate.of(2026, 12, 29);

    private final EntityManager em = mock(EntityManager.class);
    private final Query query = mock(Query.class);
    private final List<String> sql = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(em.createNativeQuery(anyString())).thenAnswer(a -> {
            sql.add(a.getArgument(0));
            return query;
        });
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static Object[] row(String number, boolean ratePending) {
        return new Object[]{TimeOrderedUuid.toBytes(UUID.randomUUID()), number, Timestamp.from(Instant.parse("2026-12-10T20:00:00Z")),
                "Consignee", "781001", 2, new BigDecimal("3.5"), "To be billed", "TBB", new BigDecimal("18"), new BigDecimal("118"),
                new BigDecimal("20"), "Loading", "Guwahati", "AIR", new BigDecimal("100"), null, null, null, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, TimeOrderedUuid.toBytes(CUSTOMER), "OCCPL0001", "TACO", ratePending};
    }

    private CustomerInvoiceGenerator generator() {
        CustomerInvoiceGenerator g = new CustomerInvoiceGenerator(mock(CustomerInvoiceRepository.class),
                mock(CustomerInvoiceLineRepository.class), mock(AuditService.class), mock(CustomerInvoiceSettingsRepository.class));
        ReflectionTestUtils.setField(g, "em", em);
        return g;
    }

    @Test
    void listsEachShipmentWithItsCustomerAndMarksThoseWithoutARate() {
        when(query.getResultList()).thenReturn(List.of(row("1001", false), row("1002", true)));

        List<CustomerInvoiceGenerator.UnbilledShipment> rows = generator().unbilledShipments(DEC_1, DEC_29);

        assertThat(rows).extracting(r -> r.booking().shipmentNumber()).containsExactly("1001", "1002");
        assertThat(rows).extracting(CustomerInvoiceGenerator.UnbilledShipment::ratePending).containsExactly(false, true);
        CustomerInvoiceGenerator.UnbilledShipment first = rows.get(0);
        assertThat(first.customerId()).isEqualTo(CUSTOMER);
        assertThat(first.customerCode()).isEqualTo("OCCPL0001");
        assertThat(first.customerName()).isEqualTo("TACO");
        assertThat(first.booking().bookingDate()).isEqualTo(LocalDate.of(2026, 12, 11)); // India day
        assertThat(first.booking().taxable()).isEqualByComparingTo("100");
        assertThat(first.booking().amount()).isEqualByComparingTo("138");
        assertThat(sql.get(0)).contains("NOT EXISTS (SELECT 1 FROM customer_invoice_lines l", "s.created_at >= :after")
                .contains("s.status <> 'CANCELLED'").doesNotContain("s.rate_pending = FALSE");
    }

    @Test
    void noStartDateListsEverythingAndReversedDatesAreRefused() {
        generator().unbilledShipments(null, DEC_29);
        assertThat(sql.get(0)).doesNotContain(":after");
        assertThatThrownBy(() -> generator().unbilledShipments(DEC_29, DEC_1)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void billsExactlyTheChosenShipmentsOrNothing() {
        CustomerInvoiceGenerator g = mock(CustomerInvoiceGenerator.class);
        CustomerBillingServiceImpl service = new CustomerBillingServiceImpl(mock(CustomerInvoiceRepository.class),
                mock(CustomerInvoiceLineRepository.class), mock(CustomerInvoicePaymentRepository.class), g,
                mock(BillingCycleService.class), mock(InvoiceEmailSender.class), mock(FileStoragePort.class),
                mock(AuditService.class), mock(CustomerInvoiceSettingsRepository.class));
        ReflectionTestUtils.setField(service, "em", em);
        Set<UUID> chosen = Set.of(UUID.randomUUID(), UUID.randomUUID());
        CustomerInvoice invoice = CustomerInvoice.builder().customerId(CUSTOMER).invoiceNumber("PF/2026-27/0009").invoiceDate(DEC_29)
                .totalAmount(BigDecimal.TEN).prepaidAmount(BigDecimal.ZERO).shipmentsCount(2).build();
        when(g.generate(CUSTOMER, DEC_1, DEC_29, InvoiceSource.MANUAL, chosen, null)).thenReturn(Optional.of(invoice));

        assertThat(service.generate(CUSTOMER, DEC_1, DEC_29, chosen).invoice()).isSameAs(invoice);
        verify(g).generate(CUSTOMER, DEC_1, DEC_29, InvoiceSource.MANUAL, chosen, null);

        invoice.setShipmentsCount(1); // someone billed the other one meanwhile
        assertThatThrownBy(() -> service.generate(CUSTOMER, DEC_1, DEC_29, chosen))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("1 of the 2");
        assertThatThrownBy(() -> service.generate(CUSTOMER, DEC_1, DEC_29, Set.of()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at least one");
    }
}
