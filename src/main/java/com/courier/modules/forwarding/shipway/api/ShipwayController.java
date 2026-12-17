package com.courier.modules.forwarding.shipway.api;

import com.courier.modules.customerportal.integrations.application.CourierCredentials;
import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.forwarding.shipway.application.ShipwayReportService;
import com.courier.modules.forwarding.shipway.application.ShipwaySyncService;
import com.courier.modules.forwarding.shipway.application.ShipwayUserCourierService;
import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Shipway: the courier list for the co-loader master, Check now on a co-loader DRS, and the Shipway report. */
@RestController
@RequestMapping("/api/v1/shipway")
@RequiredArgsConstructor
@Tag(name = "Shipway", description = "Partner status of shipments handed to co-loaders")
@SecurityRequirement(name = "bearerAuth")
public class ShipwayController {

    private static final Duration CARRIERS_FOR = Duration.ofHours(1);

    private final CourierCredentials credentials;
    private final ShipwayClient client;
    private final ShipwaySyncService sync;
    private final ShipwayUserCourierService userCouriers;
    private final ShipwayReportService reports;
    private final Map<UUID, Cached> carriers = new ConcurrentHashMap<>();

    private record Cached(Instant at, List<ShipwayClient.Carrier> list) {
    }

    public record CheckResponse(int asked) {
    }

    /** A delivery user the company forwards through ("Dns Bluedart") and the Shipway courier it stands for. */
    public record UserCourierResponse(UUID userId, Integer carrierId, String carrierName) {
        static UserCourierResponse of(ShipwayUserCourier m) {
            return new UserCourierResponse(m.getUserId(), m.getCarrierId(), m.getCarrierName());
        }
    }

    public record UserCourierRequest(Integer carrierId, String carrierName) {
    }

    @GetMapping("/user-couriers")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BRANCH_MANAGER')")
    @Operation(summary = "Delivery users that stand for a courier, and their Shipway courier")
    public ApiResponse<List<UserCourierResponse>> userCouriers() {
        return ApiResponse.success(userCouriers.list().stream().map(UserCourierResponse::of).toList());
    }

    @PutMapping("/user-couriers/{userId}")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @Operation(summary = "Set the Shipway courier a delivery user stands for; their DRS rows with a forwarding number are tracked")
    public ApiResponse<UserCourierResponse> setUserCourier(@PathVariable UUID userId, @RequestBody UserCourierRequest body) {
        return ApiResponse.success(UserCourierResponse.of(userCouriers.set(userId, body.carrierId(), body.carrierName())),
                "Shipway courier saved.");
    }

    @DeleteMapping("/user-couriers/{userId}")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @Operation(summary = "Stop tracking a delivery user's DRS rows through Shipway")
    public ApiResponse<Void> removeUserCourier(@PathVariable UUID userId) {
        userCouriers.remove(userId);
        return ApiResponse.success(null, "Shipway courier removed.");
    }

    @GetMapping("/carriers")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BRANCH_MANAGER')")
    @Operation(summary = "Shipway's courier list (Carrier Id and name), for a co-loader's Shipway courier")
    public ApiResponse<List<ShipwayClient.Carrier>> carriers() {
        UUID companyId = CompanyContext.requireCompanyId();
        ShipwayAccount account = credentials.shipway(companyId);
        if (!account.enabled()) {
            throw new BusinessRuleException("Connect Shipway in Courier Integrations first.");
        }
        Cached c = carriers.get(companyId);
        if (c == null || c.at().plus(CARRIERS_FOR).isBefore(Instant.now()) || c.list().isEmpty()) {
            c = new Cached(Instant.now(), client.carriers(account));
            carriers.put(companyId, c);
        }
        return ApiResponse.success(c.list());
    }

    @PostMapping("/check")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BRANCH_MANAGER','OPERATOR')")
    @Operation(summary = "Check now: ask Shipway at once about every tracked shipment of one DRS")
    public ApiResponse<CheckResponse> check(@RequestParam String drsNumber) {
        int asked = sync.checkDrs(CompanyContext.requireCompanyId(), drsNumber.trim(), Instant.now());
        return ApiResponse.success(new CheckResponse(asked), asked == 0 ? "Nothing on this DRS is tracked through Shipway yet."
                : "Asked Shipway about " + asked + " shipment(s).");
    }

    @GetMapping("/report")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BRANCH_MANAGER','HUB_MANAGER','OPERATOR','DELIVERY_OPERATOR')")
    @Operation(summary = "Shipway report: shipments handed to Shipway in a date range (India days, default last 7), "
            + "whether Shipway accepted them, their latest partner status, and what it did to the shipment")
    public ApiResponse<ShipwayReportService.Report> report(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) ShipwayOutcome outcome,
            @RequestParam(required = false) String state,
            @PageableDefault(size = 50) Pageable page) {
        LocalDate end = to != null ? to : LocalDate.now(ZoneId.of("Asia/Kolkata"));
        LocalDate start = from != null ? from : end.minusDays(6);
        return ApiResponse.success(reports.report(CompanyContext.requireCompanyId(), start, end, q, outcome, state,
                org.springframework.data.domain.PageRequest.of(page.getPageNumber(), Math.min(page.getPageSize(), 200))));
    }
}
