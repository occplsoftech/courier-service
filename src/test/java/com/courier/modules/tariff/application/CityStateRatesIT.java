package com.courier.modules.tariff.application;

import com.courier.CourierApplication;
import com.courier.modules.master.domain.RegionalZoneRepository;
import com.courier.modules.tariff.application.CustomerTariffImportService.UploadOptions;
import com.courier.modules.tariff.application.CustomerTariffImportService.UploadResult;
import com.courier.modules.tariff.application.TariffQuoteService.Quote;
import com.courier.modules.tariff.application.TariffQuoteService.QuoteInput;
import com.courier.modules.tariff.application.TariffZoneService.LocationInput;
import com.courier.modules.tariff.application.TariffZoneService.ZoneInput;
import com.courier.modules.tariff.domain.LocationScope;
import com.courier.modules.tariff.domain.ZoneUsage;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A customer's sheet with State and City columns (the layout of SHREE ANJANI.xlsx), uploaded and priced against a real MySQL
 * with the real India Post geography: the city's rate, then the state's, then the Region's (VIDHARBHA), then the Zone's
 * (CENTRAL). Runs only when a datasource is given ({@code -Dspring.datasource.url=...}); rolled back.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class CityStateRatesIT {

    private static final String PUNE = "411030";
    private static final String AMRAVATI = "444601";
    /** Amravati district, but another taluka. */
    private static final String ACHALPUR = "444806";
    private static final String NAGPUR = "440001";

    @Autowired private CustomerTariffImportService upload;
    @Autowired private CustomerTariffWorkbookService workbook;
    @Autowired private TariffQuoteService quotes;
    @Autowired private TariffRateCardService cardService;
    @Autowired private TariffZoneService zones;
    @Autowired private RegionalZoneRepository regions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private jakarta.persistence.EntityManager em;

    private final UUID company = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();
    private UUID surface;
    private UUID parcel;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), company, "it@x.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        jdbc.update("INSERT INTO customers (id, company_id, customer_code, customer_type, company_name, first_name, last_name, mobile, "
                + "status, billing_frequency, default_payment_mode, created_at, updated_at) VALUES (?,?,'IT1','BUSINESS','Shree Anjani',"
                + "'I','T','9812345678','ACTIVE','MONTHLY','CREDIT',NOW(6),NOW(6))", bytes(customer), bytes(company));
        surface = master("master_service_types", "SURFACE", "Surface");
        parcel = master("master_package_types", "NONDOC", "Non Document");
        for (String code : List.of("PUNE", "X_PUNE", "MAHARASHTRA", "X_MAHARASHTRA", "VIDHARBHA", "REST_OF_INDIA")) {
            zones.create(new ZoneInput(code, code.replace("X_", "X - "), ZoneUsage.BOTH, null, 0),
                    List.of(new LocationInput(LocationScope.REGIONAL_ZONE, null, null, null, null, region(code))));
        }
        for (String code : List.of("NORTH", "SOUTH", "EAST", "WEST", "CENTRAL")) {
            zones.create(new ZoneInput(code, code, ZoneUsage.TO, null, 9), List.of());
        }
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("the customer's real sheet: all 16 rows upload, and each city gets its own rate")
    void realSheet() throws IOException {
        UploadResult r = send(
                row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 20, 300, "Fixed"),
                row("VIDHARBHA", "MAHARASHTRA", "AKOLA", 0.001, 20, 300, "Fixed"),
                row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 20.001, 9999, 15, "Per Kg"),
                row("VIDHARBHA", "MAHARASHTRA", "AKOLA", 20.001, 9999, 15, "Per Kg"),
                row("SOUTH", "KARNATAKA", "BELGAUM", 0.001, 20, 300, "Fixed"),
                row("SOUTH", "KARNATAKA", "BELGAUM", 20.01, 9999, 15, "Per Kg"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "RATNAGIRI", 0.001, 20, 200, "Fixed"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "OSMANABAD", 0.001, 20, 200, "Fixed"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "RATNAGIRI", 20.01, 9999, 10, "Per Kg"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "OSMANABAD", 20.001, 9999, 10, "Per Kg"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "DHULE", 0.01, 20, 300, "Fixed"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "DHULE", 20.001, 9999, 15, "Per Kg"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "CHIPLUN", 0.001, 20, 200, "Fixed"),
                row("MAHARASHTRA", "MAHARASHTRA", "LATUR", 0.01, 20, 200, "Fixed"),
                row("EXMAHARASHTRA", "MAHARASHTRA", "CHIPLUN", 20.001, 9999, 10, "Per Kg"),
                row("MAHARASHTRA", "MAHARASHTRA", "LATUR", 20.001, 9999, 10, "Per Kg"));

        assertThat(r.sheet().imported()).isTrue();
        // Eight cities; a name covers every city of the state called that (three places named Akola, for one).
        assertThat(r.sheet().lanes().stream().map(l -> l.cityName().replaceAll(" \\(.*", "")).distinct()).hasSize(8);
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("300");
        assertThat(freight(AMRAVATI, "25")).isEqualByComparingTo("375");
        assertThat(freight("444001", "20")).isEqualByComparingTo("300");
        assertThat(freight("590001", "21")).isEqualByComparingTo("315");
        assertThat(freight("415612", "21")).isEqualByComparingTo("210");
        assertThat(freight("413501", "5")).isEqualByComparingTo("200");
        assertThat(freight("424001", "5")).isEqualByComparingTo("300");
        assertThat(freight("415605", "5")).isEqualByComparingTo("200");
        assertThat(freight("413512", "5")).isEqualByComparingTo("200");
        // Nothing for the rest of Amravati district or for Nagpur: city rates stay inside their city.
        assertThat(price(ACHALPUR, "5")).isEmpty();
        assertThat(price(NAGPUR, "5")).isEmpty();
    }

    @Test
    @DisplayName("city, then state, then Region, then Zone; each only where the narrower one has no rate")
    void order() throws IOException {
        send(row("CENTRAL", null, null, 0.001, 9999, 40, "Fixed"), row("WEST", null, null, 0.001, 9999, 40, "Fixed"));
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("40");

        send(row("VIDHARBHA", null, null, 0.001, 9999, 30, "Fixed"));
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("30");
        assertThat(freight("413512", "5")).as("Latur is not in VIDHARBHA").isEqualByComparingTo("40");

        send(row("VIDHARBHA", "MAHARASHTRA", null, 0.001, 9999, 20, "Fixed"));
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("20");
        assertThat(freight("413512", "5")).as("a state rate covers the whole state").isEqualByComparingTo("20");

        send(row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"));
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
        assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo("20");
        assertThat(quotes.quoteAll(input(AMRAVATI, "5")).quotes()).singleElement()
                .satisfies(q -> assertThat(q.price().freight().amount()).isEqualByComparingTo("10"));
    }

    @Test
    @DisplayName("a city rate under VIDHARBHA does not stop the rest of VIDHARBHA from using the wide Zone's rate")
    void cityRateDoesNotHideTheZone() throws IOException {
        send(row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"),
                row("CENTRAL", null, null, 0.001, 9999, 40, "Fixed"), row("WEST", null, null, 0.001, 9999, 40, "Fixed"));

        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
        assertThat(freight(NAGPUR, "5")).isEqualByComparingTo("40");
        assertThat(quotes.quoteAll(input(NAGPUR, "5")).quotes()).hasSize(1);
    }

    @Test
    @DisplayName("a city rate also prices the reverse pickup from that city")
    void reversePickup() throws IOException {
        send(row("VIDHARBHA", null, null, 0.001, 9999, 30, "Fixed"), row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"));

        Quote q = quotes.quote(new QuoteInput(AMRAVATI, PUNE, surface, parcel, new BigDecimal("5"), null, null, null, 1, null,
                false, LocalDate.of(2026, 12, 29), customer));
        assertThat(q.price().freight().amount()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("a sheet with two from zones saves the city rates of both cards")
    void twoFromZones() throws IOException {
        Object[] fromVidharbha = row("PUNE", "MAHARASHTRA", "LATUR", 0.001, 9999, 70, "Fixed");
        fromVidharbha[2] = "VIDHARBHA";
        UploadResult r = send(row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"), fromVidharbha);

        assertThat(r.cards()).hasSize(2);
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
        assertThat(quotes.quote(new QuoteInput(NAGPUR, "413512", surface, parcel, new BigDecimal("5"), null, null, null, 1, null,
                false, LocalDate.of(2026, 12, 29), customer)).price().freight().amount()).isEqualByComparingTo("70");
    }

    @Test
    @DisplayName("the export has the state and city, and uploads again unchanged")
    void exportRoundTrip() throws IOException {
        send(row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"),
                row("MAHARASHTRA", "MAHARASHTRA (STATE)", null, 0.001, 9999, 20, "Fixed"), row("VIDHARBHA", null, null, 0.001, 9999, 30, "Fixed"));

        UploadResult again = upload.importFile(customer, new UploadOptions(null, null),
                new MockMultipartFile("file", "rates.xlsx", null, workbook.export(customer)));

        assertThat(again.sheet().lanes()).hasSize(3).allMatch(l -> l.replaces());
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
        assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo("20");
    }

    @Test
    @DisplayName("a district rate is used after the city's and before the state's, and only inside that district")
    void districtRate() throws IOException {
        send(row("VIDHARBHA", "MAHARASHTRA", null, 0.001, 9999, 20, "Fixed"), inDistrict("AMRAVATI", null, 15));
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("15");
        assertThat(freight(ACHALPUR, "5")).as("every city of the district").isEqualByComparingTo("15");
        assertThat(freight(NAGPUR, "5")).as("another district takes the state's").isEqualByComparingTo("20");

        send(row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"));
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
        assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo("15");
        assertThat(quotes.quoteAll(input(ACHALPUR, "5")).quotes()).singleElement()
                .satisfies(q -> assertThat(q.price().freight().amount()).isEqualByComparingTo("15"));
        // The way back from that district.
        assertThat(quotes.quote(new QuoteInput(ACHALPUR, PUNE, surface, parcel, new BigDecimal("5"), null, null, null, 1, null,
                false, LocalDate.of(2026, 12, 29), customer)).price().freight().amount()).isEqualByComparingTo("15");

        UploadResult again = upload.importFile(customer, new UploadOptions(null, null),
                new MockMultipartFile("file", "rates.xlsx", null, workbook.export(customer)));
        assertThat(again.sheet().lanes()).hasSize(3).allMatch(l -> l.replaces());
        em.flush();
        assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo("15");
        assertThat(freight(NAGPUR, "5")).isEqualByComparingTo("20");
    }

    @Test
    @DisplayName("Add a lane: a district's rate is saved, replaced and removed without touching the city's or the state's")
    void districtLaneByHand() throws IOException {
        UUID card = send(row("VIDHARBHA", "MAHARASHTRA", null, 0.001, 9999, 20, "Fixed"), row("VIDHARBHA", "MAHARASHTRA", "AMRAVATI", 0.001, 9999, 10, "Fixed"))
                .cards().get(0).rateCardId();
        UUID zone = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM tariff_zones WHERE company_id = ? AND code = 'VIDHARBHA'", UUID.class, (Object) bytes(company));
        UUID district = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM master_districts WHERE name = 'Amravati' AND deleted = 0", UUID.class);
        for (String rate : List.of("14", "15")) {
            cardService.saveLane(card, new TariffRateCardService.LaneInput(zone, null, district, null, surface, parcel, List.of(new TariffRateCardService.SlabInput(
                    new BigDecimal("0.001"), new BigDecimal("9999"), com.courier.modules.tariff.domain.SlabRateType.FIXED, new BigDecimal(rate), null))));
            em.flush();
            assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo(rate);
        }
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
        assertThat(freight(NAGPUR, "5")).isEqualByComparingTo("20");
        cardService.deleteLane(card, zone, null, district, null, surface, parcel);
        em.flush();
        assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo("20");
        assertThat(freight(AMRAVATI, "5")).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("a district rate alone leaves the other districts to the wide Zone's rate")
    void districtRateDoesNotHideTheZone() throws IOException {
        send(inDistrict("AMRAVATI", null, 15), row("CENTRAL", null, null, 0.001, 9999, 40, "Fixed"), row("WEST", null, null, 0.001, 9999, 40, "Fixed"));
        assertThat(freight(ACHALPUR, "5")).isEqualByComparingTo("15");
        assertThat(freight(NAGPUR, "5")).isEqualByComparingTo("40");
    }

    // ------------------------------------------------------------------ helpers

    private static Object[] inDistrict(String district, String city, double rate) {
        Object[] r = java.util.Arrays.copyOf(row("VIDHARBHA", "MAHARASHTRA", city, 0.001, 9999, rate, "Fixed"), 15);
        r[14] = district;
        return r;
    }

    private static Object[] row(String to, String state, String city, double from, double upTo, double rate, String type) {
        return new Object[]{1, "SELF", "PUNE", to, state, city, "SURFACE", "Non Document", "01-04-2026", from, upTo, rate, type, "-->"};
    }

    private UploadResult send(Object[]... rows) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("Sheet1");
            s.createRow(0).createCell(0).setCellValue("Admin");
            String[] header = {"Sr.", "Courier", "from zone", "to zone", "State", "City", "Mode", "Product", "Applicable From",
                    "Weight From", "Weight To", "Rate", "Rate Type", "Action", "District"};
            Row h = s.createRow(1);
            for (int i = 0; i < header.length; i++) {
                h.createCell(i).setCellValue(header[i]);
            }
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r + 2);
                for (int c = 0; c < rows[r].length; c++) {
                    if (rows[r][c] instanceof Number n) {
                        row.createCell(c).setCellValue(n.doubleValue());
                    } else if (rows[r][c] != null) {
                        row.createCell(c).setCellValue(rows[r][c].toString());
                    }
                }
            }
            wb.write(out);
            MockMultipartFile file = new MockMultipartFile("file", "rates.xlsx", null, out.toByteArray());
            assertThat(upload.preview(customer, new UploadOptions(null, null), file).sheet().errors()).isEmpty();
            UploadResult saved = upload.importFile(customer, new UploadOptions(null, null), file);
            em.flush(); // each upload is its own transaction in the app
            return saved;
        }
    }

    private QuoteInput input(String to, String kg) {
        return new QuoteInput(PUNE, to, surface, parcel, new BigDecimal(kg), null, null, null, 1, null, false,
                LocalDate.of(2026, 12, 29), customer);
    }

    private BigDecimal freight(String to, String kg) {
        return quotes.quote(input(to, kg)).price().freight().amount();
    }

    private java.util.Optional<Quote> price(String to, String kg) {
        try {
            return java.util.Optional.of(quotes.quote(input(to, kg)));
        } catch (com.courier.shared.exception.BusinessRuleException none) {
            return java.util.Optional.empty();
        }
    }

    private UUID region(String code) {
        return CompanyContext.runAs(com.courier.modules.master.domain.GlobalMasters.PLATFORM_COMPANY_ID, () -> regions
                .findByCodeWithinCompany(code, com.courier.modules.master.domain.GlobalMasters.PLATFORM_COMPANY_ID).orElseThrow().getId());
    }

    private UUID master(String table, String code, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO " + table + " (id, company_id, code, name, status, display_order, created_at, updated_at, deleted, version) "
                + "VALUES (?,?,?,?,'ACTIVE',0,NOW(6),NOW(6),FALSE,0)", bytes(id), bytes(company), code, name);
        return id;
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
