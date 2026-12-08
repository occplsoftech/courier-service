package com.courier.shared.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.transaction.CannotCreateTransactionException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");

    @Test
    @DisplayName("a database failure while signing in is 503, not a wrong password")
    void databaseFailureDuringSignIn() {
        var ex = new InternalAuthenticationServiceException("x", new CannotCreateTransactionException("pool empty"));

        var reply = handler.handleAuthentication(ex, request);

        assertThat(reply.getStatusCode().value()).isEqualTo(503);
        assertThat(reply.getBody().toString()).doesNotContain("pool empty");
    }

    @Test
    @DisplayName("other authentication failures stay 401")
    void badCredentials() {
        assertThat(handler.handleAuthentication(new BadCredentialsException("x"), request).getStatusCode().value()).isEqualTo(401);
    }
}
