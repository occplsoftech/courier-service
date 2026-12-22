package com.courier.modules.shipment.application.bulk;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.master.domain.MasterStatus;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.bulk.BulkBookingService.Booked;
import com.courier.modules.shipment.application.bulk.BulkBookingService.RowInput;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The sheet's Booking Date, Forwarding Number and Branch columns. */
class BulkBookingServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);

    private final ShipmentService shipments = mock(ShipmentService.class);
    private final ShipmentRepository repository = mock(ShipmentRepository.class);
    private final BranchService branches = mock(BranchService.class);
    private final Branch onScreen = branch("B001", "HO PUNE", "411001");
    private final Branch other = branch("B002", "Kothrud Branch", "411038");
    private final Shipment saved = new Shipment();
    private BulkBookingService service;

    @BeforeEach
    void setUp() {
        ServiceTypeRepository services = mock(ServiceTypeRepository.class);
        PaymentModeRepository payments = mock(PaymentModeRepository.class);
        PackageTypeRepository packages = mock(PackageTypeRepository.class);
        ServiceType surface = mock(ServiceType.class);
        when(surface.getCode()).thenReturn("SURFACE");
        when(surface.getStatus()).thenReturn(MasterStatus.ACTIVE);
        PaymentMode paid = mock(PaymentMode.class);
        when(paid.getName()).thenReturn("Paid");
        when(paid.getStatus()).thenReturn(MasterStatus.ACTIVE);
        when(paid.isCollectAtBooking()).thenReturn(true);
        PackageType parcel = mock(PackageType.class);
        when(parcel.getName()).thenReturn("Non Document");
        when(parcel.getStatus()).thenReturn(MasterStatus.ACTIVE);
        when(services.findAll(any(Specification.class))).thenReturn(List.of(surface));
        when(payments.findAll(any(Specification.class))).thenReturn(List.of(paid));
        when(packages.findAll(any(Specification.class))).thenReturn(List.of(parcel));

        EntityManager em = mock(EntityManager.class);
        TypedQuery<Branch> branchQuery = query(List.of(onScreen, other));
        TypedQuery<Customer> customerQuery = query(List.of());
        when(em.createQuery(anyString(), eq(Branch.class))).thenReturn(branchQuery);
        when(em.createQuery(anyString(), eq(Customer.class))).thenReturn(customerQuery);
        when(branches.getById(onScreen.getId())).thenReturn(onScreen);
        when(branches.getById(other.getId())).thenReturn(other);
        when(shipments.create(any(), any())).thenReturn(saved);
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));

        service = new BulkBookingService(shipments, repository, mock(ShipmentChargeRepository.class), branches, services,
                payments, packages, em, mock(BookingChargeService.class), mock(PlatformTransactionManager.class));
    }

    @Test
    void theRowsDateBranchAndForwardingNumberAreBooked() {
        Booked b = book(Map.of("Booking Date", "01-12-2026", "Branch", "kothrud branch", "Forwarding Number", "1004 7427 4579"));
        assertThat(b.booked()).as(b.message()).isTrue();
        CreateShipmentCommand c = command();
        assertThat(c.bookingDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(c.bookingBranchId()).isEqualTo(other.getId());
        assertThat(c.pickupPincode()).isEqualTo("411038");
        verify(repository).save(saved);
        assertThat(saved.getForwarderNumber()).isEqualTo("100474274579");
    }

    @Test
    void emptyColumnsBookAsBefore() {
        assertThat(book(Map.of()).booked()).isTrue();
        assertThat(command().bookingDate()).isNull();
        assertThat(command().bookingBranchId()).isEqualTo(onScreen.getId());
        verify(repository, never()).save(any());
    }

    @Test
    void aBranchUserCannotBookFromAnotherBranch() {
        UUID theirs = other.getId();
        when(branches.getById(theirs)).thenThrow(new ResourceNotFoundException("Branch", theirs));
        Booked b = book(Map.of("Branch", "B002"));
        assertThat(b.booked()).isFalse();
        assertThat(b.message()).contains("only book from your own branch");
        verify(shipments, never()).create(any(), any());
    }

    @Test
    void aBadDateOrTooLongNumberFailsOnlyWithItsReason() {
        assertThat(book(Map.of("Booking Date", "31-02-2026")).message()).contains("is not a date");
        assertThat(book(Map.of("Forwarding Number", "9".repeat(61))).message()).contains("at most 60");
        verify(shipments, never()).create(any(), any());
    }

    @Test
    void datesAreReadDayFirst() {
        LocalDate first = LocalDate.of(2026, 12, 1);
        for (String v : List.of("01-12-2026", "1/12/2026", "01.12.2026", "2026-12-01")) {
            assertThat(BulkBookingService.bookingDate(v, TODAY)).as(v).isEqualTo(first);
        }
        assertThat(BulkBookingService.bookingDate(null, TODAY)).isNull();
        assertThat(BulkBookingService.bookingDate("22-12-2026", TODAY)).isEqualTo(TODAY);
        assertThatThrownBy(() -> BulkBookingService.bookingDate("23-12-2026", TODAY))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> BulkBookingService.bookingDate("01-12-26", TODAY)).hasMessageContaining("DD-MM-YYYY");
    }

    @Test
    void aBranchIsFoundByCodeOrNameAndTwinsNeedTheCode() {
        Branch twin = branch("B003", "HO Pune", "411002");
        List<Branch> all = List.of(onScreen, other, twin);
        assertThat(BulkBookingService.findBranch(all, "b003")).isSameAs(twin);
        assertThat(BulkBookingService.findBranch(all, "Kothrud  Branch")).isSameAs(other);
        assertThatThrownBy(() -> BulkBookingService.findBranch(all, "HO PUNE")).hasMessageContaining("branch code");
        assertThatThrownBy(() -> BulkBookingService.findBranch(all, "Nowhere")).hasMessageContaining("not an active booking branch");
    }

    private Booked book(Map<String, String> extra) {
        Map<String, String> f = new HashMap<>(Map.of("Service Type", "SURFACE", "Sender Name", "Sita", "Sender Mobile", "9822000000",
                "Sender Address", "Market Yard", "Receiver Name", "Anil", "Receiver Mobile", "9890000000",
                "Receiver Address", "Kothrud", "Delivery Pincode", "411038", "Weight (kg)", "2"));
        f.putAll(extra);
        return CompanyContext.runAs(UUID.randomUUID(), () -> service.book(onScreen.getId(), null, List.of(new RowInput(2, f)))).get(0);
    }

    private CreateShipmentCommand command() {
        ArgumentCaptor<CreateShipmentCommand> c = ArgumentCaptor.forClass(CreateShipmentCommand.class);
        verify(shipments).create(c.capture(), any());
        return c.getValue();
    }

    @SuppressWarnings("unchecked")
    private static <T> TypedQuery<T> query(List<T> rows) {
        TypedQuery<T> q = mock(TypedQuery.class, Answers.RETURNS_SELF);
        when(q.getResultList()).thenReturn(rows);
        return q;
    }

    private static Branch branch(String code, String name, String pincode) {
        Branch b = mock(Branch.class);
        UUID id = UUID.randomUUID();
        when(b.getId()).thenReturn(id);
        when(b.getBranchCode()).thenReturn(code);
        when(b.getBranchName()).thenReturn(name);
        when(b.getPostalCode()).thenReturn(pincode);
        return b;
    }
}
