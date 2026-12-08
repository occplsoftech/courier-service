package com.courier.modules.customerportal.api;

import com.courier.modules.customerportal.application.CreditCustomerAmounts;
import com.courier.shared.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CreditCustomerAmountsAdviceTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final CreditCustomerAmounts credit = mock(CreditCustomerAmounts.class);
    private final CreditCustomerAmountsAdvice advice = new CreditCustomerAmountsAdvice(credit, mapper);

    /** A booking as the portal sends it: prices and charge lines, plus the customer's own values. */
    private static Map<String, Object> booking() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("trackingNumber", "2612000001");
        b.put("totalAmount", new BigDecimal("590.00"));
        b.put("charges", List.of(Map.of("label", "Freight", "amount", new BigDecimal("500"))));
        b.put("declaredValue", new BigDecimal("2000"));
        b.put("codAmount", new BigDecimal("1500"));
        b.put("total", "text stays");
        b.put("options", List.of(Map.of("providerName", "OCCPL", "totalAmount", new BigDecimal("590"), "baseFreight", new BigDecimal("500"),
                "breakdown", List.of(Map.of("amount", 1)))));
        return b;
    }

    private Object write(Object body, String path) {
        return advice.beforeBodyWrite(body, null, null, null, new ServletServerHttpRequest(new MockHttpServletRequest("GET", path)), null);
    }

    @Test
    @DisplayName("Credit customer: prices, totals and charge lines are left out; shipment value, COD amount and text stay")
    void creditCustomerGetsNoAmounts() {
        when(credit.hidden()).thenReturn(true);

        JsonNode out = (JsonNode) write(ApiResponse.success(booking()), "/api/v1/customer-portal/bookings/b1");
        JsonNode data = out.get("data");

        assertThat(data.has("totalAmount")).isFalse();
        assertThat(data.has("charges")).isFalse();
        assertThat(data.get("options").get(0).has("totalAmount")).isFalse();
        assertThat(data.get("options").get(0).has("baseFreight")).isFalse();
        assertThat(data.get("options").get(0).has("breakdown")).isFalse();
        assertThat(data.get("options").get(0).get("providerName").asText()).isEqualTo("OCCPL");
        assertThat(data.get("declaredValue").decimalValue()).isEqualByComparingTo("2000");
        assertThat(data.get("codAmount").decimalValue()).isEqualByComparingTo("1500");
        assertThat(data.get("total").asText()).isEqualTo("text stays");
        assertThat(data.get("trackingNumber").asText()).isEqualTo("2612000001");
        assertThat(out.get("success").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("other customers, staff screens and non-portal paths are untouched")
    void othersUntouched() {
        when(credit.hidden()).thenReturn(false);
        ApiResponse<Map<String, Object>> body = ApiResponse.success(booking());
        assertThat(write(body, "/api/v1/customer-portal/bookings/b1")).isSameAs(body);

        when(credit.hidden()).thenReturn(true);
        assertThat(write(body, "/api/v1/shipments/s1")).isSameAs(body);
        byte[] file = new byte[]{1, 2};
        assertThat(write(file, "/api/v1/customer-portal/bookings/export")).isSameAs(file);
    }

    @org.springframework.web.bind.annotation.RestController
    static class FakePortalController {
        @org.springframework.web.bind.annotation.GetMapping("/api/v1/customer-portal/bookings/b1")
        ApiResponse<Map<String, Object>> get() {
            return ApiResponse.success(booking());
        }
    }

    @Test
    @DisplayName("through Spring MVC: the JSON a Credit customer receives has no amounts")
    void throughSpringMvc() throws Exception {
        when(credit.hidden()).thenReturn(true);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new FakePortalController())
                .setControllerAdvice(advice)
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper))
                .build();

        String json = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/customer-portal/bookings/b1"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(json).contains("\"trackingNumber\":\"2612000001\"").contains("\"declaredValue\"").contains("\"timestamp\"")
                .doesNotContain("totalAmount").doesNotContain(":590").doesNotContain("\"charges\"");
    }
}
