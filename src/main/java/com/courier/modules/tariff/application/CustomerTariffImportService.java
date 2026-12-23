package com.courier.modules.tariff.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customerpricing.application.CustomerRateSourceService;
import com.courier.modules.tariff.application.TariffRateCardService.ChargeInput;
import com.courier.modules.tariff.application.TariffRateImportService.Issue;
import com.courier.modules.tariff.application.TariffRateImportService.LanePreview;
import com.courier.modules.tariff.application.TariffRateImportService.Options;
import com.courier.modules.tariff.application.TariffRateImportService.Plan;
import com.courier.modules.tariff.application.TariffRateImportService.Result;
import com.courier.modules.tariff.application.TariffRateImportService.SheetRow;
import com.courier.modules.tariff.domain.TariffChargeRule;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.domain.TariffZoneRepository;
import com.courier.modules.tariff.domain.TariffZoneStatus;
import com.courier.modules.tariff.domain.TotalRounding;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A business customer's own zone-tariff rate card, uploaded from their row in the old software's rate sheet layout
 * (Sr, Courier, From zone, To zone, State, City, Mode, Product, Applicable From, Weight From, Weight To, Rate, Rate Type).
 *
 * <ul>
 *   <li>The from zone is the one chosen, else the sheet's (the from zone most of its rows name).</li>
 *   <li>The customer has one card per from zone. The first upload creates it ({@code CUST-…}, effective from the sheet's
 *       Applicable From, else today), copying GST, rounding, volumetric divisor and the charge rules (fuel, docket…) of the
 *       company's active card for that from zone, so the customer keeps paying the same extras. Later uploads replace the
 *       lanes in the file and keep the others.</li>
 *   <li>"Addition 500GM" adds its rate per extra 0.5 kg or per extra 1 kg, as chosen; "Per Kg" per extra kg; "Per Box"
 *       is rate × boxes.</li>
 *   <li>Strict: a lane whose Fixed / Per Kg look swapped is refused, row by row, so the sheet is fixed first.</li>
 *   <li>Import is all or nothing. It activates the card and switches the customer to business rates.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerTariffImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final List<DateTimeFormatter> DATES = List.of(
            DateTimeFormatter.ofPattern("dd-MM-yyyy"), DateTimeFormatter.ofPattern("d-M-yyyy"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy"), DateTimeFormatter.ofPattern("d/M/yyyy"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd"));
    static final BigDecimal HALF_KG = new BigDecimal("0.5");

    private final TariffRateImportService importer;
    private final TariffRateCardService rateCardService;
    private final TariffRateCardRepository cards;
    private final TariffChargeRuleRepository charges;
    private final TariffRateSlabRepository slabs;
    private final TariffZoneRepository zones;
    private final CustomerPortalLookup customers;
    private final CustomerRateSourceService rateSource;
    private final AuditService auditService;

    /** The upload's choices. {@code fromZoneId} null: the sheet's; {@code additionStepKg} 0.5 or 1 (null = 0.5). */
    public record UploadOptions(UUID fromZoneId, BigDecimal additionStepKg) {
    }

    /**
     * What the upload does or did. {@code rateCardId} null on a preview before the first upload; {@code newCard}: the
     * import creates (created) the card; {@code chargesFrom}: the company card whose charges a new card copies.
     */
    public record UploadResult(UUID customerId, String customerName, UUID rateCardId, boolean newCard, UUID fromZoneId,
                               BigDecimal additionStepKg, String chargesFrom, Result sheet, List<CardUpload> cards) {
    }

    /**
     * One from zone of the upload: the customer's card for it ({@code rateCardId} null on a preview before it exists),
     * whether the upload creates it, the company card whose charges it copies, and how many lanes the file puts on it.
     */
    public record CardUpload(UUID fromZoneId, String fromZoneCode, UUID rateCardId, String rateCardCode, boolean newCard,
                             String chargesFrom, int lanes) {
    }

    /** One of the customer's cards, for their row and the upload screen. */
    public record CustomerCard(UUID id, String code, String name, UUID fromZoneId, String fromZoneCode, LocalDate effectiveFrom,
                               LocalDate effectiveTo, TariffStatus status, long laneCount) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<CustomerCard> cardsOf(UUID customerId) {
        UUID companyId = requireCompany();
        Map<UUID, String> zoneCodes = new HashMap<>();
        return cards.findByCustomer(companyId, customerId, null, null).stream().map(c -> new CustomerCard(c.getId(), c.getCode(),
                c.getName(), c.getFromZoneId(), zoneCodes.computeIfAbsent(c.getFromZoneId(),
                id -> zones.findByIdWithinCompany(id, companyId).map(TariffZone::getCode).orElse(null)),
                c.getEffectiveFrom(), c.getEffectiveTo(), c.getStatus(), slabs.findByCard(companyId, c.getId()).stream()
                        .map(TariffRateCardServiceImpl::laneKey).distinct().count()))
                .toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize(WRITE)
    public UploadResult preview(UUID customerId, UploadOptions options, MultipartFile file) {
        return prepare(customerId, options, file).result(false);
    }

    @Transactional
    @PreAuthorize(WRITE)
    public UploadResult importFile(UUID customerId, UploadOptions options, MultipartFile file) {
        Prepared p = prepare(customerId, options, file);
        int errors = p.issues.size() + p.parts.stream().mapToInt(x -> x.plan.errors.size()).sum();
        if (errors > 0) {
            throw new BusinessRuleException("The sheet has %d problem(s); nothing was imported. Check it to see them, fix the sheet, then upload it again."
                    .formatted(errors));
        }
        if (p.parts.stream().allMatch(x -> x.plan.lanes.isEmpty())) {
            throw new BusinessRuleException("No rates from zone %s were found in the sheet.".formatted(p.fromCodes()));
        }
        for (Part part : p.parts) {
            if (part.plan.lanes.isEmpty()) {
                continue;
            }
            if (part.newCard) {
                TariffRateCard saved = cards.save(part.card);
                part.card = saved;
                part.plan.card = saved;
                if (part.chargesFrom != null) {
                    copyCharges(p.companyId, part.chargesFrom, saved.getId());
                }
                log.info("Rate card {} created for business customer {} by upload", saved.getCode(), customerId);
                auditService.record(AuditAction.TARIFF_RATE_CARD_CREATED, "TariffRateCard", saved.getId(),
                        Map.of("code", saved.getCode(), "customerId", customerId.toString()));
            }
            importer.save(part.plan, file.getOriginalFilename());
            if (!part.card.isActive()) {
                rateCardService.activate(part.card.getId());
            }
        }
        rateSource.set(customerId, true);
        return p.result(true);
    }

    // ------------------------------------------------------------------ helpers

    /** One from zone of the upload and the customer's card for it. */
    private static final class Part {
        TariffZone fromZone;
        TariffRateCard card;
        boolean newCard;
        TariffRateCard chargesFrom;
        Plan plan;

        CardUpload view(boolean imported) {
            boolean exists = !newCard || imported && !plan.lanes.isEmpty();
            return new CardUpload(fromZone.getId(), fromZone.getCode(), exists ? card.getId() : null, card.getCode(), newCard,
                    chargesFrom == null ? null : chargesFrom.getCode(), plan.lanes.size());
        }
    }

    private final class Prepared {
        UUID companyId;
        Customer customer;
        BigDecimal step;
        int rowsRead;
        /** Sheet-level problems (a From zone no zone matches), before any card. */
        final List<Issue> issues = new ArrayList<>();
        final List<Issue> notes = new ArrayList<>();
        int skipped;
        final List<Part> parts = new ArrayList<>();

        String fromCodes() {
            return parts.stream().map(x -> x.fromZone.getCode()).collect(Collectors.joining(", "));
        }

        UploadResult result(boolean imported) {
            boolean many = parts.size() > 1;
            List<LanePreview> lanes = new ArrayList<>();
            List<Issue> errors = new ArrayList<>(issues);
            List<Issue> warnings = new ArrayList<>(notes);
            int duplicates = 0;
            for (Part x : parts) {
                Result r = x.plan.result(imported);
                lanes.addAll(r.lanes());
                duplicates += r.duplicateRows();
                String tag = many ? "From " + x.fromZone.getCode() + ": " : "";
                r.errors().forEach(i -> errors.add(i.row() == null ? new Issue(null, tag + i.message()) : i));
                r.warnings().forEach(i -> warnings.add(new Issue(i.row(), tag + i.message())));
            }
            Part first = parts.get(0);
            String codes = parts.stream().map(x -> x.card.getCode()).collect(Collectors.joining(", "));
            Result sheet = new Result(codes, fromCodes(), rowsRead, duplicates, skipped, lanes, errors, warnings, imported);
            List<CardUpload> views = parts.stream().map(x -> x.view(imported)).toList();
            String charges = parts.stream().map(x -> x.chargesFrom).filter(java.util.Objects::nonNull)
                    .map(TariffRateCard::getCode).distinct().collect(Collectors.joining(", "));
            return new UploadResult(customer.getId(), customer.displayName(), views.get(0).rateCardId(),
                    parts.stream().anyMatch(x -> x.newCard), first.fromZone.getId(), step, charges.isEmpty() ? null : charges,
                    sheet, views);
        }
    }

    private Prepared prepare(UUID customerId, UploadOptions options, MultipartFile file) {
        Prepared p = new Prepared();
        p.companyId = requireCompany();
        p.customer = customers.findActiveBusinessCustomer(p.companyId, customerId)
                .orElseThrow(() -> new BusinessRuleException("Rates can be uploaded only for an active business customer."));
        p.step = options == null || options.additionStepKg() == null ? HALF_KG : options.additionStepKg();
        if (p.step.compareTo(HALF_KG) != 0 && p.step.compareTo(BigDecimal.ONE) != 0) {
            throw new BusinessRuleException("\"Addition 500GM\" adds per 0.5 kg or per 1 kg.");
        }
        List<SheetRow> rows = importer.read(file);
        p.rowsRead = rows.size();
        UUID chosen = options == null ? null : options.fromZoneId();
        if (chosen != null) {
            // One card: the rows for other from zones are skipped (the importer says how many).
            p.parts.add(part(p, chosen(p.companyId, chosen), rows));
            p.skipped = p.parts.get(0).plan.skipped;
            return p;
        }
        Map<String, TariffZone> fromZones = new HashMap<>();
        zones.search(p.companyId, null, TariffZoneStatus.ACTIVE, null).stream()
                .filter(z -> z.getZoneUsage().coversFrom())
                .forEach(z -> { fromZones.putIfAbsent(TariffRateImportService.key(z.getCode()), z);
                    fromZones.putIfAbsent(TariffRateImportService.key(z.getName()), z); });
        Map<UUID, TariffZone> zoneOf = new LinkedHashMap<>();
        Map<UUID, List<SheetRow>> rowsOf = new LinkedHashMap<>();
        Map<String, List<Integer>> unknown = new LinkedHashMap<>();
        int blank = 0;
        for (SheetRow r : rows) {
            String key = TariffRateImportService.key(r.fromZone());
            if (key.isEmpty()) {
                blank++;
                continue;
            }
            TariffZone z = TariffRateImportService.zone(fromZones, key);
            if (z == null) {
                unknown.computeIfAbsent(r.fromZone().trim(), k -> new ArrayList<>()).add(r.row());
                continue;
            }
            zoneOf.putIfAbsent(z.getId(), z);
            rowsOf.computeIfAbsent(z.getId(), k -> new ArrayList<>()).add(r);
        }
        if (zoneOf.isEmpty() && unknown.isEmpty()) {
            throw new BusinessRuleException("The sheet names no From zone. Choose the from zone.");
        }
        unknown.forEach((name, at) -> p.issues.add(new Issue(at.get(0), (at.size() == 1
                ? "No active from zone matches \"%s\". Create it (Zone Tariff → Zones, used as From) or choose the from zone."
                : "No active from zone matches \"%s\" (" + at.size() + " rows). Create it (Zone Tariff → Zones, used as From) or choose the from zone.")
                .formatted(name))));
        if (blank > 0) {
            p.skipped = blank;
            p.notes.add(new Issue(null, blank + " row(s) with no From zone were skipped."));
        }
        if (zoneOf.isEmpty()) {
            throw new BusinessRuleException(p.issues.get(0).message());
        }
        zoneOf.forEach((id, z) -> p.parts.add(part(p, z, rowsOf.get(id))));
        return p;
    }

    /** The customer's card from {@code fromZone} (a new, unsaved one when they have none) and the rows planned onto it. */
    private Part part(Prepared p, TariffZone fromZone, List<SheetRow> rows) {
        Part part = new Part();
        part.fromZone = fromZone;
        Optional<TariffRateCard> existing = cards.findByCustomer(p.companyId, p.customer.getId(), fromZone.getId(), null).stream()
                .max(Comparator.comparing((TariffRateCard c) -> c.isActive()).thenComparing(TariffRateCard::getEffectiveFrom));
        if (existing.isPresent()) {
            part.card = existing.get();
        } else {
            part.newCard = true;
            LocalDate start = rows.stream().map(SheetRow::applicableFrom).map(CustomerTariffImportService::date)
                    .filter(java.util.Objects::nonNull).findFirst().orElse(LocalDate.now(INDIA));
            part.chargesFrom = chargesFrom(p.companyId, fromZone);
            part.card = TariffRateCard.builder()
                    .customerId(p.customer.getId())
                    .code(newCode(cards, p.companyId, p.customer, fromZone,
                            p.parts.stream().map(x -> x.card.getCode()).collect(Collectors.toSet())))
                    .name(truncate(p.customer.displayName() + " rates", 100))
                    .fromZoneId(fromZone.getId())
                    .effectiveFrom(start)
                    .gstPercent(part.chargesFrom == null ? new BigDecimal("18.00") : part.chargesFrom.getGstPercent())
                    .volumetricDivisor(part.chargesFrom == null ? null : part.chargesFrom.getVolumetricDivisor())
                    .totalRounding(part.chargesFrom == null ? TotalRounding.NEAREST_RUPEE : part.chargesFrom.getTotalRounding())
                    .description("Business customer's own rates, uploaded from Excel")
                    .status(TariffStatus.INACTIVE)
                    .build();
            part.card.applyInvariants();
        }
        part.plan = importer.plan(part.card, p.companyId, new Options(p.step, true), rows);
        return part;
    }

    /**
     * The company card a new customer card copies GST, rounding and charges from: the company's active card from the same
     * zone, else (a from zone the company itself never books from, e.g. CENTRAL for a reverse pickup) its other active cards.
     */
    private TariffRateCard chargesFrom(UUID companyId, TariffZone fromZone) {
        LocalDate today = LocalDate.now(INDIA);
        Optional<TariffRateCard> same = cards.findByFromZone(companyId, fromZone.getId(), TariffStatus.ACTIVE).stream()
                .filter(c -> c.covers(today))
                .max(Comparator.comparing(TariffRateCard::getEffectiveFrom));
        if (same.isPresent()) {
            return same.get();
        }
        return cards.search(companyId, null, TariffStatus.ACTIVE, null).stream()
                .filter(c -> c.covers(today))
                .max(Comparator.comparing(TariffRateCard::getEffectiveFrom)).orElse(null);
    }

    /** The chosen from zone. */
    private TariffZone chosen(UUID companyId, UUID chosen) {
        TariffZone z = zones.findByIdWithinCompany(chosen, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("TariffZone", chosen));
        if (!z.getZoneUsage().coversFrom()) {
            throw new BusinessRuleException("Zone " + z.getCode() + " is a to zone only; choose a from zone.");
        }
        return z;
    }

    /** CUST-&lt;customer code&gt;-&lt;from zone&gt;, at most 30 characters, made unique with a number. */
    static String newCode(TariffRateCardRepository cards, UUID companyId, Customer customer, TariffZone from, Set<String> taken) {
        String who = clean(customer.getCustomerCode() != null ? customer.getCustomerCode() : customer.displayName());
        String base = truncate("CUST-" + truncate(who, 16) + "-" + truncate(clean(from.getCode()), 8), 27);
        String code = base;
        for (int n = 2; taken.contains(code) || cards.existsByCode(companyId, code, null); n++) {
            code = base + "-" + n;
        }
        return code;
    }

    private void copyCharges(UUID companyId, TariffRateCard from, UUID toCardId) {
        for (TariffChargeRule r : charges.findByCard(companyId, from.getId())) {
            rateCardService.addCharge(toCardId, new ChargeInput(r.getChargeCode(), r.getChargeName(), r.getToZoneId(),
                    r.getServiceTypeId(), r.getPackageTypeId(), r.getAppliesWhen(), r.getCalcMethod(), r.getChargeValue(),
                    r.getMinAmount(), r.getMaxAmount(), r.isTaxable(), r.getDisplayOrder(), r.getStatus()));
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max).replaceAll("-+$", "");
    }

    private static LocalDate date(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(text.trim(), f);
            } catch (RuntimeException ignored) {
                // next format
            }
        }
        return null;
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Rate cards belong to a company."));
    }
}
