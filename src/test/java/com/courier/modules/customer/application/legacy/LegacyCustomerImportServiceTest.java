package com.courier.modules.customer.application.legacy;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.charge.domain.BookingChargeCalc;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.legacy.LegacyCustomerImportService.Action;
import com.courier.modules.customer.application.legacy.LegacyCustomerImportService.Choices;
import com.courier.modules.customer.application.legacy.LegacyCustomerImportService.Report;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.shared.company.CompanyContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacyCustomerImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String[] CUSTOMER_HEADER = {"SrNo", "C.Code", "Parent Name", "Customer", "Company", "Email", "Phone",
            "City", "State", "Address", "Pincode", "Gstno", "Password", "Customer Type", "Action"};
    private static final String[] CHARGE_HEADER = {"Mode* [mode_id]", "Mode* [fuel_price]", "Company Type [docket_charge]",
            "Customer [customer_id]", "Customer [fov_min]", "Fov Below [fov_below]", "Fov Below [fov_above]", "Fov Base [fov_base]",
            "ODA Charge [pickup_charges]", "Delivery Charge [delivery_charge]", "Handling Charge [handling_charges]",
            "Handling Charge [insurance_charges]", "Reverse Pickup Charge [reverse_pickup_ch]", "Appointment Min [appointment_min]",
            "Appointment Min [appointment_perkg]", "Fuel From Date [fuel_from]", "Fuel From Date [fuel_to]", "CFT [cft]",
            "CFT [air_cft]", "Calculate Fuel Charge On [fc_type]", "COD Fixed [cod]", "COD Fixed [to_pay_charges]"};

    private final EntityManager em = mock(EntityManager.class);
    private final CustomerService customerService = mock(CustomerService.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private final ServiceTypeRepository serviceTypes = mock(ServiceTypeRepository.class);
    private final BookingChargeService charges = mock(BookingChargeService.class);
    private final List<Customer> existing = new ArrayList<>();
    private final jakarta.persistence.Query nativeUpdate = mock(jakarta.persistence.Query.class);
    private final ServiceType premium = type("PRM", "Premium");
    private LegacyCustomerImportService service;

    private static ServiceType type(String code, String name) {
        ServiceType t = new ServiceType();
        t.setCode(code);
        t.setName(name);
        t.setCompanyId(COMPANY);
        return t;
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        TypedQuery<Customer> q = mock(TypedQuery.class);
        when(em.createQuery(anyString(), eq(Customer.class))).thenReturn(q);
        when(q.setParameter(anyString(), any())).thenReturn(q);
        when(q.getResultList()).thenReturn(existing);
        when(em.createNativeQuery(anyString())).thenReturn(nativeUpdate);
        when(nativeUpdate.setParameter(anyString(), any())).thenReturn(nativeUpdate);
        when(serviceTypes.findAll()).thenReturn(List.of(type("SRF", "Surface"), premium));
        when(customerService.create(any())).thenAnswer(i -> {
            return Customer.builder().customerCode(i.<CreateCustomerCommand>getArgument(0).customerCode()).build();
        });
        service = new LegacyCustomerImportService(em, customerService, customerRepository, serviceTypes, charges);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static InputStream xlsx(String sheet, String[] header, Object[][] rows, String slabSheet, Object[][] slabs) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            write(wb.createSheet(sheet), header, rows);
            if (slabSheet != null) {
                write(wb.createSheet(slabSheet), new String[]{"Record ID", "Customer", "Slab No", "From", "To", "Rate %"}, slabs);
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private static void write(Sheet s, String[] header, Object[][] rows) {
        Row h = s.createRow(0);
        for (int i = 0; i < header.length; i++) h.createCell(i).setCellValue(header[i]);
        for (int r = 0; r < rows.length; r++) {
            Row row = s.createRow(r + 1);
            for (int i = 0; i < rows[r].length; i++) {
                if (rows[r][i] instanceof Number n) row.createCell(i).setCellValue(n.doubleValue());
                else if (rows[r][i] != null) row.createCell(i).setCellValue(String.valueOf(rows[r][i]));
            }
        }
    }

    private static Object[] customer(String code, String parent, String name, String email, Object phone, String gst, String type) {
        return new Object[]{1, code, parent, name, "OCCPL Logistics Pvt. Ltd.", email, phone, "PUNE", "MAHARASHTRA", "Some road",
                411016, gst, 123456789, type, "|"};
    }

    private InputStream customers() throws Exception {
        return xlsx("Sheet1", CUSTOMER_HEADER, new Object[][]{
                customer("OCCPL0001", null, "TACO Air - Moshi", "ops@taco.in", "09371121219", "27AAACT1848E1ZH", "Credit Customer"),
                customer("OCCPL0002", "TACO Air - Moshi", "TACO Air - Bhosari", "LU0001", 9371121219L, null, "Credit Customer"),
                customer("OCCPL0003", null, "Aexonic Technologies Pvt Ltd", "acc@aexonic.com", "9999999999", "27AAACT5566F1Z8", "Credit Customer"),
                customer("OCCPL0004", null, "CASH BOOKING - Kothrud Br.", null, null, null, "Wallet Customer"),
                customer("OCCPL0001", null, "TACO Air - Moshi", null, null, null, "Credit Customer")
        }, null, null);
    }

    private static Object[] chargeRow(String mode, Object fuel, String customer, String from, String to, Object... rest) {
        Object[] r = new Object[CHARGE_HEADER.length];
        r[0] = mode; r[1] = fuel; r[2] = 0; r[3] = customer; r[4] = 100; r[5] = "0.2"; r[6] = "0.1"; r[7] = 50000;
        r[8] = "1500.00"; r[9] = "0.00"; r[10] = "0.00"; r[11] = "0.00"; r[12] = "0.00"; r[13] = 0; r[14] = 0;
        r[15] = from; r[16] = to; r[17] = 2700; r[18] = 5000; r[19] = "total"; r[20] = 0; r[21] = 0;
        for (int i = 0; i + 1 < rest.length; i += 2) r[(Integer) rest[i]] = rest[i + 1];
        return r;
    }

    private InputStream chargesFile() throws Exception {
        String today = LocalDate.now().toString();
        return xlsx("All Charges", CHARGE_HEADER, new Object[][]{
                chargeRow("All Mode", 20, "TACO Air - Moshi", "2025-04-01", "2050-03-31", 20, 300),
                chargeRow("All Mode", 10, "TACO Air - Moshi", "2024-04-01", "2025-03-31"),
                chargeRow("Premium", 25, "TACO Air - Moshi", "2025-04-01", "2050-03-31"),
                chargeRow("Train", 15, "TACO Air - Bhosari", "2025-04-01", "2050-03-31"),
                chargeRow("All Mode", 0, "Nobody Ltd", "2025-04-01", "2050-03-31")
        }, "COD Slabs", new Object[][]{{1, "TACO Air - Moshi", 1, 1, 100, 10}, {1, "TACO Air - Moshi", 2, 100, 9999, 20}});
    }

    @Test
    @DisplayName("customers: new, existing filled, branch cash accounts and repeated codes skipped; no placeholder phones, no login IDs")
    void customersPlanned() throws Exception {
        Customer aexonic = Customer.builder().customerCode("CUSTQ5KD86QK").customerType(CustomerType.BUSINESS)
                .companyName("AEXONIC TECHNOLOGIES PVT LTD").firstName("a").lastName("b").build();
        existing.add(aexonic);

        Report r = service.preview(customers(), null, null);

        assertThat(r.create()).isEqualTo(2);
        assertThat(r.update()).isEqualTo(1);
        assertThat(r.skipped()).isEqualTo(2);
        var lines = r.customerLines();
        assertThat(lines.get(1).warnings()).anyMatch(w -> w.contains("login ID")).anyMatch(w -> w.contains("alternate mobile"))
                .anyMatch(w -> w.contains("No GST"));
        assertThat(lines.get(2).code()).isEqualTo("CUSTQ5KD86QK");
        assertThat(lines.get(2).warnings()).anyMatch(w -> w.contains("placeholder"));
        assertThat(lines.get(3).message()).contains("Branch cash account");
        assertThat(lines.get(4).message()).contains("Same code as row 2");
        verify(customerService, never()).create(any());
    }

    @Test
    @DisplayName("import: creates with the old code and name, credit, PAN from GST, phone once; fills only the existing one's empty fields")
    void customersApplied() throws Exception {
        Customer aexonic = Customer.builder().customerCode("CUSTQ5KD86QK").customerType(CustomerType.BUSINESS)
                .companyName("AEXONIC TECHNOLOGIES PVT LTD").firstName("a").lastName("b").email("keep@aexonic.com").build();
        existing.add(aexonic);

        service.apply(customers(), null, null);

        ArgumentCaptor<CreateCustomerCommand> cmd = ArgumentCaptor.forClass(CreateCustomerCommand.class);
        verify(customerService, times(2)).create(cmd.capture());
        CreateCustomerCommand taco = cmd.getAllValues().get(0);
        assertThat(taco.customerCode()).isEqualTo("OCCPL0001");
        assertThat(taco.companyName()).isEqualTo("TACO Air - Moshi");
        assertThat(taco.customerType()).isEqualTo(CustomerType.BUSINESS);
        assertThat(taco.mobile()).isEqualTo("9371121219");
        assertThat(taco.panNumber()).isEqualTo("AAACT1848E");
        assertThat(taco.billingPincode()).isEqualTo("411016");
        CreateCustomerCommand bhosari = cmd.getAllValues().get(1);
        assertThat(bhosari.mobile()).isNull();
        assertThat(bhosari.alternateMobile()).isEqualTo("9371121219");
        assertThat(bhosari.email()).isNull();
        assertThat(bhosari.gstNumber()).isNull();
        assertThat(aexonic.getEmail()).isEqualTo("keep@aexonic.com");
        assertThat(aexonic.getGstNumber()).isEqualTo("27AAACT5566F1Z8");
        assertThat(aexonic.getBillingCity()).isEqualTo("PUNE");
        verify(nativeUpdate).executeUpdate(); // Bhosari's parent: TACO Air - Moshi
    }

    @Test
    @DisplayName("charges: the row valid today per customer and mode; fuel, FOV, CFT, COD slabs; overrides; unknown modes listed until picked")
    void chargesPlannedAndApplied() throws Exception {
        Report r = service.preview(customers(), chargesFile(), null);
        assertThat(r.chargesApplied()).isEqualTo(2);
        assertThat(r.unmatchedModes()).extracting(LegacyCustomerImportService.NameCount::name).containsExactly("Train");
        assertThat(r.unmatchedChargeCustomers()).extracting(LegacyCustomerImportService.NameCount::name).containsExactly("Nobody Ltd");
        assertThat(r.chargeLines().get(1).message()).contains("valid today");

        UUID train = UUID.randomUUID();
        ServiceType trainType = type("TRN", "Rail");
        trainType.setId(train);
        when(serviceTypes.findAll()).thenReturn(List.of(type("SRF", "Surface"), premium, trainType));
        service.apply(customers(), chargesFile(), new Choices(Map.of(), Map.of("Train", train)));

        ArgumentCaptor<BookingChargeService.Settings> settings = ArgumentCaptor.forClass(BookingChargeService.Settings.class);
        verify(charges).saveCustomerSettings(any(), isNull(), isNull(), settings.capture());
        BookingChargeService.Settings all = settings.getValue();
        assertThat(all.fuelPercent()).isEqualByComparingTo("20");
        assertThat(all.fuelOn()).isEqualTo("TOTAL");
        assertThat(all.fovPercent()).isEqualByComparingTo("0.2");
        assertThat(all.fovValueLimit()).isEqualByComparingTo("50000");
        assertThat(all.fovPercentAbove()).isEqualByComparingTo("0.1");
        assertThat(all.fovMin()).isEqualByComparingTo("100");
        assertThat(all.cftSurface()).isEqualTo(2700);
        assertThat(all.codSlabs()).hasSize(2);
        verify(charges).saveCustomerSettings(any(), eq(premium.getId()), isNull(), any());
        verify(charges).saveCustomerSettings(any(), eq(train), isNull(), any());
        verify(charges).saveCustomerRate(any(), isNull(), isNull(), eq(BookingChargeCode.PICKUP),
                eq(new BookingChargeService.RateInput(BookingChargeCalc.FIXED, new BigDecimal("1500.00"), null, true)));
        verify(charges).saveCustomerRate(any(), isNull(), isNull(), eq(BookingChargeCode.COD),
                eq(new BookingChargeService.RateInput(BookingChargeCalc.PERCENT_OF_COD, BigDecimal.ZERO, new BigDecimal("300"), true)));
    }

    @Test
    @DisplayName("Fuel Master alone: rows go to the business customers already here, by name or picked code; others listed")
    void chargesOnlyForExistingCustomers() throws Exception {
        UUID tacoId = UUID.randomUUID();
        Customer taco = Customer.builder().customerCode("OCCPL0001").customerType(CustomerType.BUSINESS)
                .companyName("TACO AIR - MOSHI").firstName("a").lastName("b").build();
        taco.setId(tacoId);
        UUID bhosariId = UUID.randomUUID();
        Customer bhosari = Customer.builder().customerCode("OCCPL0002").customerType(CustomerType.BUSINESS)
                .companyName("Taco Bhosari Plant").firstName("a").lastName("b").build();
        bhosari.setId(bhosariId);
        existing.add(taco);
        existing.add(bhosari);

        Report preview = service.preview(null, chargesFile(), null);
        assertThat(preview.customers()).isZero();
        assertThat(preview.businessCustomers()).extracting(LegacyCustomerImportService.Option::code)
                .containsExactly("OCCPL0001", "OCCPL0002"); // by name: TACO AIR - MOSHI, Taco Bhosari Plant
        assertThat(preview.unmatchedChargeCustomers()).extracting(LegacyCustomerImportService.NameCount::name)
                .containsExactly("TACO Air - Bhosari", "Nobody Ltd");

        UUID train = UUID.randomUUID();
        ServiceType trainType = type("TRN", "Rail");
        trainType.setId(train);
        when(serviceTypes.findAll()).thenReturn(List.of(type("SRF", "Surface"), premium, trainType));
        Report r = service.apply(null, chargesFile(),
                new Choices(Map.of("TACO Air - Bhosari", "OCCPL0002"), Map.of("Train", train)));

        assertThat(r.chargesApplied()).isEqualTo(3);
        verify(customerService, never()).create(any());
        verify(charges).saveCustomerSettings(eq(tacoId), isNull(), isNull(), any());
        verify(charges).saveCustomerSettings(eq(tacoId), eq(premium.getId()), isNull(), any());
        verify(charges).saveCustomerSettings(eq(bhosariId), eq(train), isNull(), any());
    }

    @Test
    @DisplayName("Fuel Master modes: \"BY AIR\" is Air and \"Cargo\" is Surface Cargo without picking")
    void oldModeNames() throws Exception {
        UUID tacoId = UUID.randomUUID();
        Customer taco = Customer.builder().customerCode("OCCPL0001").customerType(CustomerType.BUSINESS)
                .companyName("TACO Air - Moshi").firstName("a").lastName("b").build();
        taco.setId(tacoId);
        existing.add(taco);
        ServiceType air = type("AIR", "Air");
        air.setId(UUID.randomUUID());
        ServiceType surfaceCargo = type("SURFACE_CARGO", "Surface Cargo");
        surfaceCargo.setId(UUID.randomUUID());
        when(serviceTypes.findAll()).thenReturn(List.of(type("SRF", "Surface"), premium, air, surfaceCargo));
        InputStream file = xlsx("All Charges", CHARGE_HEADER, new Object[][]{
                chargeRow("BY AIR", 20, "TACO Air - Moshi", "2025-04-01", "2050-03-31"),
                chargeRow("CARGO", 20, "TACO Air - Moshi", "2025-04-01", "2050-03-31")
        }, null, null);

        Report r = service.apply(null, file, new Choices(Map.of(), Map.of()));

        assertThat(r.unmatchedModes()).isEmpty();
        assertThat(r.chargesApplied()).isEqualTo(2);
        verify(charges).saveCustomerSettings(eq(tacoId), eq(air.getId()), isNull(), any());
        verify(charges).saveCustomerSettings(eq(tacoId), eq(surfaceCargo.getId()), isNull(), any());
    }

    @Test
    @DisplayName("Fuel Master needs a file")
    void noFiles() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.preview(null, null, null))
                .hasMessageContaining("Fuel Master");
    }

    @Test
    @DisplayName("FOV columns: tiered, above-only with a base, % typed in the base column, amounts in the % columns")
    void fovColumns() {
        List<String> notes = new ArrayList<>();
        BigDecimal p02 = new BigDecimal("0.2");
        var tiered = LegacyCustomerImportService.fov(p02, new BigDecimal("0.1"), new BigDecimal("50000"), notes);
        assertThat(tiered).isEqualTo(new LegacyCustomerImportService.Fov(p02, new BigDecimal("50000"), new BigDecimal("0.1")));

        // Gamerz Nation: no "below" %, 0.2 above ₹50,000: nothing up to the base.
        var aboveOnly = LegacyCustomerImportService.fov(null, p02, new BigDecimal("50000"), notes);
        assertThat(aboveOnly.percent()).isEqualByComparingTo("0");
        assertThat(aboveOnly.limit()).isEqualByComparingTo("50000");
        assertThat(aboveOnly.above()).isEqualByComparingTo("0.2");

        // Vanda Fashion Agency: 0.2 in the base column only.
        assertThat(LegacyCustomerImportService.fov(null, null, p02, notes))
                .isEqualTo(new LegacyCustomerImportService.Fov(p02, null, null));

        // Medline Healthcare: amounts in the % columns, 0.2 in the base column.
        assertThat(LegacyCustomerImportService.fov(new BigDecimal("50000"), new BigDecimal("51000"), p02, notes))
                .isEqualTo(new LegacyCustomerImportService.Fov(p02, null, null));

        // One % for both: no separate "above" %.
        assertThat(LegacyCustomerImportService.fov(p02, p02, null, notes))
                .isEqualTo(new LegacyCustomerImportService.Fov(p02, null, null));
        assertThat(LegacyCustomerImportService.fov(null, null, null, notes).percent()).isNull();
        assertThat(notes).anyMatch(n -> n.contains("Fov Base column"))
                .anyMatch(n -> n.contains("amounts, not %"));
    }

    @Test
    @DisplayName("phones: 10 digits after +91 / 0; placeholders and short numbers left out")
    void phones() {
        assertThat(LegacyCustomerImportService.mobile("+91 98220 12345")).isEqualTo("9822012345");
        assertThat(LegacyCustomerImportService.mobile("09371121219")).isEqualTo("9371121219");
        assertThat(LegacyCustomerImportService.mobile("9999999999")).isNull();
        assertThat(LegacyCustomerImportService.mobile("999999999")).isNull();
        assertThat(LegacyCustomerImportService.mobile(null)).isNull();
        assertThat(LegacyCustomerImportService.splitName("SAA TECHNILOGIES")).containsExactly("SAA", "TECHNILOGIES");
        assertThat(LegacyCustomerImportService.splitName("Medline")).containsExactly("Medline", "-");
    }
}
