package com.courier.modules.international.api;

import com.courier.modules.international.application.InternationalBookingService;
import com.courier.shared.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** IS027: the booking endpoint validates its body, so a client cannot skip the form's checks. */
class InternationalBookingControllerValidationTest {

    private final InternationalBookingService service = mock(InternationalBookingService.class);

    private MockMvc mvc() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(new InternationalBookingController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).setValidator(validator).build();
    }

    @Test
    @DisplayName("an empty booking is a 400 with a message per missing field; the service is never called")
    void emptyBookingRefused() throws Exception {
        mvc().perform(post("/api/v1/international/shipments").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"awbNo\":\"\",\"packages\":[],\"consignerContact\":\"123\",\"consigneeContact\":\"12\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].message").value(hasItem("Choose the courier.")))
                .andExpect(jsonPath("$.errors[*].message").value(hasItem("Enter the consignee name.")))
                .andExpect(jsonPath("$.errors[*].message").value(hasItem("Add at least one box row.")))
                .andExpect(jsonPath("$.errors[*].message").value(hasItem("Enter a 10-digit Indian mobile number for the consigner.")))
                .andExpect(jsonPath("$.errors[*].message").value(hasItem("Enter the consignee phone number with 7 to 15 digits.")));
        verify(service, never()).book(any());
    }
}
