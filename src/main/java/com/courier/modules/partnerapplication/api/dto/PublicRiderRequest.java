package com.courier.modules.partnerapplication.api.dto;

import com.courier.modules.partnerapplication.application.PublicPartnerApplicationService.RiderCommand;
import com.courier.modules.partnerapplication.application.PublicPartnerApplicationService.Contact;
import com.courier.modules.partnerapplication.domain.RiderVehicle;
import com.courier.modules.partnerapplication.domain.WorkType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Body of {@code POST /public/partner-applications/rider}. {@link #website} is the honeypot field the form leaves empty. */
@Schema(name = "PublicRiderApplicationRequest")
public record PublicRiderRequest(
        @NotBlank(message = "Enter your name") @Size(max = 150) String name,
        @NotBlank(message = "Enter your mobile number") @Size(max = 20) String mobile,
        @Size(max = 20) String whatsapp,
        @Size(max = 255) String email,
        @NotBlank(message = "Enter your home PIN code") @Size(max = 6) String pincode,
        @NotBlank(message = "Enter your home address") @Size(max = 500) String address,
        boolean adult,
        RiderVehicle vehicle,
        Boolean drivingLicence,
        Boolean smartphone,
        WorkType workType,
        @Size(max = 40) String experience,
        @Size(max = 40) String canStart,
        @Size(max = 50) List<@Size(max = 6) String> pincodes,
        @Size(max = 40) String leadSource,
        @Size(max = 2000, message = "Keep the message under 2000 characters") String message,
        boolean consent,
        @Size(max = 200) String website
) {
    public RiderCommand command() {
        return new RiderCommand(new Contact(name, mobile, whatsapp, email, pincode, address, leadSource,
                message, consent, website), adult, vehicle, drivingLicence, smartphone, workType, experience,
                canStart, pincodes);
    }
}
