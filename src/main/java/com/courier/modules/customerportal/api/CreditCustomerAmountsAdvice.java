package com.courier.modules.customerportal.api;

import com.courier.modules.customerportal.application.CreditCustomerAmounts;
import com.courier.shared.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Leaves every amount out of the customer portal's JSON for a Credit customer (see {@link CreditCustomerAmounts}): prices, charge
 * breakdowns, totals, spend. Done once here, on the way out, so no portal endpoint can show one by accident. The customer's own
 * values (shipment value, COD amount to collect) are kept.
 */
@RestControllerAdvice
@RequiredArgsConstructor
public class CreditCustomerAmountsAdvice implements ResponseBodyAdvice<Object> {

    static final String PORTAL = "/api/v1/customer-portal/";

    /** Money fields: removed when they hold a number (or nothing), so a same-named text or flag elsewhere is untouched. */
    static final Set<String> MONEY = Set.of("amount", "totalAmount", "customerTotal", "total", "taxAmount", "spend", "averageSpend",
            "otherCharges", "markupAmount", "markupPercent", "markupBase", "baseFreight", "freight", "okTotal", "rtoCharge",
            "installationCharge", "price", "balance", "walletBalance", "outstanding", "lastPaymentAmount", "gst", "fuelSurcharge",
            "ratePerKg", "ratePerPackage");
    /** Lists of charge lines: removed whole. */
    static final Set<String> CHARGE_LISTS = Set.of("charges", "breakdown");

    private final CreditCustomerAmounts credit;
    private final ObjectMapper mapper;

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (!(body instanceof ApiResponse<?> api) || api.data() == null || !request.getURI().getPath().startsWith(PORTAL)
                || !credit.hidden()) {
            return body;
        }
        JsonNode tree = mapper.valueToTree(body);
        strip(tree.get("data"));
        return tree;
    }

    static void strip(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isArray()) {
            node.forEach(CreditCustomerAmountsAdvice::strip);
            return;
        }
        if (!node.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> it = node.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode v = e.getValue();
            if (MONEY.contains(e.getKey()) && (v.isNumber() || v.isNull())
                    || CHARGE_LISTS.contains(e.getKey()) && (v.isArray() || v.isNull())) {
                it.remove();
            } else {
                strip(v);
            }
        }
    }

    /** For tests: a stripped copy. */
    static JsonNode stripped(ObjectMapper mapper, Object value) {
        JsonNode tree = mapper.valueToTree(value);
        strip(tree);
        return tree;
    }
}
