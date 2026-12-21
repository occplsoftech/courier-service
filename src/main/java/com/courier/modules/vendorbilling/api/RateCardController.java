package com.courier.modules.vendorbilling.api;

import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.vendorbilling.application.LaneDirectory;
import com.courier.modules.vendorbilling.application.LaneDirectory.PlaceRef;
import com.courier.modules.vendorbilling.application.PdpRateCopyService;
import com.courier.modules.vendorbilling.application.RateCardCommand;
import com.courier.modules.vendorbilling.application.RateCardService;
import com.courier.modules.vendorbilling.application.RateCardService.Loaded;
import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.RateCard;
import com.courier.modules.vendorbilling.domain.RateCardStatus;
import com.courier.modules.vendorbilling.domain.RateLine;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Partner rate cards: versioned, approved before use, with a simulator. Company admin; approvers read the card. */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Rate Cards", description = "Vendor and co-loader rate cards: lanes, slabs, add-ons, to-pay shares")
public class RateCardController {

    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final RateCardService service;
    private final PdpRateCopyService pdpCopy;
    private final LaneDirectory lanes;

    public record CardSummary(UUID id, UUID partnerId, String partnerName, PartnerRole partnerRole, int cardVersion,
                              LocalDate validFrom, LocalDate validTo, RateCardStatus status, String source,
                              BillingUnit billingUnit, GstType gstType, BigDecimal gstRate, UUID approvalId,
                              Instant updatedAt, List<Leg> legs) {
    }

    public record SlabView(BigDecimal fromKg, BigDecimal toKg, BigDecimal rate) {
    }

    public record LineView(UUID id, Leg leg, String destPincodes, UUID originCityId, String originCityName,
                           UUID destCityId, String destCityName, UUID destDistrictId, String destDistrictName,
                           String destZone, String laneLabel, RateBasis basis, BigDecimal rate, BigDecimal boxRate,
                           BigDecimal minKg, BigDecimal minCharge, BigDecimal excessRate, BigDecimal baseAmount,
                           BigDecimal baseKg, BigDecimal extraKgStep, BigDecimal pct, RateBasis fallbackBasis,
                           BigDecimal fallbackRate, List<SlabView> slabs, FixedMode fixedMode, BigDecimal groupAmount,
                           Boolean groupProrate, Integer groupLrCap, BigDecimal groupOverCapRate, List<FixedCustomerView> customers) {
    }

    /** A business customer ticked on a monthly fixed line. */
    public record FixedCustomerView(UUID customerId, String customerName, BigDecimal monthlyAmount, LocalDate coveredFrom,
                                    LocalDate coveredTo, boolean prorate, Integer lrCap, BigDecimal overCapRate) {
    }

    public record AddonView(Leg leg, AddonCode code, AddonCalc calc, BigDecimal value, BigDecimal minValue) {
    }

    public record ShareView(CollectionComponent component, BigDecimal vendorSharePct) {
    }

    public record CardView(CardSummary card, WeightType weightType, BigDecimal volumetricDivisor, BigDecimal cftFactor,
                           CompareLevel compareLevel, BigDecimal roundingStep, String notes, UUID previousCardId,
                           Instant submittedAt, Instant approvedAt, boolean canEdit, List<LineView> lines,
                           List<AddonView> addons, List<ShareView> shares) {
    }

