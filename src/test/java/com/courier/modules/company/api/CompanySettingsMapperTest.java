package com.courier.modules.company.api;

import com.courier.modules.company.api.dto.CompanySettingsRequest;
import com.courier.modules.company.domain.CompanySettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** The Finance section's Credit customer GST % on the wire, both ways. */
class CompanySettingsMapperTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final CompanySettingsMapper mapper = new CompanySettingsMapper();

    @Test
    @DisplayName("customerGstPercentage in the request reaches the command; omitted, it is null (leave unchanged)")
    void requestToCommand() throws Exception {
        CompanySettingsRequest with = json.readValue(
                "{\"gstPercentage\": 0, \"customerGstPercentage\": 18.00}", CompanySettingsRequest.class);
        assertThat(mapper.toCommand(with).customerGstPercentage()).isEqualByComparingTo("18.00");
        assertThat(mapper.toCommand(with).gstPercentage()).isEqualByComparingTo("0");

        CompanySettingsRequest without = json.readValue("{\"gstPercentage\": 5}", CompanySettingsRequest.class);
        assertThat(mapper.toCommand(without).customerGstPercentage()).isNull();
    }

    @Test
    @DisplayName("the response's finance section carries customerGstPercentage next to gstPercentage")
    void responseCarriesIt() throws Exception {
        CompanySettings s = CompanySettings.builder()
                .gstPercentage(BigDecimal.ZERO).customerGstPercentage(new BigDecimal("12.00")).build();

        var finance = mapper.toResponse(s).finance();
        assertThat(finance.customerGstPercentage()).isEqualByComparingTo("12.00");
        assertThat(finance.gstPercentage()).isEqualByComparingTo("0");
        assertThat(json.readTree(json.writeValueAsString(finance)).get("customerGstPercentage").decimalValue())
                .isEqualByComparingTo("12.00");
    }

    @Test
    @DisplayName("podPhotoRequired: request to command (omitted = null, leave unchanged) and back in the shipment section")
    void podPhotoRequiredBothWays() throws Exception {
        CompanySettingsRequest on = json.readValue("{\"podPhotoRequired\": true}", CompanySettingsRequest.class);
        assertThat(mapper.toCommand(on).podPhotoRequired()).isTrue();
        assertThat(mapper.toCommand(json.readValue("{}", CompanySettingsRequest.class)).podPhotoRequired()).isNull();

        assertThat(mapper.toResponse(CompanySettings.builder().build()).shipment().podPhotoRequired()).isFalse();
        var shipment = mapper.toResponse(CompanySettings.builder().podPhotoRequired(true).build()).shipment();
        assertThat(json.readTree(json.writeValueAsString(shipment)).get("podPhotoRequired").booleanValue()).isTrue();
    }

    @Test
    @DisplayName("allowBookingWithoutRate: request to command (omitted = null, leave unchanged) and back, off by default")
    void allowBookingWithoutRateBothWays() throws Exception {
        assertThat(mapper.toCommand(json.readValue("{\"allowBookingWithoutRate\": true}", CompanySettingsRequest.class))
                .allowBookingWithoutRate()).isTrue();
        assertThat(mapper.toCommand(json.readValue("{}", CompanySettingsRequest.class)).allowBookingWithoutRate()).isNull();
        assertThat(mapper.toResponse(CompanySettings.builder().build()).shipment().allowBookingWithoutRate()).isFalse();
        assertThat(mapper.toResponse(CompanySettings.builder().allowBookingWithoutRate(true).build()).shipment()
                .allowBookingWithoutRate()).isTrue();
    }
}
