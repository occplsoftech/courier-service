package com.courier.modules.forwarding.carrierquote.api;

import com.courier.modules.forwarding.carrierquote.application.CarrierQuoteService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Partner carriers for a booking to a PIN code our own network does not serve. */
@RestController
@RequestMapping("/api/v1/carrier-quotes")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Forwarding")
public class CarrierQuoteController {

    private final CarrierQuoteService service;

    @PostMapping
    @Operation(summary = "The partner carriers that deliver to a PIN code we do not serve, with what the customer pays",
            description = "`blocker` says why none is offered (our own network delivers there, To Pay, PIN code not in Masters). Book by sending "
                    + "the option's quoteId as carrierQuoteId on POST /shipments, within 30 minutes and for the same parcels.")
    public ApiResponse<CarrierQuoteService.Options> options(@RequestBody CarrierQuoteService.Query q) {
        return ApiResponse.success(service.options(q));
    }
}
