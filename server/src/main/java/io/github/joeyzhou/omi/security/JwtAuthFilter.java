package io.github.joeyzhou.omi.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces local JWT authentication on protected {@code /v1/**} endpoints and populates {@link AuthContext}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtTokenService jwtTokenService;

    public JwtAuthFilter(JwtTokenService jwtTokenService) {
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        // WebSocket /v1/custom-stt authenticates in OmiHandshakeInterceptor; Omi App webhooks accept JWT or uid+secret.
        if (path.equals("/v1/custom-stt") || path.startsWith("/v1/webhooks/omi/")) {
            return true;
        }
        return !path.startsWith("/v1/")
                && !path.equals("/api/self-hosted")
                && !path.startsWith("/api/self-hosted/")
                && !path.equals("/mcp")
                && !path.startsWith("/mcp/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String token = extractToken(request);
        Optional<AuthUser> user = jwtTokenService.verify(token);
        if (user.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Unauthorized: missing or invalid bearer token\"}");
            return;
        }
        try {
            AuthContext.set(user.get());
            filterChain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    private String extractToken(HttpServletRequest request) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authHeader.substring(7).trim();
        }
        String queryToken = request.getParameter("token");
        return queryToken == null ? "" : queryToken.trim();
    }
}
