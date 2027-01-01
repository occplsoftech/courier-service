package com.courier.modules.tariff.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataEntity;
import com.courier.modules.master.domain.MasterStatus;
import com.courier.modules.tariff.domain.SlabRateType;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.domain.TariffZoneRepository;
import com.courier.modules.tariff.domain.TariffZoneStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * The Excel files of a business customer's own rate cards ({@link CustomerTariffImportService}):
 * <ul>
 *   <li><b>Template</b>: the Upload Rates layout (Sr, Courier, From zone, To zone, State, City, Mode, Product, Applicable
 *       From, Weight From, Weight To, Rate, Rate Type) with example rows, and a Lists sheet of the company's active zones,
 *       modes (service types), products (package types) and the rate types the upload reads.</li>
 *   <li><b>Export</b>: every lane of the customer's cards in that same layout, so the file can be changed and uploaded
 *       again (the extra columns after Rate Type are ignored by the upload), plus a Rate Cards sheet (code, from zone,
 *       validity, status, GST, rounding, volumetric divisor, lanes) and a Charges sheet (fuel, docket… per card).</li>
 * </ul>
 * Reading only; a company user who may see rate cards may download them.
 */
@Service
@RequiredArgsConstructor
public class CustomerTariffWorkbookService {

    /** The upload's own columns, in its order; the upload finds them by name. */
    static final List<String> UPLOAD_COLUMNS = List.of("Sr", "Courier", "From Zone", "To Zone", "State", "District", "City", "Mode",
            "Product", "Applicable From", "Weight From", "Weight To", "Rate", "Rate Type");
    /** Export only: after Rate Type, so the upload ignores them. */
    static final List<String> EXPORT_DETAIL_COLUMNS = List.of("Step (kg)", "Customer", "Customer Code", "Rate Card",
            "Card Status", "Valid To", "To Zone Name");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final int MAX_CARDS = 500;

    private final TariffRateCardRepository cards;
    private final TariffRateSlabRepository slabs;
    private final TariffChargeRuleRepository charges;
    private final TariffZoneRepository zones;
    private final ServiceTypeService serviceTypeService;
    private final PackageTypeService packageTypeService;
    private final CustomerPortalLookup customers;

    /** States, districts and cities; optional so hand-built instances (tests) that price zones only still work. */
    private PlaceNamePort placeNames;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPlaceNames(PlaceNamePort placeNames) {
        this.placeNames = placeNames;
    }

