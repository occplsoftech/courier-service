package com.courier.modules.company.api;

import com.courier.modules.company.application.RoleMenuVisibilityService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/menu-visibility")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Menu Visibility", description = "Which menus each role sees, independent of permissions")
public class MenuVisibilityController {

    private final RoleMenuVisibilityService service;

    public record HiddenMenusRequest(List<String> hiddenMenuCodes) {
    }

    @GetMapping("/roles/{roleCode}")
    @Operation(summary = "Menus hidden from a role", description = "`COMPANY_ADMIN`. Menu codes (menu_items.code).")
    public ApiResponse<List<String>> hiddenForRole(@PathVariable String roleCode) {
        return ApiResponse.success(service.hiddenForRole(roleCode));
    }

    @PutMapping("/roles/{roleCode}")
    @Operation(summary = "Set the menus hidden from a role",
            description = "`COMPANY_ADMIN`. Replaces the list; an empty list shows every menu. Refused for COMPANY_ADMIN.")
    public ApiResponse<List<String>> setHiddenForRole(@PathVariable String roleCode, @RequestBody HiddenMenusRequest request) {
        return ApiResponse.success(service.setHiddenForRole(roleCode, request == null ? null : request.hiddenMenuCodes()),
                "Menu visibility saved");
    }

    @GetMapping("/me")
    @Operation(summary = "Menus hidden from me", description = "Hidden from every one of my roles; none for an admin.")
    public ApiResponse<List<RoleMenuVisibilityService.HiddenMenu>> hiddenForMe() {
        return ApiResponse.success(service.hiddenForMe());
    }
}
