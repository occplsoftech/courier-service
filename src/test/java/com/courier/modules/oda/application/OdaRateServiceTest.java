package com.courier.modules.oda.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.oda.application.OdaRateService.CardInput;
import com.courier.modules.oda.domain.OdaRateCard;
import com.courier.modules.oda.domain.OdaRateCardRepository;
import com.courier.modules.oda.domain.OdaRateMode;
import com.courier.modules.oda.domain.OdaRateTable;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Saving, copying and the Excel sheet, both ways. */
class OdaRateServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final OdaRateTable TABLE = new OdaRateTable(Arrays.asList(50, null), Arrays.asList(20, null),
            List.of(List.of("300", "8/kg min 500"), List.of("600", "0")));

    private final OdaRateCardRepository cards = mock(OdaRateCardRepository.class);
    private final CustomerPortalLookup customers = mock(CustomerPortalLookup.class);
    private final ServiceTypeRepository serviceTypes = mock(ServiceTypeRepository.class);
    private final OdaRateService service = new OdaRateService(cards, customers, serviceTypes, new OdaRateWorkbook(), mock(AuditService.class),
            new ObjectMapper());
    private final List<OdaRateCard> rows = new ArrayList<>();
    private final List<Customer> all = new ArrayList<>();
    private Customer acme;
    private Customer beta;
    private ServiceType surface;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        acme = customer("0008", "Acme");
        beta = customer("0118", "Beta");
        surface = new ServiceType();
        surface.setId(UUID.randomUUID());
        surface.setCode("SRF");
        surface.setName("Surface");
        when(serviceTypes.findAll(any(Specification.class))).thenReturn(List.of(surface));
        when(serviceTypes.findByIdWithinCompany(surface.getId(), COMPANY)).thenReturn(Optional.of(surface));
        when(customers.activeBusinessCustomers(COMPANY)).thenReturn(all);
        when(cards.save(any())).thenAnswer(i -> {
            OdaRateCard c = i.getArgument(0);
            if (!rows.contains(c)) {
                c.setId(UUID.randomUUID());
                rows.add(c);
            }
            return c;
        });
        when(cards.saveAndFlush(any())).thenAnswer(i -> {
            rows.remove(i.<OdaRateCard>getArgument(0));
            return i.getArgument(0);
        });
        when(cards.findAllOfCompany(COMPANY)).thenAnswer(i -> new ArrayList<>(rows));
        when(cards.findFor(eq(COMPANY), any())).thenAnswer(i -> rows.stream()
                .filter(c -> c.getCustomerId() == null || c.getCustomerId().equals(i.getArgument(1))).toList());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private Customer customer(String code, String name) {
        Customer c = mock(Customer.class);
        UUID id = UUID.randomUUID();
        when(c.getId()).thenReturn(id);
        when(c.getCustomerCode()).thenReturn(code);
        when(c.displayName()).thenReturn(name);
        when(customers.findActiveBusinessCustomer(COMPANY, id)).thenReturn(Optional.of(c));
        all.add(c);
        return c;
    }

    private void save(Customer c, ServiceType s, OdaRateMode mode, String percent) {
        service.save(new CardInput(c == null ? null : c.getId(), s == null ? null : s.getId(), mode,
                percent == null ? null : new BigDecimal(percent), mode == OdaRateMode.TABLE ? TABLE : null));
    }

    private static byte[] edit(byte[] file, Consumer<Sheet> change) throws Exception {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file)); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            change.accept(wb.getSheetAt(0));
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("saving twice keeps one card; the company only takes a table; a percentage is needed for percent")
    void saves() {
        save(null, null, OdaRateMode.TABLE, null);
        save(null, null, OdaRateMode.TABLE, null);
        assertThat(rows).hasSize(1);
        assertThatThrownBy(() -> save(null, null, OdaRateMode.NONE, null)).hasMessageContaining("company");
        assertThatThrownBy(() -> save(acme, null, OdaRateMode.PERCENT, null)).hasMessageContaining("percentage");
        assertThatThrownBy(() -> save(acme, null, OdaRateMode.PERCENT, "-101")).hasMessageContaining("-100");
    }

    @Test
    @DisplayName("copying gives the other customer exactly the same cards")
    void copies() {
        save(acme, null, OdaRateMode.TABLE, null);
        save(beta, surface, OdaRateMode.NONE, null);
        assertThat(service.copy(acme.getId(), List.of(beta.getId(), acme.getId()))).isEqualTo(1);
        assertThat(service.list()).filteredOn(c -> beta.getId().equals(c.customerId())).singleElement().satisfies(c -> {
            assertThat(c.serviceTypeId()).isNull();
            assertThat(c.table()).isEqualTo(TABLE);
        });
        assertThatThrownBy(() -> service.copy(acme.getId(), List.of())).hasMessageContaining("Choose");
    }

    @Test
    @DisplayName("the downloaded sheet uploads as it is, for the company and customers, and only the check saves nothing")
    void excelRoundTrip() {
        save(null, null, OdaRateMode.TABLE, null);
        save(acme, null, OdaRateMode.PERCENT, "-20");
        save(acme, surface, OdaRateMode.TABLE, null);
        save(beta, surface, OdaRateMode.NONE, null);
        var before = service.list().stream().map(c -> List.of(String.valueOf(c.customerCode()), String.valueOf(c.serviceTypeCode()), c.mode(),
                String.valueOf(c.percent() == null ? null : c.percent().intValue()), String.valueOf(c.table()))).toList();
        byte[] file = service.export();
        rows.clear();

        var checked = service.importSheet(file, false);
        assertThat(checked.errors()).isEmpty();
        assertThat(checked.saved()).isFalse();
        assertThat(rows).isEmpty();

        var done = service.importSheet(file, true);
        assertThat(done.saved()).isTrue();
        assertThat(done.companyCards()).isEqualTo(1);
        assertThat(done.customers()).isEqualTo(2);
        assertThat(done.customerCards()).isEqualTo(3);
        assertThat(service.list().stream().map(c -> List.of(String.valueOf(c.customerCode()), String.valueOf(c.serviceTypeCode()), c.mode(),
                String.valueOf(c.percent() == null ? null : c.percent().intValue()), String.valueOf(c.table()))).toList()).isEqualTo(before);
    }

    @Test
    @DisplayName("the empty sheet uploaded untouched changes nothing; one error saves nothing")
    void excelErrors() throws Exception {
        byte[] empty = service.export();
        var untouched = service.importSheet(empty, true);
        assertThat(untouched.companyCards() + untouched.customerCards()).isZero();
        assertThat(rows).isEmpty();

        save(null, null, OdaRateMode.TABLE, null);
        save(acme, null, OdaRateMode.TABLE, null);
        byte[] good = service.export();
        rows.clear();
        var badCode = service.importSheet(edit(good, s -> s.getRow(3).getCell(0).setCellValue("9999")), true);
        assertThat(badCode.saved()).isFalse();
        assertThat(badCode.errors()).anyMatch(e -> e.contains("9999"));
        var noCode = service.importSheet(edit(good, s -> s.getRow(3).removeCell(s.getRow(3).getCell(0))), true);
        assertThat(noCode.errors()).anyMatch(e -> e.contains("customer code of Acme"));
        assertThat(rows).isEmpty();
        assertThatThrownBy(() -> service.importSheet("not excel".getBytes(), true)).hasMessageContaining("not an Excel file");
    }

    @Test
    @DisplayName("the sheet lists every customer; what is already so is not counted, and Same as company takes a customer's card away")
    void excelAllCustomers() throws Exception {
        save(null, null, OdaRateMode.TABLE, null);
        save(acme, null, OdaRateMode.PERCENT, "-20");
        byte[] file = service.export();

        var same = service.importSheet(file, false);
        assertThat(same.errors()).isEmpty();
        assertThat(same.companyCards() + same.customerCards()).isZero();

        var done = service.importSheet(edit(file, s -> s.forEach(r -> {
            String code = r.getCell(0) == null ? "" : r.getCell(0).getStringCellValue();
            if (code.equals("0118")) {
                assertThat(r.getCell(3).getStringCellValue()).isEqualTo("Same as company");
                r.getCell(3).setCellValue("No ODA");
            } else if (code.equals("0008")) {
                r.getCell(3).setCellValue("Same as company");
                r.removeCell(r.getCell(4));
            }
        })), true);
        assertThat(done.saved()).isTrue();
        assertThat(done.customers()).isEqualTo(2);
        assertThat(service.list()).filteredOn(c -> c.customerId() != null).singleElement().satisfies(c -> {
            assertThat(c.customerCode()).isEqualTo("0118");
            assertThat(c.mode()).isEqualTo(OdaRateMode.NONE);
        });
    }

    @Test
    @DisplayName("the template lists the company and every customer without amounts; only filled ones are saved, a half filled one is an error")
    void template() throws Exception {
        save(null, null, OdaRateMode.TABLE, null);
        byte[] file = service.template();
        assertThat(service.importSheet(file, true).errors()).containsExactly("The file has no ODA rates.");

        var done = service.importSheet(edit(file, s -> s.forEach(r -> {
            if (r.getCell(0) != null && r.getCell(0).getStringCellValue().equals("0118")) {
                for (int w = 0; w < TABLE.weights().size(); w++) {
                    r.createCell(6 + w).setCellValue(250);
                }
            }
        })), true);
        assertThat(done.errors()).isEmpty();
        assertThat(done.companyCards()).isZero();
        assertThat(done.customers()).isEqualTo(1);
        assertThat(service.list()).filteredOn(c -> c.customerId() != null).singleElement()
                .satisfies(c -> assertThat(c.customerCode()).isEqualTo("0118"));

        var option = service.importSheet(edit(file, s -> {
            for (var r : s) {
                if (r.getCell(0) != null && r.getCell(0).getStringCellValue().equals("0008")) {
                    r.getCell(3).setCellValue("No ODA");
                    return;
                }
            }
        }), false);
        assertThat(option.errors()).isEmpty();
        assertThat(option.customerCards()).isEqualTo(1);

        var half = service.importSheet(edit(file, s -> s.getRow(1).createCell(6).setCellValue(100)), true);
        assertThat(half.saved()).isFalse();
        assertThat(half.errors()).isNotEmpty();
    }
}