    /** The blank upload sheet with example rows and the lists of what it may name. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public byte[] template() {
        UUID companyId = requireCompany();
        List<TariffZone> active = zones.search(companyId, null, TariffZoneStatus.ACTIVE, null);
        List<MasterDataEntity> modes = masters(serviceTypeService.search(activeOnly(), PageRequest.of(0, 500)).getContent());
        List<MasterDataEntity> products = masters(packageTypeService.search(activeOnly(), PageRequest.of(0, 500)).getContent());
        String from = active.stream().filter(z -> z.getZoneUsage().coversFrom()).map(TariffZone::getCode).findFirst().orElse("EX PUNE");
        List<String> to = active.stream().filter(z -> z.getZoneUsage().coversTo()).map(TariffZone::getCode).limit(2).toList();
        String to1 = to.isEmpty() ? "LOCAL" : to.get(0);
        String to2 = to.size() > 1 ? to.get(1) : to1;
        String mode = modes.isEmpty() ? "SURFACE" : modes.get(0).getName();
        String product = products.isEmpty() ? "NON DOCUMENT" : products.get(0).getName();
        String today = LocalDate.now().format(DATE);

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet rates = wb.createSheet("Rates");
            header(rates, st, UPLOAD_COLUMNS);
            Object[][] examples = {
                    {1, "", from, to1, "", "", "", mode, product, today, 0.001, 0.5, 40, "Fixed"},
                    {2, "", from, to1, "", "", "", mode, product, today, 0.501, 1, 60, "Fixed"},
                    {3, "", from, to1, "", "", "", mode, product, today, 1.001, 999, 30, "Addition 500GM"},
                    {4, "", from, to2, "", "", "", mode, product, today, 0.001, 1, 80, "Fixed"},
                    {5, "", from, to2, "", "", "", mode, product, today, 1.001, 999, 50, "Per Kg"}};
            int r = 1;
            for (Object[] e : examples) {
                write(rates.createRow(r++), st, e);
            }
            widths(rates, UPLOAD_COLUMNS.size());

            Sheet help = wb.createSheet("How to fill");
            String[][] notes = {
                    {"Column", "What to write"},
                    {"From Zone", "The zone the customer books from (see Lists). One card per from zone."},
                    {"To Zone", "A to zone code or name (see Lists)."},
                    {"State / District / City", "Blank = the rate for the whole to zone. State only = the rate for that whole state. State and District = the "
                            + "rate for that whole district. State and City = the rate for that city only. A delivery takes the city's rate first, then the district's, the state's, then the to zone's. "
                            + "A city name found in two districts: write its District too, or SHIRUR (PUNE). A state named like the to "
                            + "zone is that zone's rate; write MAHARASHTRA (STATE) for the whole state."},
                    {"Mode", "A service type code or name (see Lists), e.g. SURFACE, BY AIR."},
                    {"Product", "A package type code or name (see Lists), e.g. DOCUMENT, NON DOCUMENT."},
                    {"Applicable From", "dd-MM-yyyy. The first upload's card starts on this date."},
                    {"Weight From / To", "Weight band in kg, not touching the next one: 0.001-0.5, 0.501-1, 1.001-999. The first band of a lane must be Fixed."},
                    {"Rate", "Rupees."},
                    {"Rate Type", "Fixed = the band's price; Per Kg = per extra kg; Addition 500GM = per extra 500 g "
                            + "(or 1 kg if chosen on upload); Per Box = rate × boxes."},
                    {"Sr, Courier", "Optional, not read."}};
            for (int i = 0; i < notes.length; i++) {
                Row row = help.createRow(i);
                for (int c = 0; c < notes[i].length; c++) {
                    Cell cell = row.createCell(c);
                    cell.setCellValue(notes[i][c]);
                    if (i == 0) {
                        cell.setCellStyle(st.head);
                    }
                }
            }
            help.setColumnWidth(0, 22 * 256);
            help.setColumnWidth(1, 100 * 256);

            Sheet lists = wb.createSheet("Lists");
            header(lists, st, List.of("From Zones", "To Zones", "To Zone Names", "Modes", "Products", "Rate Types"));
            List<List<String>> cols = List.of(
                    active.stream().filter(z -> z.getZoneUsage().coversFrom()).map(TariffZone::getCode).toList(),
                    active.stream().filter(z -> z.getZoneUsage().coversTo()).map(TariffZone::getCode).toList(),
                    active.stream().filter(z -> z.getZoneUsage().coversTo()).map(TariffZone::getName).toList(),
                    modes.stream().map(MasterDataEntity::getName).toList(),
                    products.stream().map(MasterDataEntity::getName).toList(),
                    List.of("Fixed", "Per Kg", "Addition 500GM", "Per Box"));
            int longest = cols.stream().mapToInt(List::size).max().orElse(0);
            for (int i = 0; i < longest; i++) {
                Row row = lists.createRow(i + 1);
                for (int c = 0; c < cols.size(); c++) {
                    if (i < cols.get(c).size()) {
                        row.createCell(c).setCellValue(cols.get(c).get(i));
                    }
                }
            }
            widths(lists, cols.size());
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The template could not be written", e);
        }
    }

    /** Every lane of the customer's cards (or of every customer's, when null), with the cards and their charges. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public byte[] export(UUID customerId) {
        UUID companyId = requireCompany();
        List<TariffRateCard> list = new ArrayList<>(customerId != null
                ? cards.findByCustomer(companyId, customerId, null, null)
                : cards.findAllCustomerCards(companyId));
        if (list.isEmpty()) {
            throw new BusinessRuleException(customerId != null
                    ? "This customer has no rate card yet. Upload their rate sheet first."
                    : "No business customer has a rate card yet.");
        }
        if (list.size() > MAX_CARDS) {
            throw new BusinessRuleException("Too many rate cards to export at once (%d). Pick a customer.".formatted(list.size()));
        }
        Map<UUID, Customer> customerById = new HashMap<>();
        Function<UUID, Customer> customer = id -> customerById.computeIfAbsent(id,
                k -> customers.findActiveBusinessCustomer(companyId, k).orElse(null));
        list.sort(Comparator.comparing((TariffRateCard c) -> nameOf(customer.apply(c.getCustomerId())), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(TariffRateCard::getCode));

        Map<UUID, TariffZone> zoneById = new HashMap<>();
        Function<UUID, TariffZone> zone = id -> id == null ? null
                : zoneById.computeIfAbsent(id, k -> zones.findByIdWithinCompany(k, companyId).orElse(null));
        Map<UUID, MasterDataEntity> modes = byId(serviceTypeService.search(anyStatus(), PageRequest.of(0, 1000)).getContent());
        Map<UUID, MasterDataEntity> products = byId(packageTypeService.search(anyStatus(), PageRequest.of(0, 1000)).getContent());

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet rates = wb.createSheet("Rates");
            List<String> rateCols = new ArrayList<>(UPLOAD_COLUMNS);
            rateCols.addAll(EXPORT_DETAIL_COLUMNS);
            header(rates, st, rateCols);
            Sheet cardSheet = wb.createSheet("Rate Cards");
            List<String> cardCols = List.of("Customer", "Customer Code", "Rate Card", "Name", "From Zone", "Valid From",
                    "Valid To", "Status", "GST %", "Rounding", "Volumetric Divisor", "Lanes", "Weight Bands", "Charges");
            header(cardSheet, st, cardCols);
            Sheet chargeSheet = wb.createSheet("Charges");
            List<String> chargeCols = List.of("Customer", "Rate Card", "Charge Code", "Charge", "Calculation", "Value",
                    "Minimum", "Maximum", "To Zone", "Mode", "Product", "Applies", "Taxable", "Status");
            header(chargeSheet, st, chargeCols);

            int sr = 0;
            int rateRow = 1;
            int cardRow = 1;
            int chargeRow = 1;
            for (TariffRateCard card : list) {
                Customer cust = customer.apply(card.getCustomerId());
                String custName = nameOf(cust);
                String custCode = cust == null ? null : cust.getCustomerCode();
                TariffZone fromZone = zone.apply(card.getFromZoneId());
                String fromCode = fromZone == null ? null : fromZone.getCode();
                List<TariffRateSlab> lanes = new ArrayList<>(slabs.findByCard(companyId, card.getId()));
                Map<UUID, String> states = placeNames == null ? Map.of() : placeNames.stateNames(placeIds(lanes, TariffRateSlab::getToStateId));
                Map<UUID, String> districts = placeNames == null ? Map.of() : placeNames.districtNames(placeIds(lanes, TariffRateSlab::getToDistrictId));
                Map<UUID, String> cities = cityNames(lanes);
                lanes.sort(Comparator.comparing((TariffRateSlab s) -> codeOf(zone.apply(s.getToZoneId())))
                        .thenComparing(s -> s.getToStateId() == null ? "" : states.getOrDefault(s.getToStateId(), ""))
                        .thenComparing(s -> s.getToDistrictId() == null ? "" : districts.getOrDefault(s.getToDistrictId(), ""))
                        .thenComparing(s -> s.getToCityId() == null ? "" : cities.getOrDefault(s.getToCityId(), ""))
                        .thenComparing(s -> nameOrEmpty(modes.get(s.getServiceTypeId())))
                        .thenComparing(s -> nameOrEmpty(products.get(s.getPackageTypeId())))
                        .thenComparing(TariffRateSlab::getWeightFromKg));
                for (TariffRateSlab s : lanes) {
                    TariffZone to = zone.apply(s.getToZoneId());
                    write(rates.createRow(rateRow++), st, new Object[] {++sr, "", fromCode, to == null ? null : to.getCode(),
                            s.getToStateId() == null ? "" : stateText(states.get(s.getToStateId()), s, to),
                            s.getToDistrictId() == null ? "" : districts.get(s.getToDistrictId()),
                            s.getToCityId() == null ? "" : cities.get(s.getToCityId()), nameOrEmpty(modes.get(s.getServiceTypeId())), nameOrEmpty(products.get(s.getPackageTypeId())),
                            date(card.getEffectiveFrom()), s.getWeightFromKg(), s.getWeightToKg(), s.getRate(),
                            rateTypeText(s.getRateType(), s.getStepKg()), s.getStepKg(), custName, custCode, card.getCode(),
                            text(card.getStatus()), date(card.getEffectiveTo()), to == null ? null : to.getName()});
                }
                List<TariffChargeRule> rules = charges.findByCard(companyId, card.getId());
                long laneCount = lanes.stream().map(TariffRateCardServiceImpl::laneKey).distinct().count();
                write(cardSheet.createRow(cardRow++), st, new Object[] {custName, custCode, card.getCode(), card.getName(),
                        fromCode, date(card.getEffectiveFrom()), date(card.getEffectiveTo()), text(card.getStatus()),
                        card.getGstPercent(), text(card.getTotalRounding()), card.getVolumetricDivisor(), laneCount,
                        lanes.size(), rules.size()});
                for (TariffChargeRule c : rules) {
                    TariffZone to = zone.apply(c.getToZoneId());
                    write(chargeSheet.createRow(chargeRow++), st, new Object[] {custName, card.getCode(), c.getChargeCode(),
                            c.getChargeName(), text(c.getCalcMethod()), c.getChargeValue(), c.getMinAmount(), c.getMaxAmount(),
                            to == null ? "All" : to.getCode(),
                            c.getServiceTypeId() == null ? "All" : nameOrEmpty(modes.get(c.getServiceTypeId())),
                            c.getPackageTypeId() == null ? "All" : nameOrEmpty(products.get(c.getPackageTypeId())),
                            text(c.getAppliesWhen()), c.isTaxable() ? "Yes" : "No", text(c.getStatus())});
                }
            }
            widths(rates, rateCols.size());
            widths(cardSheet, cardCols.size());
            widths(chargeSheet, chargeCols.size());
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The rates could not be written", e);
        }
    }

    /** A whole state named like its to zone is written "Maharashtra (State)", so the upload does not take it for the zone. */
    private static String stateText(String state, TariffRateSlab s, TariffZone to) {
        if (state == null) {
            return "";
        }
        return s.isStateRate() && to != null && TariffRateImportService.key(state).equals(TariffRateImportService.key(to.getCode()))
                ? state + TariffRateImportService.WHOLE_STATE : state;
    }

