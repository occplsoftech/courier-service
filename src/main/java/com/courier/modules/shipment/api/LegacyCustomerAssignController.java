package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Assigned;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Assignment;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Name;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Scope;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/** Assign Customers: link the old software's shipments that have no customer, by consigner name (company admin). */
@RestController
@RequestMapping("/api/v1/shipment-customers")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipments", description = "Shipment booking")
public class LegacyCustomerAssignController {

    private final LegacyCustomerAssignService service;

    /** The same dates and pay mode as the list the names were chosen from. */
    public record AssignRequest(LocalDate from, LocalDate to, boolean creditOnly,
                                @NotEmpty @Size(max = 500) List<Assignment> assignments) {
    }

    @GetMapping("/unassigned")
    @Operation(summary = "Consigner names of imported shipments without a customer, with how many shipments each has",
            description = "from/to are booking dates, inclusive and optional. creditOnly: To Be Billed shipments only.")
    public ApiResponse<List<Name>> unassigned(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                              @RequestParam(defaultValue = "true") boolean creditOnly) {
        return ApiResponse.success(service.names(new Scope(from, to, creditOnly)));
    }

    @PostMapping("/assign")
    @Operation(summary = "Link every such shipment of a consigner name to a business customer",
            description = "Only the customer changes: sender, weight and price stay. Shipments that already have a customer are "
                    + "not touched. All names are saved, or none.")
    public ApiResponse<List<Assigned>> assign(@Valid @RequestBody AssignRequest r) {
        List<Assigned> out = service.assign(new Scope(r.from(), r.to(), r.creditOnly()), r.assignments());
        return ApiResponse.success(out, "%d shipment(s) assigned".formatted(out.stream().mapToInt(Assigned::shipments).sum()));
    }
}
