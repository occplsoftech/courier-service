package com.courier.modules.vendorbilling.api;

import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.application.BillingPartnerService;
import com.courier.modules.vendorbilling.application.PartnerCommand;
import com.courier.modules.vendorbilling.application.TdsRules;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerBank;
import com.courier.modules.vendorbilling.domain.BillingPartnerStatus;
import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.PartnerBankStatus;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.company.CompanyContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Vendor and co-loader billing partners: the payees. Company admin. */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Billing Partners", description = "Vendor and co-loader payees: tax, TDS, bank and credit days")
public class BillingPartnerController {

    private final BillingPartnerService service;
    private final BranchRepository branches;
    private final CoLoaderRepository coLoaders;

    public record PartnerRequest(String name, UUID vendorBranchId, UUID coLoaderId, String contactPerson, String mobile,
                                 String email, String city, Boolean pickupFromOffice, Integer creditDays, String notes,
                                 String gstin, GstType vendorGstType, BigDecimal vendorGstRate, GstType coLoaderGstType,
                                 BigDecimal coLoaderGstRate, String pan, Constitution constitution, String tdsSection,
                                 BigDecimal tdsRate, BigDecimal tdsSingleThreshold, BigDecimal tdsAnnualThreshold,
                                 Boolean tdsExempt, String tdsExemptReason, Boolean carryNegativeBalance) {
        PartnerCommand toCommand() {
            return new PartnerCommand(name, vendorBranchId, coLoaderId, contactPerson, mobile, email, city,
                    Boolean.TRUE.equals(pickupFromOffice), creditDays, notes, gstin, vendorGstType, vendorGstRate,
                    coLoaderGstType, coLoaderGstRate, pan, constitution, tdsSection, tdsRate, tdsSingleThreshold,
                    tdsAnnualThreshold, Boolean.TRUE.equals(tdsExempt), tdsExemptReason, carryNegativeBalance);
        }
    }

    public record BankRequest(String accountHolder, String accountNumber, String ifsc, String bankName) {
    }

    public record BankView(UUID id, String accountHolder, String accountNumber, String ifsc, String bankName,
                           PartnerBankStatus status) {
    }

    public record PartnerResponse(UUID id, String name, BillingPartnerStatus status, Set<PartnerRole> roles,
                                  UUID vendorBranchId, String vendorBranchCode, String vendorBranchName,
                                  UUID coLoaderId, String coLoaderName, String contactPerson, String mobile, String email,
                                  String city, boolean pickupFromOffice, int creditDays, String notes, String gstin,
                                  GstType vendorGstType, BigDecimal vendorGstRate, GstType coLoaderGstType,
                                  BigDecimal coLoaderGstRate, String pan, Constitution constitution, String tdsSection,
                                  BigDecimal tdsRate, BigDecimal effectiveTdsRate, BigDecimal tdsSingleThreshold,
                                  BigDecimal tdsAnnualThreshold, boolean tdsExempt, String tdsExemptReason,
                                  boolean carryNegativeBalance, boolean bankReviewRequired, BankView activeBank,
                                  BankView pendingBank) {
    }

    public record LinkOption(UUID id, String code, String name, boolean active, UUID partnerId, String partnerName) {
    }

    public record LinkOptions(List<LinkOption> vendorBranches, List<LinkOption> coLoaders) {
    }

    @GetMapping("/api/v1/billing-partners")
    @Operation(summary = "List billing partners", description = "Bank account numbers are masked in the list.")
    public ApiResponse<List<PartnerResponse>> list() {
        List<BillingPartner> all = service.list();
        return ApiResponse.success(toResponses(all, true));
    }

    @GetMapping("/api/v1/billing-partners/{id}")
    public ApiResponse<PartnerResponse> get(@PathVariable UUID id) {
        return ApiResponse.success(toResponses(List.of(service.get(id)), false).get(0));
    }

    @PostMapping("/api/v1/billing-partners")
    @Operation(summary = "Add a partner", description = "Link a Pickup-Delivery Partner branch (vendor role), a co-loader "
            + "(co-loader role), or both. Active at once.")
    public ApiResponse<PartnerResponse> create(@RequestBody PartnerRequest body) {
        return ApiResponse.success(toResponses(List.of(service.create(body.toCommand())), false).get(0));
    }

    @PutMapping("/api/v1/billing-partners/{id}")
    public ApiResponse<PartnerResponse> update(@PathVariable UUID id, @RequestBody PartnerRequest body) {
        return ApiResponse.success(toResponses(List.of(service.update(id, body.toCommand())), false).get(0));
    }

    @PostMapping("/api/v1/billing-partners/{id}/activate")
    public ApiResponse<PartnerResponse> activate(@PathVariable UUID id) {
        return ApiResponse.success(toResponses(List.of(service.setActive(id, true)), false).get(0));
    }

    @PostMapping("/api/v1/billing-partners/{id}/deactivate")
    @Operation(summary = "Deactivate", description = "It can't be picked for new work; its open lines still go into statements.")
    public ApiResponse<PartnerResponse> deactivate(@PathVariable UUID id) {
        return ApiResponse.success(toResponses(List.of(service.setActive(id, false)), false).get(0));
    }

