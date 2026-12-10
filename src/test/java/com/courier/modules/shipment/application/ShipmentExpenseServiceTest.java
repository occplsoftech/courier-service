package com.courier.modules.shipment.application;

import com.courier.modules.customerbilling.application.CustomerInvoiceGenerator;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentExpense;
import com.courier.modules.shipment.domain.ShipmentExpenseRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipmentExpenseServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final ShipmentExpenseRepository expenses = mock(ShipmentExpenseRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentExpenseService service = new ShipmentExpenseService(expenses, shipments);
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        shipment = new Shipment();
        shipment.setStatus(ShipmentStatus.BOOKED);
        when(shipments.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(expenses.save(any(ShipmentExpense.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void clear() { CompanyContext.clear(); }

    @Test
    @DisplayName("adds a charge with its reason, rounded to paise")
    void adds() {
        ShipmentExpense e = service.add(shipment.getId(), new BigDecimal("150.505"), "  Octroi  ");
        assertThat(e.getAmount()).isEqualByComparingTo("150.51");
        assertThat(e.getReason()).isEqualTo("Octroi");
        assertThat(e.getShipmentId()).isEqualTo(shipment.getId());
    }

    @Test
    @DisplayName("an amount above zero and a reason are required")
    void validates() {
        assertThatThrownBy(() -> service.add(shipment.getId(), BigDecimal.ZERO, "Loading")).hasMessageContaining("greater than zero");
        assertThatThrownBy(() -> service.add(shipment.getId(), new BigDecimal("10"), " ")).hasMessageContaining("reason");
        verify(expenses, never()).save(any());
    }

    @Test
    @DisplayName("locked once the shipment is on an invoice, and refused on a cancelled shipment")
    void lockedWhenBilledOrCancelled() {
        when(expenses.countLiveInvoiceLines(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.add(shipment.getId(), BigDecimal.TEN, "Loading"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already on an invoice");
        assertThatThrownBy(() -> service.remove(shipment.getId(), UUID.randomUUID())).hasMessageContaining("already on an invoice");
        when(expenses.countLiveInvoiceLines(any())).thenReturn(0L);
        shipment.setStatus(ShipmentStatus.CANCELLED);
        assertThatThrownBy(() -> service.add(shipment.getId(), BigDecimal.TEN, "Loading")).hasMessageContaining("cancelled");
    }

    @Test
    @DisplayName("the list totals the charges and says whether they are billed")
    void lists() {
        ShipmentExpense a = ShipmentExpense.builder().shipmentId(shipment.getId()).amount(new BigDecimal("200.00")).reason("Loading").build();
        ShipmentExpense b = ShipmentExpense.builder().shipmentId(shipment.getId()).amount(new BigDecimal("150.50")).reason("Octroi").build();
        when(expenses.findByShipment(COMPANY, shipment.getId())).thenReturn(List.of(a, b));
        var l = service.list(shipment.getId());
        assertThat(l.total()).isEqualByComparingTo("350.50");
        assertThat(l.billed()).isFalse();
    }

    @Test
    @DisplayName("billing: a PAID booking's later charges are still owed (not counted as prepaid)")
    void paidBookingStillOwesItsCharges() {
        var u = new CustomerInvoiceGenerator.Unbilled(UUID.randomUUID(), "115001", LocalDate.now(), "R", "413520", 1,
                BigDecimal.ONE, "Paid", true, BigDecimal.ZERO, new BigDecimal("550.50"), new BigDecimal("350.50"), "Loading ₹200.00; Octroi ₹150.50");
        assertThat(u.prepaidAmount()).isEqualByComparingTo("200.00");
        var tbb = new CustomerInvoiceGenerator.Unbilled(UUID.randomUUID(), "115002", LocalDate.now(), "R", "413520", 1,
                BigDecimal.ONE, "To Be Billed", false, BigDecimal.ZERO, new BigDecimal("100.00"));
        assertThat(tbb.prepaidAmount()).isZero();
        assertThat(tbb.expense()).isZero();
    }
}
