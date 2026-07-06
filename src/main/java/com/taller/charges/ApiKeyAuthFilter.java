package com.taller.charges;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.logging.Logger;

/**
 * Minimal shared-secret authentication (SEC-2, small fix).
 *
 * <p>Requires a valid {@code X-Api-Key} header when {@code security.api-key} is configured
 * (env var {@code API_KEY}). When unset, authentication is disabled — so dev/test still
 * boot — and a warning is logged at startup. A user-identity scheme (OAuth2/JWT) is the
 * recommended follow-up, and is also the prerequisite for per-owner access control (SEC-4).
 */
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private static final Logger log = Logger.getLogger(ApiKeyAuthFilter.class.getName());
    private static final String HEADER = "X-Api-Key";

    private final String expectedKey;

    public ApiKeyAuthFilter(@Value("${security.api-key:}") String expectedKey) {
        this.expectedKey = expectedKey == null ? "" : expectedKey;
    }

    @PostConstruct
    void warnIfDisabled() {
        if (expectedKey.isBlank()) {
            log.warning("security.api-key is not set — API authentication is DISABLED. "
                    + "Set the API_KEY environment variable to enforce it.");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return expectedKey.isBlank();   // auth disabled when unconfigured
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String provided = req.getHeader(HEADER);
        if (provided == null || !constantTimeEquals(provided, expectedKey)) {
            res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":\"unauthorized\"}");
            return;
        }
        chain.doFilter(req, res);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
