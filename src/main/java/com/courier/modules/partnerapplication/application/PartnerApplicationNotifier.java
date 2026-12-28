package com.courier.modules.partnerapplication.application;

import com.courier.modules.communication.application.provider.SentMessageContent;
import com.courier.modules.communication.application.DirectMessageSender;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.util.Arrays;
import java.util.UUID;

/**
 * Messages for "Join with us": the one-time code, the applicant's confirmation and the team's alert. SMS goes through
 * the company's SMS channel, e-mail through the deployment's. Only the code must arrive; the rest is best effort and a
 * failure is logged, never shown to the applicant (their application is already saved).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PartnerApplicationNotifier {

    private final DirectMessageSender sender;

    /** Comma-separated addresses told about each new application; empty sends nothing. */
    @Value("${app.partner-applications.notify-email:}")
    private String teamEmails;

    /** @return false when the company has no SMS channel set up, or the provider failed */
    public boolean sendCode(UUID companyId, String mobile, String code) {
        try {
            return SentMessageContent.hidden(() -> sender.sendSms(companyId, mobile,
                    code + " is your OCCPL partner application code. Valid for 10 minutes. Do not share it."));
        } catch (RuntimeException e) {
            log.warn("Partner application code SMS to {} failed: {}", mask(mobile), e.getMessage());
            return false;
        }
    }

    public void submitted(UUID companyId, PartnerApplication a) {
        String ref = a.getReferenceNo();
        String thanks = switch (a.getKind()) {
            case FRANCHISE -> "Thank you for applying to become an OCCPL franchise partner.";
            case RIDER -> "Thank you for applying to become an OCCPL delivery partner.";
            case BUSINESS_CLIENT -> "Thank you for your interest in shipping with OCCPL.";
        };
        String what = a.getKind() == PartnerApplicationKind.BUSINESS_CLIENT ? "business client enquiry"
                : a.getKind() == PartnerApplicationKind.RIDER ? "delivery partner application" : "franchise application";
        String detail = switch (a.getKind()) {
            case FRANCHISE -> "Franchise type: " + a.getFranchiseType();
            case RIDER -> "Vehicle: " + a.getVehicleType().label();
            case BUSINESS_CLIENT -> "Shipments per day: " + a.getShipmentsPerDay();
        };
        try {
            sender.sendSms(companyId, a.getMobile(), thanks
                    + " Your reference number is " + ref + ". Our team will contact you soon.");
        } catch (RuntimeException e) {
            log.warn("Partner application {} confirmation SMS failed: {}", ref, e.getMessage());
        }
        if (a.getEmail() != null && !a.getEmail().isBlank()) {
            try {
                sender.sendEmail(companyId, a.getEmail(), "Your OCCPL " + what + " " + ref,
                        "<p>Hello " + HtmlUtils.htmlEscape(a.getOwnerName()) + ",</p>"
                                + "<p>" + thanks + " Your reference number is <strong>"
                                + ref + "</strong>.</p><p>Our team will review it and contact you soon.</p>"
                                + "<p>OCCPL Logistics Pvt. Ltd.</p>");
            } catch (RuntimeException e) {
                log.warn("Partner application {} confirmation e-mail failed: {}", ref, e.getMessage());
            }
        }
        for (String to : Arrays.stream(teamEmails == null ? new String[0] : teamEmails.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList()) {
            try {
                sender.sendEmail(companyId, to, "New " + what + " " + ref,
                        "<p>A new " + what + " came in from the website.</p><ul>"
                                + "<li>Reference: <strong>" + ref + "</strong></li>"
                                + "<li>Applicant: " + HtmlUtils.htmlEscape(a.getOwnerName())
                                + (a.getFirmName() == null ? "" : " (" + HtmlUtils.htmlEscape(a.getFirmName()) + ")") + "</li>"
                                + "<li>" + detail + "</li>"
                                + "<li>" + (a.isFranchise() ? "Office" : a.getKind() == PartnerApplicationKind.RIDER ? "Home" : "Pickup") + ": " + HtmlUtils.htmlEscape(String.valueOf(a.getOfficePincode()))
                                + (a.getOfficeDistrict() == null ? "" : ", " + HtmlUtils.htmlEscape(a.getOfficeDistrict())) + "</li>"
                                + "</ul><p>Open Partner Applications in the admin app to review it.</p>");
            } catch (RuntimeException e) {
                log.warn("Partner application {} team alert to {} failed: {}", ref, to, e.getMessage());
            }
        }
    }

    static String mask(String mobile) {
        return mobile == null || mobile.length() < 4 ? "****" : "******" + mobile.substring(mobile.length() - 4);
    }
}