    @PostMapping("/api/v1/billing-partners/{id}/bank")
    @Operation(summary = "Propose a payout bank account", description = "Raises an approval request; the account is used "
            + "only once approved. Returns the request id.")
    public ApiResponse<Map<String, UUID>> proposeBank(@PathVariable UUID id, @RequestBody BankRequest body) {
        ApprovalRequest r = service.proposeBank(id, body.accountHolder(), body.accountNumber(), body.ifsc(), body.bankName());
        return ApiResponse.success(Map.of("approvalRequestId", r.getId()));
    }

    @GetMapping("/api/v1/billing-partners/link-options")
    @Operation(summary = "Vendor branches and co-loaders to link", description = "Every Pickup-Delivery Partner branch and "
            + "co-loader, with the partner each is already linked to.")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ApiResponse<LinkOptions> linkOptions() {
        UUID companyId = CompanyContext.requireCompanyId();
        List<BillingPartner> all = service.list();
        Map<UUID, BillingPartner> byBranch = all.stream().filter(p -> p.getVendorBranchId() != null)
                .collect(Collectors.toMap(BillingPartner::getVendorBranchId, Function.identity()));
        Map<UUID, BillingPartner> byCoLoader = all.stream().filter(p -> p.getCoLoaderId() != null)
                .collect(Collectors.toMap(BillingPartner::getCoLoaderId, Function.identity()));
        List<LinkOption> vb = branches.findAllOfType(companyId, BranchType.PICKUP_DELIVERY_PARTNER).stream()
                .map(b -> option(b.getId(), b.getBranchCode(), b.getBranchName(), "ACTIVE".equals(String.valueOf(b.getStatus())),
                        byBranch.get(b.getId()))).toList();
        List<LinkOption> cl = coLoaders.list(companyId, true).stream()
                .map(c -> option(c.getId(), null, c.getName(), c.isActive(), byCoLoader.get(c.getId()))).toList();
        return ApiResponse.success(new LinkOptions(vb, cl));
    }

    private static LinkOption option(UUID id, String code, String name, boolean active, BillingPartner p) {
        return new LinkOption(id, code, name, active, p == null ? null : p.getId(), p == null ? null : p.getName());
    }

    private List<PartnerResponse> toResponses(List<BillingPartner> ps, boolean mask) {
        UUID companyId = CompanyContext.requireCompanyId();
        Map<UUID, Branch> branchById = branches.findAllOfType(companyId, BranchType.PICKUP_DELIVERY_PARTNER).stream()
                .collect(Collectors.toMap(Branch::getId, Function.identity()));
        Map<UUID, CoLoader> coLoaderById = coLoaders.list(companyId, true).stream()
                .collect(Collectors.toMap(CoLoader::getId, Function.identity()));
        Map<UUID, List<BillingPartnerBank>> bankBy = service.currentBanks(ps.stream().map(BillingPartner::getId).toList())
                .stream().collect(Collectors.groupingBy(BillingPartnerBank::getPartnerId));
        return ps.stream().map(p -> {
            Branch b = p.getVendorBranchId() == null ? null : branchById.get(p.getVendorBranchId());
            CoLoader c = p.getCoLoaderId() == null ? null : coLoaderById.get(p.getCoLoaderId());
            List<BillingPartnerBank> bs = bankBy.getOrDefault(p.getId(), List.of());
            return new PartnerResponse(p.getId(), p.getName(), p.getStatus(), p.roles(), p.getVendorBranchId(),
                    b == null ? null : b.getBranchCode(), b == null ? null : b.getBranchName(), p.getCoLoaderId(),
                    c == null ? null : c.getName(), p.getContactPerson(), p.getMobile(), p.getEmail(), p.getCity(),
                    p.isPickupFromOffice(), p.getCreditDays(), p.getNotes(), p.getGstin(), p.getVendorGstType(),
                    p.getVendorGstRate(), p.getCoLoaderGstType(), p.getCoLoaderGstRate(), p.getPan(), p.getConstitution(),
                    p.getTdsSection(), p.getTdsRate(), TdsRules.effectiveRate(p), p.getTdsSingleThreshold(),
                    p.getTdsAnnualThreshold(), p.isTdsExempt(), p.getTdsExemptReason(), p.isCarryNegativeBalance(),
                    p.isBankReviewRequired(), bank(bs, PartnerBankStatus.ACTIVE, mask), bank(bs, PartnerBankStatus.PENDING, mask));
        }).toList();
    }

    private static BankView bank(List<BillingPartnerBank> bs, PartnerBankStatus status, boolean mask) {
        return bs.stream().filter(b -> b.getStatus() == status).findFirst()
                .map(b -> new BankView(b.getId(), b.getAccountHolder(), mask ? b.maskedNumber() : b.getAccountNumber(),
                        b.getIfsc(), b.getBankName(), b.getStatus())).orElse(null);
    }
}
