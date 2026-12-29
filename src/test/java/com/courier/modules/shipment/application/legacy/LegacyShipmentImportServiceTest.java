package com.courier.modules.shipment.application.legacy;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.MasterDataEntity;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.legacy.LegacyShipmentImportService.Action;
import com.courier.modules.shipment.application.legacy.LegacyShipmentImportService.Report;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.DeliveryProof;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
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

class LegacyShipmentImportServiceTest {

    static final String[] HEADERS = {"ID", "Invoice Date", "Order ID", "Reference ID", "Forwarding Number", "Customer Name",
            "Pickup Address", "Pickup City", "From Pincode", "Pickup Contact", "Consignee Name", "Delivery Address",
            "Delivery City", "To Pincode", "Delivery Contact", "Payment Method", "Parcel Type", "Package Description",
            "Mode of Delivery", "No of Parcels", "Weight", "Chargeable Weight", "Dimension", "LxWxH", "Invoice Value", "Rate",
            "Discount", "Status", "Time to Deliver", "Delivery Person", "Branch", "Outscan Date", "Updation Date", "Proof",
            "Delivery Group"};

    final UUID company = UUID.randomUUID();
    final EntityManager em = mock(EntityManager.class);
    final BranchRepository branches = mock(BranchRepository.class);
    final ServiceTypeRepository services = mock(ServiceTypeRepository.class);
    final PaymentModeRepository payments = mock(PaymentModeRepository.class);
    final PackageTypeRepository packages = mock(PackageTypeRepository.class);
    final ShipmentRepository shipments = mock(ShipmentRepository.class);
    final ShipmentChargeRepository charges = mock(ShipmentChargeRepository.class);
    final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    final LegacyShipmentImportService service = new LegacyShipmentImportService(em, branches, services, payments, packages,
            shipments, charges, history, assignments);

