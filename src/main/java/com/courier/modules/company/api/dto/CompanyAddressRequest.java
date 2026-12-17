package com.courier.modules.company.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Body of {@code PUT /company-profile/address}: the company's own address, as printed on its letterheads. */
@Schema(name = "CompanyAddressRequest", description = "Company address (all fields optional; blank clears)")
public record CompanyAddressRequest(
        @Size(max = 255) String addressLine1,
        @Size(max = 255) String addressLine2,
        @Size(max = 100) String city,
        @Size(max = 100) String state,
        @Pattern(regexp = "^\\s*$|^\\s*[0-9]{6}\\s*$", message = "must be a 6-digit PIN code") String postalCode) {
}
