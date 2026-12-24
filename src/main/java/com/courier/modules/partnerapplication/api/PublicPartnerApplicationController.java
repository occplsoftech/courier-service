package com.courier.modules.partnerapplication.api;

import com.courier.modules.partnerapplication.api.dto.PublicApplicationRequest;
import com.courier.modules.partnerapplication.api.dto.PublicApplicationResponse;
import com.courier.modules.partnerapplication.api.dto.PublicClientRequest;
import com.courier.modules.partnerapplication.api.dto.PublicRiderRequest;
import com.courier.modules.partnerapplication.api.dto.SendCodeRequest;
import com.courier.modules.partnerapplication.api.dto.SendCodeResponse;
import com.courier.modules.partnerapplication.application.PublicPartnerApplicationService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public website's "Join with us" form: no bearer token. Listed in {@code SecurityConfig.PUBLIC_ENDPOINTS}; kept
 * apart from the admin {@link PartnerApplicationController} so the "no auth" boundary is a file, as for
 * {@code PublicLeadController}. Rate-limited per caller address.
 */
@RestController
@RequestMapping("/api/v1/public/partner-applications")
@RequiredArgsConstructor
@Tag(name = "Join with us (public)", description = "Apply from the website as a franchise partner, delivery partner or business client: no login")
public class PublicPartnerApplicationController {

    private final PublicPartnerApplicationService service;

    @PostMapping("/otp")
    @Operation(summary = "Send a one-time code to the applicant's mobile",
            description = "6 digits, valid 10 minutes. At most one a minute and five an hour per mobile.")
    public ApiResponse<SendCodeResponse> sendCode(@Valid @RequestBody SendCodeRequest request, HttpServletRequest http) {
        return ApiResponse.success(new SendCodeResponse(true, service.sendCode(request.mobile(), clientIp(http))));
    }

    @PostMapping
    @Operation(summary = "Submit a franchise application",
            description = "The code sent to the mobile is optional; when given it must be right and the mobile is marked verified. Returns the reference number; a mobile that already has "
                    + "an open application gets that one's reference back (alreadyApplied).")
    public ApiResponse<PublicApplicationResponse> submit(@Valid @RequestBody PublicApplicationRequest r, HttpServletRequest http) {
        var result = service.submit(new PublicPartnerApplicationService.SubmitCommand(r.mobile(), r.code(), r.franchiseType(),
                r.ownerName(), r.firmName(), r.whatsapp(), r.email(), r.officePincode(), r.officeAddress(),
                r.businessExperience(), r.logisticsExperience(), r.monthlyTurnover(), r.annualIncome(), r.gstNumber(),
                r.udyamNumber(),
                new PublicPartnerApplicationService.Capacity(r.hasOffice(), r.officeAreaSqft(), r.hasVehicles(),
                        r.twoWheelers(), r.threeWheelers(), r.fourWheelers(), r.staffCount()),
                r.pincodes().stream().map(p -> new PublicPartnerApplicationService.PincodeEntry(p.pincode(), p.services(),
                        p.firstCutoff(), p.secondCutoff())).toList(),
                r.reason(), r.consent(), r.website(),
                new PublicPartnerApplicationService.Market(r.areaType(), r.industryServed(), r.nearestAirport(),
                        r.airportDistanceKm(), r.existingTieUps(), r.shipmentsPerDay(), r.keyShippers(), r.mapLink(),
                        r.leadSource())), clientIp(http));
        return ApiResponse.success(new PublicApplicationResponse(result.referenceNo(), result.alreadyApplied()));
    }

    @PostMapping("/rider")
    @Operation(summary = "Apply to become a delivery partner", description = "Returns the reference number (RD-…), or that of "
            + "this mobile's open delivery partner application.")
    public ApiResponse<PublicApplicationResponse> submitRider(@Valid @RequestBody PublicRiderRequest r, HttpServletRequest http) {
        var result = service.submitRider(r.command(), clientIp(http));
        return ApiResponse.success(new PublicApplicationResponse(result.referenceNo(), result.alreadyApplied()));
    }

    @PostMapping("/business-client")
    @Operation(summary = "Ask to become a business client", description = "Returns the reference number (BC-…), or that of "
            + "this mobile's open enquiry.")
    public ApiResponse<PublicApplicationResponse> submitClient(@Valid @RequestBody PublicClientRequest r, HttpServletRequest http) {
        var result = service.submitClient(r.command(), clientIp(http));
        return ApiResponse.success(new PublicApplicationResponse(result.referenceNo(), result.alreadyApplied()));
    }

    /** Same as {@code PublicLeadController.clientIp}: a rate-limiting hint, never an authentication signal. */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            return first.length() <= 45 ? first : first.substring(0, 45);
        }
        String remote = request.getRemoteAddr();
        return remote != null && remote.length() > 45 ? remote.substring(0, 45) : remote;
    }
}
