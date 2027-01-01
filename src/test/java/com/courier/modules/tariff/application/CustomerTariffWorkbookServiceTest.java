package com.courier.modules.tariff.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.tariff.domain.ChargeCalcMethod;
import com.courier.modules.tariff.domain.SlabRateType;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.domain.TariffZoneRepository;
import com.courier.modules.tariff.domain.ZoneUsage;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerTariffWorkbookServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @Mock private TariffRateCardRepository cards;
    @Mock private TariffRateSlabRepository slabs;
    @Mock private TariffChargeRuleRepository charges;
    @Mock private TariffZoneRepository zones;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private CustomerPortalLookup customers;
    @Mock private TariffRateCardService rateCardService;

    private CustomerTariffWorkbookService service;
    private TariffRateImportService importer;
    private final UUID customerId = UUID.randomUUID();
    private final TariffZone pune = zone("EXPUNE", "Ex Pune", ZoneUsage.BOTH);
    private final TariffZone central = zone("CENTRAL", "Central India", ZoneUsage.TO);
    private final ServiceType surface = serviceType("SURFACE", "Surface");
    private final PackageType nondoc = packageType("NONDOC", "Non Document");
    private TariffRateCard card;

    private static TariffZone zone(String code, String name, ZoneUsage usage) {
        TariffZone z = TariffZone.builder().code(code).name(name).zoneUsage(usage).build();
        z.setCompanyId(COMPANY);
        return z;
    }

    private static ServiceType serviceType(String code, String name) {
        ServiceType s = new ServiceType();
        s.setCode(code);
        s.setName(name);
        return s;
    }

    private static PackageType packageType(String code, String name) {
        PackageType p = new PackageType();
        p.setCode(code);
        p.setName(name);
        return p;
    }

    private TariffRateSlab slab(String from, String to, SlabRateType type, String rate, String step) {
        return TariffRateSlab.builder().rateCardId(card.getId()).toZoneId(central.getId()).serviceTypeId(surface.getId())
                .packageTypeId(nondoc.getId()).weightFromKg(new BigDecimal(from)).weightToKg(new BigDecimal(to)).rateType(type)
                .rate(new BigDecimal(rate)).stepKg(step == null ? null : new BigDecimal(step)).build();
    }

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new CustomerTariffWorkbookService(cards, slabs, charges, zones, serviceTypeService, packageTypeService, customers);
        importer = new TariffRateImportService(cards, slabs, zones, serviceTypeService, packageTypeService, rateCardService);
        card = TariffRateCard.builder().code("CUST-OCCPL0001-EXPUNE").name("Shree Traders Ex Pune").fromZoneId(pune.getId())
                .customerId(customerId).effectiveFrom(LocalDate.of(2026, 12, 1)).build();
        card.setCompanyId(COMPANY);
        card.setStatus(TariffStatus.ACTIVE);
        when(cards.findByCustomer(COMPANY, customerId, null, null)).thenReturn(List.of(card));
        when(cards.findAllCustomerCards(COMPANY)).thenReturn(List.of(card));
        when(cards.findByIdWithinCompany(card.getId(), COMPANY)).thenReturn(Optional.of(card));
        when(zones.findByIdWithinCompany(pune.getId(), COMPANY)).thenReturn(Optional.of(pune));
        when(zones.findByIdWithinCompany(central.getId(), COMPANY)).thenReturn(Optional.of(central));
        when(zones.search(eq(COMPANY), any(), any(), any())).thenReturn(List.of(pune, central));
        when(serviceTypeService.search(any(), any())).thenReturn(new PageImpl<>(List.of(surface)));
        when(packageTypeService.search(any(), any())).thenReturn(new PageImpl<>(List.of(nondoc)));
        when(slabs.findLaneAt(any(), any(), any(), any(), any(), any(), any(), any())).thenCallRealMethod();
        when(slabs.findLane(any(), any(), any(), any(), any())).thenReturn(List.of());
        when(slabs.findByCard(COMPANY, card.getId())).thenReturn(List.of(
                slab("1.001", "999", SlabRateType.PER_EXTRA_KG, "30", "0.5"),
                slab("0.001", "0.5", SlabRateType.FIXED, "40", null),
                slab("0.501", "1", SlabRateType.FIXED, "60", null)));
        TariffChargeRule fuel = TariffChargeRule.builder().rateCardId(card.getId()).chargeCode("FUEL").chargeName("Fuel surcharge")
                .calcMethod(ChargeCalcMethod.PERCENT_OF_FREIGHT).chargeValue(new BigDecimal("10")).build();
        when(charges.findByCard(COMPANY, card.getId())).thenReturn(List.of(fuel));
        Customer shree = mock(Customer.class);
        when(shree.displayName()).thenReturn("Shree Traders");
        when(shree.getCustomerCode()).thenReturn("OCCPL0001");
        when(customers.findActiveBusinessCustomer(COMPANY, customerId)).thenReturn(Optional.of(shree));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static List<List<String>> rows(byte[] xlsx, String sheet) throws IOException {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            DataFormatter f = new DataFormatter();
            Sheet s = wb.getSheet(sheet);
            List<List<String>> out = new ArrayList<>();
            for (Row r : s) {
                List<String> cells = new ArrayList<>();
                for (int c = 0; c < r.getLastCellNum(); c++) {
                    cells.add(r.getCell(c) == null ? "" : f.formatCellValue(r.getCell(c)));
                }
                out.add(cells);
            }
            return out;
        }
    }

    private static MockMultipartFile file(byte[] xlsx) {
        return new MockMultipartFile("file", "rates.xlsx", "application/octet-stream", xlsx);
    }

    @Test
    @DisplayName("export: every band in the upload layout, lightest first, with the card and its charges on their own sheets")
    void exportsRatesWithDetails() throws IOException {
        byte[] xlsx = service.export(customerId);

        List<List<String>> rates = rows(xlsx, "Rates");
        assertThat(rates.get(0)).startsWith("Sr", "Courier", "From Zone", "To Zone", "State", "District", "City", "Mode", "Product",
                "Applicable From", "Weight From", "Weight To", "Rate", "Rate Type", "Step (kg)", "Customer");
        assertThat(rates).hasSize(4);
        assertThat(rates.get(1)).startsWith("1", "", "EXPUNE", "CENTRAL", "", "", "", "Surface", "Non Document", "01-12-2026",
                "0.001", "0.5", "40", "Fixed");
        assertThat(rates.get(3).subList(10, 18)).containsExactly("1.001", "999", "30", "Addition 500GM", "0.5", "Shree Traders",
                "OCCPL0001", "CUST-OCCPL0001-EXPUNE");

        List<List<String>> cardRows = rows(xlsx, "Rate Cards");
        assertThat(cardRows.get(1)).startsWith("Shree Traders", "OCCPL0001", "CUST-OCCPL0001-EXPUNE", "Shree Traders Ex Pune",
                "EXPUNE", "01-12-2026", "", "Active", "18");
        List<List<String>> chargeRows = rows(xlsx, "Charges");
        assertThat(chargeRows.get(1)).startsWith("Shree Traders", "CUST-OCCPL0001-EXPUNE", "FUEL", "Fuel surcharge",
                "Percent of freight", "10");
    }

    @Test
    @DisplayName("export: the Rates sheet reads back through the upload with no errors (it can be changed and uploaded again)")
    void exportUploadsAgain() {
        TariffRateImportService.Result r = importer.preview(card.getId(), file(service.export(customerId)));

        assertThat(r.errors()).isEmpty();
        assertThat(r.lanes()).singleElement().satisfies(l -> {
            assertThat(l.toZoneCode()).isEqualTo("CENTRAL");
            assertThat(l.slabCount()).isEqualTo(3);
        });
    }

    @Test
    @DisplayName("template: the upload's columns with example rows that read with no errors, and the lists to choose from")
    void templateUploads() throws IOException {
        byte[] xlsx = service.template();

        assertThat(rows(xlsx, "Rates").get(0)).containsExactlyElementsOf(CustomerTariffWorkbookService.UPLOAD_COLUMNS);
        List<List<String>> lists = rows(xlsx, "Lists");
        assertThat(lists.get(0)).containsExactly("From Zones", "To Zones", "To Zone Names", "Modes", "Products", "Rate Types");
        assertThat(lists.get(1)).startsWith("EXPUNE", "EXPUNE", "Ex Pune", "Surface", "Non Document", "Fixed");
        assertThat(lists.get(2).get(1)).isEqualTo("CENTRAL");

        TariffRateImportService.Result r = importer.preview(card.getId(), file(xlsx));
        assertThat(r.errors()).isEmpty();
        assertThat(r.lanes()).hasSize(2);
    }

    @Test
    @DisplayName("export: all customers when none is chosen; a clear message when there is nothing to export")
    void exportAllOrNothing() {
        assertThat(service.export(null)).isNotEmpty();
        when(cards.findByCustomer(eq(COMPANY), eq(customerId), isNull(), isNull())).thenReturn(List.of());
        assertThatThrownBy(() -> service.export(customerId)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no rate card yet");
    }

    @Test
    void rateTypeWords() {
        assertThat(CustomerTariffWorkbookService.rateTypeText(SlabRateType.FIXED, null)).isEqualTo("Fixed");
        assertThat(CustomerTariffWorkbookService.rateTypeText(SlabRateType.PER_BOX, null)).isEqualTo("Per Box");
        assertThat(CustomerTariffWorkbookService.rateTypeText(SlabRateType.PER_EXTRA_KG, new BigDecimal("0.50"))).isEqualTo("Addition 500GM");
        assertThat(CustomerTariffWorkbookService.rateTypeText(SlabRateType.PER_EXTRA_KG, BigDecimal.ONE)).isEqualTo("Per Kg");
    }
}
