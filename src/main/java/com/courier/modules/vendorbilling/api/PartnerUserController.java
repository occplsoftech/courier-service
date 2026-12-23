package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.application.PartnerUserService;
import com.courier.modules.vendorbilling.application.PartnerUserService.LinkCommand;
import com.courier.modules.vendorbilling.application.PartnerUserService.LinkResult;
import com.courier.modules.vendorbilling.application.PartnerUserService.LinkView;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/partner-users")
@RequiredArgsConstructor
@Tag(name = "Partner users", description = "Delivery users who work for a vendor or co-loader (company admins)")
@SecurityRequirement(name = "bearerAuth")
public class PartnerUserController {

    private final PartnerUserService service;

    @GetMapping
    @Operation(summary = "Users who work for a vendor or co-loader")
    public ApiResponse<List<LinkView>> list() {
        return ApiResponse.success(service.list());
    }

    @PutMapping("/{userId}")
    @Operation(summary = "Change a user to a vendor or co-loader", description = "The login and roles stay. Deliveries from the "
            + "start date (at most 62 days back) are costed as the partner's; those already made are costed now. "
            + "newCoLoaderName adds the co-loader first.")
    public ApiResponse<LinkResult> link(@PathVariable UUID userId, @RequestBody LinkCommand body) {
        return ApiResponse.success(service.link(userId, body));
    }

    @DeleteMapping("/{userId}")
    @Operation(summary = "Change the user back to staff", description = "Cost lines already written stay.")
    public ApiResponse<Void> unlink(@PathVariable UUID userId) {
        service.unlink(userId);
        return ApiResponse.success(null);
    }
}
