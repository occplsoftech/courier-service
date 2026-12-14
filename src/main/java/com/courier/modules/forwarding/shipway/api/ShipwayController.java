package com.courier.modules.forwarding.shipway.api;

import com.courier.modules.customerportal.integrations.application.CourierCredentials;
import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.forwarding.shipway.application.ShipwaySyncService;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Shipway: the courier list for the co-loader master, and Check now on a co-loader DRS. */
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
    private final Map<UUID, Cached> carriers = new ConcurrentHashMap<>();

    private record Cached(Instant at, List<ShipwayClient.Carrier> list) {
    }

    public record CheckResponse(int asked) {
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
}