    @GetMapping("/api/v1/rate-cards")
    @PreAuthorize(ADMIN)
    public ApiResponse<List<CardSummary>> list() {
        List<RateCard> all = service.list();
        Map<UUID, String> names = service.partnerNames(all.stream().map(RateCard::getPartnerId).toList());
        Map<UUID, List<Leg>> legs = service.legsByCard(all.stream().map(RateCard::getId).toList());
        return ApiResponse.success(all.stream()
                .sorted(Comparator.comparing((RateCard c) -> names.getOrDefault(c.getPartnerId(), ""), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(RateCard::getPartnerRole).thenComparing(RateCard::getCardVersion, Comparator.reverseOrder()))
                .map(c -> summary(c, names, legs.getOrDefault(c.getId(), List.of()))).toList());
    }

    @GetMapping("/api/v1/rate-cards/{id}")
    @Operation(summary = "A rate card", description = "Company admin, or whoever may decide its open approval.")
    public ApiResponse<CardView> get(@PathVariable UUID id) {
        return ApiResponse.success(view(service.get(id)));
    }

    @PostMapping("/api/v1/rate-cards")
    @Operation(summary = "Start a draft card", description = "Next version for the partner's role. GST is taken from the "
            + "partner's role unless given.")
    public ApiResponse<CardView> create(@RequestBody RateCardCommand body) {
        return ApiResponse.success(view(service.get(service.create(body).getId())));
    }

    @PutMapping("/api/v1/rate-cards/{id}")
    @Operation(summary = "Save a draft", description = "Replaces its lines, add-ons and shares.")
    public ApiResponse<CardView> update(@PathVariable UUID id, @RequestBody RateCardCommand body) {
        return ApiResponse.success(view(service.get(service.update(id, body).getId())));
    }

    @DeleteMapping("/api/v1/rate-cards/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        service.deleteDraft(id);
        return ApiResponse.success(null);
    }

    @PostMapping("/api/v1/rate-cards/{id}/submit")
    @Operation(summary = "Send for approval", description = "Checks the card; on approval the previous version ends the "
            + "day before this one starts.")
    public ApiResponse<CardView> submit(@PathVariable UUID id) {
        return ApiResponse.success(view(service.get(service.submit(id).getId())));
    }

    @PostMapping("/api/v1/rate-cards/{id}/new-version")
    @Operation(summary = "Start a new version", description = "A draft copy of an approved card, starting tomorrow at the "
            + "earliest.")
    public ApiResponse<CardView> newVersion(@PathVariable UUID id) {
        return ApiResponse.success(view(service.get(service.newVersion(id).getId())));
    }

    @PostMapping("/api/v1/rate-cards/{id}/simulate")
    @Operation(summary = "Price sample shipments", description = "Nothing is saved.")
    public ApiResponse<RateCardService.SimResult> simulate(@PathVariable UUID id, @RequestBody RateCardService.SimCommand body) {
        return ApiResponse.success(service.simulate(id, body));
    }

    @PostMapping("/api/v1/rate-cards/copy-from-pdp")
    @Operation(summary = "Copy PDP rates into draft cards", description = "One draft vendor card per partner with current "
            + "PDP rates and no vendor card yet. PDP billing is unchanged.")
    public ApiResponse<PdpRateCopyService.CopyReport> copyFromPdp() {
        return ApiResponse.success(pdpCopy.copyAll());
    }

    @GetMapping("/api/v1/rate-cards/lane-lookup")
    @PreAuthorize(ADMIN)
    @Operation(summary = "City, district and zone of a pincode", description = "For picking a lane in the editor.")
    public ApiResponse<PlaceRef> laneLookup(@RequestParam String pincode) {
        return ApiResponse.success(lanes.place(pincode)
                .orElseThrow(() -> new BusinessRuleException("Pincode " + pincode.trim() + " is not in the pincode master.")));
    }

    // ----------------------------------------------------------------

    private CardSummary summary(RateCard c, Map<UUID, String> names, List<Leg> legs) {
        UUID approvalId = c.getStatus() == RateCardStatus.PENDING_APPROVAL
                ? service.openApproval(c.getId()).map(ApprovalRequest::getId).orElse(null) : null;
        return new CardSummary(c.getId(), c.getPartnerId(), names.get(c.getPartnerId()), c.getPartnerRole(),
                c.getCardVersion(), c.getValidFrom(), c.getValidTo(), c.getStatus(), c.getSource(), c.getBillingUnit(),
                c.getGstType(), c.getGstRate(), approvalId, c.getUpdatedAt(), legs);
    }

    private CardView view(Loaded l) {
        RateCard c = l.card();
        Map<UUID, String> names = service.partnerNames(List.of(c.getPartnerId()));
        Map<UUID, String> places = service.placeNames(l);
        boolean admin = SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN);
        Map<UUID, String> customers = service.customerNames(l);
        List<LineView> lines = l.lines().stream().map(x -> line(x, l, places, customers)).toList();
        List<Leg> legs = l.lines().stream().map(RateLine::getLeg).distinct().sorted().toList();
        return new CardView(summary(c, names, legs), c.getWeightType(), c.getVolumetricDivisor(), c.getCftFactor(),
                c.getCompareLevel(), c.getRoundingStep(), c.getNotes(), c.getPreviousCardId(), c.getSubmittedAt(),
                c.getApprovedAt(), admin && c.isEditable(), lines,
                l.addons().stream().map(a -> new AddonView(a.getLeg(), a.getCode(), a.getCalc(), a.getValue(), a.getMinValue())).toList(),
                l.shares().stream().map(s -> new ShareView(s.getComponent(), s.getVendorSharePct())).toList());
    }

    private static LineView line(RateLine x, Loaded l, Map<UUID, String> places, Map<UUID, String> customers) {
        List<SlabView> slabs = l.slabsByLine().getOrDefault(x.getId(), List.of()).stream()
                .map(s -> new SlabView(s.getFromKg(), s.getToKg(), s.getRate())).toList();
        return new LineView(x.getId(), x.getLeg(), x.getDestPincodes(), x.getOriginCityId(), places.get(x.getOriginCityId()),
                x.getDestCityId(), places.get(x.getDestCityId()), x.getDestDistrictId(), places.get(x.getDestDistrictId()),
                x.getDestZone(), x.getLaneLabel(), x.getBasis(), x.getRate(), x.getBoxRate(), x.getMinKg(), x.getMinCharge(),
                x.getExcessRate(), x.getBaseAmount(), x.getBaseKg(), x.getExtraKgStep(), x.getPct(), x.getFallbackBasis(),
                x.getFallbackRate(), slabs, x.getFixedMode(), x.getGroupAmount(), x.getGroupProrate(), x.getGroupLrCap(),
                x.getGroupOverCapRate(), l.fixedByLine().getOrDefault(x.getId(), List.of()).stream()
                .map(f -> new FixedCustomerView(f.getCustomerId(), customers.get(f.getCustomerId()), f.getMonthlyAmount(),
                        f.getCoveredFrom(), f.getCoveredTo(), f.isProrate(), f.getLrCap(), f.getOverCapRate())).toList());
    }
}
