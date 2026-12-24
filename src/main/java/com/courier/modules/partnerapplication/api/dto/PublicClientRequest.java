package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.application.PublicPartnerApplicationService.ClientCommand;
import com.courier.modules.partnerapplication.application.PublicPartnerApplicationService.Contact;
import com.courier.modules.partnerapplication.domain.ClientService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;

/** Body of {@code POST /public/partner-applications/business-client}. {@link #website} is the honeypot field the form leaves empty. */
@Schema(name = "PublicBusinessClientRequest")
public record PublicClientRequest(
        @NotBlank(message = "Enter your company's name") @Size(max = 150) String company,
        @NotBlank(message = "Enter the contact person's name") @Size(max = 150) String name,
        @NotBlank(message = "Enter your mobile number") @Size(max = 20) String mobile,
        @Size(max = 20) String whatsapp,
        @Size(max = 255) String email,
        @NotBlank(message = "Enter the pickup PIN code") @Size(max = 6) String pincode,
        @NotBlank(message = "Enter the pickup address") @Size(max = 500) String address,
        @Size(max = 100) String designation,
        @Size(max = 15) String gstNumber,
        @Size(max = 200) String goodsType,
        @Size(max = 40) String usualWeight,
        Integer shipmentsPerDay,
        Set<ClientService> services,
        @Size(max = 40) String shipsTo,
        @Size(max = 500) String currentCourier,
        @Size(max = 40) String leadSource,
        @Size(max = 2000, message = "Keep the message under 2000 characters") String message,
        boolean consent,
        @Size(max = 200) String website
) {
    public ClientCommand command() {
        return new ClientCommand(new Contact(name, mobile, whatsapp, email, pincode, address, leadSource,
                message, consent, website), company, designation, gstNumber, goodsType, usualWeight,
                shipmentsPerDay, services, shipsTo, currentCourier);
    }
}
