package com.example.cineone_admin.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public final class InternalSyncFilter extends OncePerRequestFilter {

    private final String secret;
    private final boolean enabled;

    public InternalSyncFilter(String secret, boolean enabled) {
        this.secret = secret;
        this.enabled = enabled;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain)
            throws ServletException, IOException {

        String supplied = request.getHeader(
                "X-Internal-Sync-Secret");

        if (!enabled
                || secret.length() < 32
                || supplied == null
                || !MessageDigest.isEqual(
                        secret.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8))) {

            response.setStatus(enabled ? 401 : 404);
            return;
        }

        var context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "sync-worker",
                        null,
                        List.of(new SimpleGrantedAuthority(
                                "SYNC_INTERNAL"))));

        SecurityContextHolder.setContext(context);

        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