    Branch shaniwar;
    Branch kothrud;
    final UUID pushpak = UUID.randomUUID();
    final UUID rider = UUID.randomUUID();
    final List<Shipment> imported = new ArrayList<>();
    final List<Object[]> takenHere = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        shaniwar = branch("PUN", "Shaniwar Peth ,Pune");
        kothrud = branch("KOT", "Kothrud");
        when(branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(company, BranchStatus.ACTIVE))
                .thenReturn(List.of(shaniwar, kothrud));
        when(services.findAll(any(org.springframework.data.jpa.domain.Specification.class))).thenReturn(List.of(
                master(new ServiceType(), "SRF", "SURFACE"), master(new ServiceType(), "PRM", "PREMIUM"),
                master(new ServiceType(), "AIR", "AIR"), master(new ServiceType(), "SURFACE_CARGO", "Surface Cargo")));
        when(payments.findAll(any(org.springframework.data.jpa.domain.Specification.class))).thenReturn(List.of(
                master(new PaymentMode(), "PAID", "Paid"), master(new PaymentMode(), "TBB", "To Be Billed")));
        when(packages.findAll(any(org.springframework.data.jpa.domain.Specification.class))).thenReturn(List.of(
                master(new PackageType(), "DOCUMENT", "Document"), master(new PackageType(), "NON-DOC", "Non Document")));
        Customer c = new Customer();
        c.setId(pushpak);
        c.setCustomerType(CustomerType.BUSINESS);
        c.setCompanyName("Pushpak Courier");
        query(Customer.class, "from Customer", List.of(c));
        query(Object[].class, "from User", List.<Object[]>of(new Object[]{"rider@occpl.test", rider}));
        query(Shipment.class, "legacyOrderId in", imported);
        query(Object[].class, "legacyOrderId is null", takenHere);
        when(shipments.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @SuppressWarnings("unchecked")
    private <T> void query(Class<T> type, String containing, List<T> result) {
        TypedQuery<T> q = mock(TypedQuery.class);
        when(q.setParameter(anyString(), any())).thenReturn(q);
        when(q.getResultList()).thenAnswer(i -> new ArrayList<>(result));
        when(em.createQuery(org.mockito.ArgumentMatchers.contains(containing), eq(type))).thenReturn(q);
    }

    private static Branch branch(String code, String name) {
        Branch b = new Branch();
        b.setId(UUID.randomUUID());
        b.setBranchCode(code);
        b.setBranchName(name);
        return b;
    }

    private static <M extends MasterDataEntity> M master(M m, String code, String name) {
        m.setId(UUID.randomUUID());
        m.setCode(code);
        m.setName(name);
        return m;
    }

    /** A sheet in the old export's shape. Each row: Order ID, customer, status, branch, payment, mode, weight (g), rate. */
    static InputStream sheet(String[]... rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("Invoices");
            Row h = s.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) h.createCell(i).setCellValue(HEADERS[i]);
            int n = 1;
            for (String[] r : rows) {
                Row x = s.createRow(n++);
                Map<String, String> v = new java.util.HashMap<>(Map.of("ID", String.valueOf(n), "Invoice Date", "2026-11-27",
                        "Order ID", r[0], "Customer Name", r[1], "Pickup City", "Pune ", "From Pincode", "411030",
                        "Consignee Name", "HDFC BANK LTD", "Delivery Address", "FC Road", "Delivery City", "Pune",
                        "To Pincode", "411004"));
                v.putAll(Map.of("Status", r[2], "Branch", r[3], "Payment Method", r[4], "Parcel Type", "Package",
                        "No of Parcels", "2", "Weight", r[6], "Outscan Date", "2026-11-27 10:00:00",
                        "Updation Date", "2026-11-28"));
                if (!r[5].isEmpty()) v.put("Mode of Delivery", r[5]);
                if (!r[7].isEmpty()) v.put("Rate", r[7]);
                if (r.length > 8) v.put("Delivery Person", r[8]);
                if (r.length > 9) v.put("Proof", r[9]);
                for (int i = 0; i < HEADERS.length; i++) {
                    String val = v.get(HEADERS[i]);
                    if (val == null) continue;
                    if (HEADERS[i].equals("Order ID") || HEADERS[i].equals("Weight")) x.createCell(i).setCellValue(Double.parseDouble(val));
                    else x.createCell(i).setCellValue(val);
                }
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    @Test
    void previewMapsStatusesBranchesAndCustomersAndSavesNothing() throws Exception {
        Report r = service.preview(sheet(
                new String[]{"708001", "PUSHPAK COURIER", "pending for inscan", "Shaniwar Peth Branch", "credit", "", "100", ""},
                new String[]{"708002", "CITY EXPRESS", "pending for outscan", "Kothrud Branch", "cash", "surface", "1000", "50"},
                new String[]{"708003", "CITY EXPRESS", "delivery", "Shaniwar Peth Branch", "upi", "premium same day", "250", "70"},
                new String[]{"708004", "CITY EXPRESS", "delivered", "Shaniwar Peth Branch", "credit", "cargo", "20000", "", "x", "Stamp and Sign"},
                new String[]{"708005", "CITY EXPRESS", "delivered", "Model Colony Branch", "credit", "", "100", ""},
                new String[]{"708006", "CITY EXPRESS", "lost in space", "Kothrud Branch", "credit", "", "100", ""},
                new String[]{"708002", "CITY EXPRESS", "delivered", "Kothrud Branch", "credit", "", "100", ""}), Map.of());

        assertThat(r.applied()).isFalse();
        assertThat(r.rows()).isEqualTo(7);
        assertThat(r.create()).isEqualTo(4);
        assertThat(r.errors()).isEqualTo(3);
        assertThat(r.lines()).extracting(LegacyShipmentImportService.PlannedRow::status).containsExactly(
                ShipmentStatus.BOOKED, ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED,
                ShipmentStatus.DELIVERED, null, null);
        assertThat(r.lines().get(4).message()).contains("Choose our branch for the old branch \"Model Colony Branch\"");
        assertThat(r.lines().get(5).message()).contains("Unknown status");
        assertThat(r.lines().get(6).message()).contains("twice in this sheet");
        assertThat(r.branches()).anySatisfy(b -> {
            assertThat(b.oldName()).isEqualTo("Shaniwar Peth Branch");
            assertThat(b.branchId()).isEqualTo(shaniwar.getId());
        });
        assertThat(r.branches()).anySatisfy(b -> {
            assertThat(b.oldName()).isEqualTo("Model Colony Branch");
            assertThat(b.branchId()).isNull();
        });
        assertThat(r.unmatchedCustomers()).extracting(LegacyShipmentImportService.NameCount::name).containsExactly("CITY EXPRESS");
        verify(shipments, never()).save(any());
    }

    @Test
    void chosenBranchResolvesAnUnmatchedOldName() throws Exception {
        Report r = service.preview(sheet(
                new String[]{"708005", "CITY EXPRESS", "delivered", "Model Colony Branch", "credit", "", "100", ""}),
                Map.of("Model Colony Branch", kothrud.getId()));
        assertThat(r.create()).isEqualTo(1);
        assertThat(r.lines().get(0).branch()).isEqualTo("Kothrud");
    }

    @Test
    void importCreatesLiveShipmentsWithoutMoney() throws Exception {
        Report r = service.apply(sheet(
                new String[]{"708001", "PUSHPAK COURIER", "pending for inscan", "Shaniwar Peth Branch", "credit", "", "100", ""},
                new String[]{"708003", "CITY EXPRESS", "delivery", "Shaniwar Peth Branch", "upi", "premium same day", "250", "70", "rider@occpl.test"},
                new String[]{"708004", "CITY EXPRESS", "delivered", "Kothrud", "credit", "cargo", "20000", "", "bluedart.net", "Stamp and Sign"}),
                Map.of());
        assertThat(r.applied()).isTrue();
        assertThat(r.create()).isEqualTo(3);

        ArgumentCaptor<Shipment> s = ArgumentCaptor.forClass(Shipment.class);
        verify(shipments, org.mockito.Mockito.times(3)).save(s.capture());
        Shipment booked = s.getAllValues().get(0);
        assertThat(booked.getTrackingNumber()).isEqualTo("708001");
        assertThat(booked.getShipmentNumber()).isEqualTo("708001");
        assertThat(booked.getLegacyOrderId()).isEqualTo("708001");
        assertThat(booked.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(booked.getBusinessCustomerId()).isEqualTo(pushpak);
        assertThat(booked.getBookingBranchId()).isEqualTo(shaniwar.getId());
        assertThat(booked.getDeliveryBranchId()).isNull();
        assertThat(booked.getActualWeight()).isEqualByComparingTo("0.1");
        assertThat(booked.getChargeableWeight()).isEqualByComparingTo("1");   // a parcel: the next full kg
        assertThat(booked.getNumberOfPackages()).isEqualTo(2);
        assertThat(booked.isCommissionCredited()).isTrue();
        assertThat(booked.getSenderContact()).isEqualTo("-");

        Shipment out = s.getAllValues().get(1);
        assertThat(out.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(out.getDeliveryBranchId()).isEqualTo(shaniwar.getId());
        assertThat(out.getBusinessCustomerId()).isNull();
        Shipment delivered = s.getAllValues().get(2);
        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(delivered.getActualWeight()).isEqualByComparingTo("20");
        assertThat(delivered.getShipmentType()).isEqualTo(ShipmentType.NON_DOCUMENT);
        assertThat(delivered.isPodApproved()).isTrue();

        ArgumentCaptor<ShipmentCharge> c = ArgumentCaptor.forClass(ShipmentCharge.class);
        verify(charges, org.mockito.Mockito.times(3)).save(c.capture());
        assertThat(c.getAllValues().get(1).getNetAmount()).isEqualByComparingTo("70");
        assertThat(c.getAllValues().get(1).getGstAmount()).isEqualByComparingTo(BigDecimal.ZERO);

        ArgumentCaptor<DeliveryAssignment> a = ArgumentCaptor.forClass(DeliveryAssignment.class);
        verify(assignments, org.mockito.Mockito.times(2)).save(a.capture());
        assertThat(a.getAllValues().get(0).getStatus()).isEqualTo(DeliveryAssignmentStatus.ASSIGNED);
        assertThat(a.getAllValues().get(0).getDeliveryUserId()).isEqualTo(rider);
        assertThat(a.getAllValues().get(1).getStatus()).isEqualTo(DeliveryAssignmentStatus.DELIVERED);
        assertThat(a.getAllValues().get(1).getProofType()).isEqualTo(DeliveryProof.STAMP_AND_SIGN);
        assertThat(a.getAllValues().get(1).getDeliveryRemarks()).isEqualTo("Old delivery person: bluedart.net");
        verify(history, org.mockito.Mockito.times(3)).save(any());
    }

    @Test
    void reuploadMovesImportedShipmentsOnButNeverBackAndNeverTwice() throws Exception {
        imported.add(existing("708010", ShipmentStatus.OUT_FOR_DELIVERY));
        imported.add(existing("708011", ShipmentStatus.DELIVERED));
        imported.add(existing("708012", ShipmentStatus.MANIFEST_CREATED));
        DeliveryAssignment open = DeliveryAssignment.builder().build();
        open.setStatus(DeliveryAssignmentStatus.ASSIGNED);
        when(assignments.findByShipmentIdWithinCompany(imported.get(0).getId(), company)).thenReturn(java.util.Optional.of(open));
        takenHere.add(new Object[]{"708013", "PUN-000013"});

        Report r = service.apply(sheet(
                new String[]{"708010", "CITY EXPRESS", "delivered", "Shaniwar Peth Branch", "credit", "", "100", "", "", "Signature"},
                new String[]{"708011", "CITY EXPRESS", "delivery", "Shaniwar Peth Branch", "credit", "", "100", ""},
                new String[]{"708012", "CITY EXPRESS", "delivered", "Shaniwar Peth Branch", "credit", "", "100", ""},
                new String[]{"708013", "CITY EXPRESS", "delivered", "Shaniwar Peth Branch", "credit", "", "100", ""}), Map.of());

        assertThat(r.update()).isEqualTo(1);
        assertThat(r.unchanged()).isEqualTo(2);
        assertThat(r.errors()).isEqualTo(1);
        assertThat(r.lines().get(3).message()).contains("already used by a shipment booked here");
        assertThat(imported.get(0).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(open.getStatus()).isEqualTo(DeliveryAssignmentStatus.DELIVERED);
        assertThat(open.getProofType()).isEqualTo(DeliveryProof.SIGNATURE);
        assertThat(imported.get(1).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(imported.get(2).getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        verify(charges, never()).save(any());
    }

    private Shipment existing(String id, ShipmentStatus status) {
        Shipment s = Shipment.builder().legacyOrderId(id).trackingNumber(id).shipmentNumber(id).status(status)
                .bookingBranchId(shaniwar.getId()).deliveryBranchId(shaniwar.getId()).build();
        s.setId(UUID.randomUUID());
        return s;
    }

    @Test
    void refusesAnotherSheet() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet("x").createRow(0).createCell(0).setCellValue("AWB");
            wb.write(out);
            assertThatThrownBy(() -> service.preview(new ByteArrayInputStream(out.toByteArray()), Map.of()))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not the old software's shipment sheet");
        }
    }

    @Test
    void mappings() {
        assertThat(LegacyShipmentImportService.paymentCode("Credit")).isEqualTo("tbb");
        assertThat(LegacyShipmentImportService.paymentCode("upi")).isEqualTo("paid");
        assertThat(LegacyShipmentImportService.grams("100")).isEqualByComparingTo("0.1");
        assertThat(LegacyShipmentImportService.grams(null)).isEqualByComparingTo("0.001");
        assertThat(LegacyShipmentImportService.amount("250", "28")).isEqualByComparingTo("222");
        assertThat(LegacyShipmentImportService.proof("No Service")).isNull();
        assertThat(LegacyShipmentImportService.matchBranch("Shaniwar Peth Branch", List.of(shaniwar, kothrud))).isSameAs(shaniwar);
        assertThat(LegacyShipmentImportService.matchBranch("Kothrud Branch", List.of(shaniwar, kothrud))).isSameAs(kothrud);
        assertThat(LegacyShipmentImportService.matchBranch("Model Colony Branch", List.of(shaniwar, kothrud))).isNull();
    }

    /** Not a unit test: -Dlegacy.file=/path/to/export.xlsx prints what an upload of a real export would do. */
    @Test
    void realFileDryRun() throws Exception {
        String path = System.getProperty("legacy.file");
        if (path == null) return;
        try (InputStream in = new java.io.FileInputStream(path)) {
            Report r = service.preview(in, Map.of());
            System.out.printf("REAL rows=%d create=%d update=%d unchanged=%d errors=%d%nbyStatus=%s%n", r.rows(), r.create(),
                    r.update(), r.unchanged(), r.errors(), r.byStatus());
            r.branches().forEach(b -> System.out.println("BRANCH " + b));
            r.lines().stream().filter(l -> l.action() == Action.ERROR).map(l -> l.message())
                    .collect(java.util.stream.Collectors.groupingBy(m -> m.replaceAll("\\d{4,}", "#"), java.util.stream.Collectors.counting()))
                    .forEach((m, n) -> System.out.println("ERR " + n + " × " + m));
        }
    }
}