    /** Each city as the upload finds it again: with its district. */
    private Map<UUID, String> cityNames(List<TariffRateSlab> lanes) {
        Map<UUID, String> names = new HashMap<>();
        for (UUID id : placeIds(lanes, TariffRateSlab::getToCityId)) {
            placeNames.city(id).ifPresent(c -> names.put(id, c.sheetName()));
        }
        return names;
    }

    private static java.util.Set<UUID> placeIds(List<TariffRateSlab> lanes, Function<TariffRateSlab, UUID> id) {
        return lanes.stream().map(id).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
    }

    /** The upload's words for a band: Fixed, Per Box, "Addition 500GM" (a 0.5 kg step) or Per Kg. */
    static String rateTypeText(SlabRateType type, BigDecimal stepKg) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case FIXED -> "Fixed";
            case PER_BOX -> "Per Box";
            case PER_EXTRA_KG -> stepKg != null && stepKg.compareTo(CustomerTariffImportService.HALF_KG) == 0 ? "Addition 500GM" : "Per Kg";
        };
    }

    /** "Shree Traders" for a customer, else blank. */
    private static String nameOf(Customer c) {
        return c == null ? "" : c.displayName();
    }

    private static String nameOrEmpty(MasterDataEntity e) {
        return e == null ? "" : e.getName();
    }

    private static String codeOf(TariffZone z) {
        return z == null ? "" : z.getCode();
    }

    private static String date(LocalDate d) {
        return d == null ? null : d.format(DATE);
    }

    /** ACTIVE → Active, NEAREST_RUPEE → Nearest rupee. */
    static String text(Enum<?> e) {
        if (e == null) {
            return null;
        }
        String s = e.name().replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @SuppressWarnings("unchecked")
    private static List<MasterDataEntity> masters(List<? extends MasterDataEntity> rows) {
        return (List<MasterDataEntity>) rows;
    }

    private static Map<UUID, MasterDataEntity> byId(List<? extends MasterDataEntity> rows) {
        Map<UUID, MasterDataEntity> map = new HashMap<>();
        rows.forEach(e -> map.put(e.getId(), e));
        return map;
    }

    private static MasterDataCriteria activeOnly() {
        return MasterDataCriteria.of(null, java.util.Set.of(MasterStatus.ACTIVE), null);
    }

    private static MasterDataCriteria anyStatus() {
        return MasterDataCriteria.of(null, EnumSet.allOf(MasterStatus.class), null);
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }

    // ------------------------------------------------------------------ cells

    private static final class Styles {
        final CellStyle head;
        final CellStyle number;

        Styles(XSSFWorkbook wb) {
            head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            number = wb.createCellStyle();
            number.setDataFormat(wb.createDataFormat().getFormat("0.###"));
        }
    }

    private static void header(Sheet sheet, Styles st, List<String> names) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < names.size(); i++) {
            Cell c = row.createCell(i);
            c.setCellValue(names.get(i));
            c.setCellStyle(st.head);
        }
        sheet.createFreezePane(0, 1);
    }

    private static void write(Row row, Styles st, Object[] values) {
        for (int i = 0; i < values.length; i++) {
            Object v = values[i];
            if (v == null) {
                continue;
            }
            Cell c = row.createCell(i);
            if (v instanceof BigDecimal b) {
                c.setCellValue(b.doubleValue());
                c.setCellStyle(st.number);
            } else if (v instanceof Number n) {
                c.setCellValue(n.doubleValue());
                c.setCellStyle(st.number);
            } else {
                c.setCellValue(v.toString());
            }
        }
    }

    private static void widths(Sheet sheet, int columns) {
        for (int i = 0; i < columns; i++) {
            sheet.setColumnWidth(i, 18 * 256);
        }
    }
}
