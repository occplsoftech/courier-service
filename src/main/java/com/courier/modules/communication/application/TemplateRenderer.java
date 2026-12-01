package com.courier.modules.communication.application;

import com.courier.modules.communication.domain.CommunicationEventType;
import com.courier.modules.communication.domain.ShipmentSnapshot;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills every {@code {{variable}}} the brief lists — {@code customerName}, {@code
 * companyName}, {@code shipmentNumber}, {@code trackingNumber}, {@code pickupLocation},
 * {@code deliveryLocation}, {@code amount}, {@code deliveryDate}, {@code receiverName},
 * {@code trackingUrl}, {@code podUrl}. An unrecognised {@code {{x}}} in a company-edited
 * template is left verbatim rather than silently dropped — the same "flag, don't guess"
 * discipline as everywhere else in this project.
 */
@Component
public class TemplateRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);

    private final String trackingUrlTemplate;

    public TemplateRenderer(
            @Value("${app.communication.tracking-url-template:http://localhost:4200/track/{trackingNumber}}")
            String trackingUrlTemplate) {
        this.trackingUrlTemplate = trackingUrlTemplate;
    }

    /**
     * @param recipientName the resolved recipient's own display name — fills
     *                      {@code {{customerName}}}, distinct from {@code {{receiverName}}}
     *                      which is always the shipment's own receiver regardless of who
     *                      the message is actually addressed to
     */
    public String render(String content, ShipmentSnapshot shipment, CommunicationEventType eventType,
                          String recipientName) {
        return substitute(withoutAwb(content), variables(shipment, recipientName));
    }

    /** " (AWB {{trackingNumber}})" / ", AWB {{trackingNumber}}" in a saved template: the shipment number is the one
     *  number customers see, so the AWB aside is dropped rather than repeat it. */
    static String withoutAwb(String content) {
        return content == null ? null : AWB_ASIDE.matcher(content).replaceAll("");
    }

    private static final Pattern AWB_ASIDE =
            Pattern.compile("\\s*\\(AWB \\{\\{\\s*trackingNumber\\s*}}\\)|,\\s*AWB \\{\\{\\s*trackingNumber\\s*}}");

    /** Substitutes {@code vars} into {@code content} — for content with no shipment behind it (the
     *  daily summary and its preview). Unknown placeholders stay verbatim, as in {@link #render}. */
    public String renderWith(String content, Map<String, String> vars) {
        return substitute(content, vars);
    }

    public Map<String, String> variables(ShipmentSnapshot shipment, String recipientName) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("customerName", blank(recipientName));
        vars.put("companyName", blank(shipment.companyName()));
        vars.put("shipmentNumber", blank(shipment.shipmentNumber()));
        // Customers see one number, the shipment number: {{trackingNumber}} in older templates shows it too.
        String shown = shipment.shipmentNumber() != null && !shipment.shipmentNumber().isBlank()
                ? shipment.shipmentNumber() : shipment.trackingNumber();
        vars.put("trackingNumber", blank(shown));
        vars.put("pickupLocation", blank(shipment.pickupLocation()));
        vars.put("deliveryLocation", blank(shipment.deliveryLocation()));
        vars.put("amount", formatAmount(shipment.amount()));
        vars.put("deliveryDate", formatDate(shipment.deliveryDate()));
        vars.put("receiverName", blank(shipment.receiver() == null ? null : shipment.receiver().name()));
        vars.put("trackingUrl", trackingUrlTemplate.replace("{trackingNumber}", blank(shown)));
        vars.put("podUrl", blank(shipment.podUrl()));
        return vars;
    }

    /**
     * Meta's positional body parameters ({@code {{1}}..{{n}}}) for a WhatsApp template: the
     * distinct placeholders {@code content} actually uses, in order of first appearance, each
     * resolved against {@code vars}. A blank or unknown value becomes {@code "-"} because Meta
     * rejects an empty text parameter.
     */
    public java.util.List<String> positionalParameters(String content, Map<String, String> vars) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (content == null) {
            return out;
        }
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(content);
        while (matcher.find()) {
            seen.add(matcher.group(1));
        }
        for (String key : seen) {
            String value = vars.get(key);
            out.add(value == null || value.isBlank() ? "-" : value);
        }
        return out;
    }

    private String substitute(String content, Map<String, String> vars) {
        if (content == null) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(content);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = vars.get(key);
            matcher.appendReplacement(out, Matcher.quoteReplacement(value != null ? value : matcher.group(0)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String blank(String value) {
        return value == null ? "" : value;
    }

    private static String formatAmount(BigDecimal amount) {
        return amount == null ? "" : amount.stripTrailingZeros().toPlainString();
    }

    private static String formatDate(LocalDate date) {
        return date == null ? "" : date.format(DATE);
    }
}
