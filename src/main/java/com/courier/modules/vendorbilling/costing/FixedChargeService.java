package com.courier.modules.vendorbilling.costing;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.vendorbilling.application.RateCardService;
import com.courier.modules.vendorbilling.application.RateCardService.Loaded;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.CostUnitType;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateCardRepository;
import com.courier.modules.vendorbilling.domain.RateFixedCustomer;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Writes the monthly fixed lines for a month that is over (design: phase 6): one per ticked customer, or one per group,
 * on each approved card version in force that month. Safe to run again: a line already written for the month is kept.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FixedChargeService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final RateCardRepository cards;
    private final RateCardService rateCards;
    private final CostLineRepository lines;
    private final BillingPartnerRepository partners;
    private final CustomerRepository customers;

    /** Writes what is missing for {@code month} (one partner, or all when null); returns the lines written. */
    @Transactional
    public List<CostLine> generate(YearMonth month, UUID onlyPartner) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<CostLine> out = new ArrayList<>();
        for (RateCard card : cards.findApprovedBetween(companyId, month.atDay(1), month.atEndOfMonth(), onlyPartner)) {
            Loaded l = rateCards.loaded(card);
            for (RateLine line : l.lines()) {
                if (line.getBasis() != RateBasis.MONTHLY_FIXED) continue;
                List<RateFixedCustomer> ticked = l.fixedByLine().getOrDefault(line.getId(), List.of());
                if (line.getFixedMode() == FixedMode.GROUP) group(companyId, month, l, line, ticked).ifPresent(out::add);
                else for (RateFixedCustomer f : ticked) perCustomer(companyId, month, l, line, f).ifPresent(out::add);
            }
        }
        if (!out.isEmpty()) log.info("Monthly fixed lines for {}: {} written", month, out.size());
        return out;
    }

    private Optional<CostLine> perCustomer(UUID companyId, YearMonth month, Loaded l, RateLine line, RateFixedCustomer f) {
        RateCard c = l.card();
        Optional<FixedCharges.Window> w = FixedCharges.window(month, c.getValidFrom(), c.getValidTo(), f.getCoveredFrom(), f.getCoveredTo());
        if (w.isEmpty()) return Optional.empty();
        if (!f.isProrate() && !FixedCharges.fullMonthHere(month, c.getValidTo(), f.getCoveredTo())) return Optional.empty();
        UUID segment = segment(line.getId(), f.getCustomerId(), month);
        if (lines.findUnit(companyId, line.getLeg(), CostUnitType.CUSTOMER, f.getCustomerId(), segment, 1).isPresent()) return Optional.empty();
        int lrs = (int) lines.countFixedLrs(companyId, line.getId(), f.getCustomerId(), w.get().from(), w.get().to());
        FixedCharges.Charge ch = FixedCharges.perCustomer(month, w.get(), f.getMonthlyAmount(), f.isProrate(), lrs, f.getLrCap(), f.getOverCapRate());
        String name = name(companyId, f.getCustomerId());
        List<String> steps = new ArrayList<>();
        steps.add("%s covered %s to %s (%d of %d days) on card v%d.".formatted(name, w.get().from().format(DAY), w.get().to().format(DAY),
                w.get().days(), month.lengthOfMonth(), c.getCardVersion()));
        steps.addAll(ch.working());
        return Optional.of(write(l, line, CostUnitType.CUSTOMER, f.getCustomerId(), name, segment, w.get().to(), month, ch, steps));
    }

    private Optional<CostLine> group(UUID companyId, YearMonth month, Loaded l, RateLine line, List<RateFixedCustomer> ticked) {
        RateCard c = l.card();
        List<FixedCharges.Window> windows = new ArrayList<>();
        List<String> each = new ArrayList<>();
        int lrs = 0;
        LocalDate lastCovered = null;
        for (RateFixedCustomer f : ticked) {
            Optional<FixedCharges.Window> w = FixedCharges.window(month, c.getValidFrom(), c.getValidTo(), f.getCoveredFrom(), f.getCoveredTo());
            if (w.isEmpty()) continue;
            windows.add(w.get());
            int n = (int) lines.countFixedLrs(companyId, line.getId(), f.getCustomerId(), w.get().from(), w.get().to());
            lrs += n;
            each.add("%s: %d LR(s), covered %s to %s".formatted(name(companyId, f.getCustomerId()), n, w.get().from().format(DAY),
                    w.get().to().format(DAY)));
            LocalDate coverEnd = f.getCoveredTo() == null || f.getCoveredTo().isAfter(month.atEndOfMonth()) ? month.atEndOfMonth() : f.getCoveredTo();
            if (lastCovered == null || coverEnd.isAfter(lastCovered)) lastCovered = coverEnd;
        }
        if (windows.isEmpty()) return Optional.empty();
        boolean prorate = line.getGroupProrate() == null || line.getGroupProrate();
        if (!prorate && !FixedCharges.fullMonthHere(month, c.getValidTo(), lastCovered)) return Optional.empty();
        UUID segment = segment(line.getId(), line.getId(), month);
        if (lines.findUnit(companyId, line.getLeg(), CostUnitType.GROUP, line.getId(), segment, 1).isPresent()) return Optional.empty();
        FixedCharges.Charge ch = FixedCharges.group(month, windows, line.getGroupAmount(), prorate, lrs, line.getGroupLrCap(),
                line.getGroupOverCapRate());
        LocalDate end = windows.stream().map(FixedCharges.Window::to).max(LocalDate::compareTo).orElseThrow();
        List<String> steps = new ArrayList<>();
        steps.add("Group of %d customer(s) on card v%d, covered %d of %d days.".formatted(windows.size(), c.getCardVersion(), ch.days(),
                month.lengthOfMonth()));
        steps.addAll(each);
        steps.addAll(ch.working());
        String ref = "Group of %d customer(s)".formatted(windows.size());
        return Optional.of(write(l, line, CostUnitType.GROUP, line.getId(), ref, segment, end, month, ch, steps));
    }

    private CostLine write(Loaded l, RateLine line, CostUnitType type, UUID unitId, String ref, UUID segment, LocalDate day,
                           YearMonth month, FixedCharges.Charge ch, List<String> steps) {
        RateCard c = l.card();
        BillingPartner p = partners.findWithinCompany(c.getPartnerId(), c.getCompanyId()).orElseThrow();
        CostLine x = new CostLine();
        x.setPartnerId(c.getPartnerId());
        x.setPartnerRole(c.getPartnerRole());
        x.setVendorBranchId(p.getVendorBranchId());
        x.setCoLoaderId(p.getCoLoaderId());
        x.setLeg(line.getLeg());
        x.setSourceType(CostSourceType.MONTHLY_FIXED);
        x.setSourceId(line.getId());
        x.setUnitType(type);
        x.setUnitId(unitId);
        x.setUnitRef(truncate(ref, 60));
        x.setSegmentId(segment);
        x.setAttempt(1);
        x.setEventDate(day);
        x.setStatus(CostLineStatus.PRICED);
        x.setCardId(c.getId());
        x.setCardVersion(c.getCardVersion());
        x.setRateLineId(line.getId());
        x.setLaneLabel("Monthly fixed · " + month.format(MONTH));
        x.setBasis(RateBasis.MONTHLY_FIXED);
        x.setFixedLrs(ch.lrs());
        x.setFixedDays(ch.days());
        x.setFreight(ch.fixed());
        x.setAddonsTotal(ch.overCap());
        BigDecimal taxable = ch.total();
        x.setTaxable(taxable);
        GstType gst = c.getGstType() == null ? GstType.NONE : c.getGstType();
        BigDecimal rate = gst == GstType.NONE || c.getGstRate() == null ? BigDecimal.ZERO : c.getGstRate();
        x.setGstType(gst);
        x.setGstRate(rate);
        x.setGstAmount(taxable.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
        x.setWorking(String.join("\n", steps));
        x.setPricedAt(Instant.now());
        return lines.save(x);
    }

    /** One segment per line, customer (or group) and month: the line's unique key lets each month be written once. */
    static UUID segment(UUID lineId, UUID unitId, YearMonth month) {
        return UUID.nameUUIDFromBytes(("fixed|" + lineId + "|" + unitId + "|" + month).getBytes(StandardCharsets.UTF_8));
    }

    private String name(UUID companyId, UUID customerId) {
        return customers.findByIdWithinCompany(customerId, companyId).map(Customer::displayName).orElse("Customer");
    }

    private static String truncate(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n);
    }
}
