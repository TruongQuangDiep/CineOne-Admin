package com.example.cineone_admin.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;

class InternalSyncFilterTests {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void hidesInternalEndpointWhenDisabled() throws Exception {
        var response = invoke(new InternalSyncFilter("a".repeat(32), false), null,
                (request, result) -> fail("Disabled filter must not continue the chain."));

        assertEquals(404, response.getStatus());
    }

    @Test
    void rejectsMissingOrIncorrectSecret() throws Exception {
        var filter = new InternalSyncFilter("a".repeat(32), true);

        assertEquals(401, invoke(filter, null,
                (request, response) -> fail("Invalid secret must not continue the chain."))
                .getStatus());
        assertEquals(401, invoke(filter, "b".repeat(32),
                (request, response) -> fail("Invalid secret must not continue the chain."))
                .getStatus());
    }

    @Test
    void authenticatesMatchingSecretOnlyForTheRequest() throws Exception {
        String secret = "sync-secret-that-is-at-least-32-bytes";
        var response = invoke(
                new InternalSyncFilter(secret, true),
                secret,
                (request, result) -> assertTrue(
                        SecurityContextHolder.getContext()
                                .getAuthentication()
                                .getAuthorities()
                                .stream()
                                .anyMatch(authority ->
                                        "SYNC_INTERNAL".equals(authority.getAuthority()))));

        assertEquals(200, response.getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    private MockHttpServletResponse invoke(
            InternalSyncFilter filter,
            String secret,
            FilterChain chain) throws Exception {

        var request = new MockHttpServletRequest();
            if (secret != null) {
                request.addHeader("X-Internal-Sync-Secret", secret);
            }
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }
}
