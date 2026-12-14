package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.security.JwtTokenService;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Authenticates {@code WS /v4/listen} handshakes via {@code Authorization: Bearer <jwt>} or query {@code token},
 * and parses Omi stream parameters into WebSocket session attributes.
 */
@Component
public class OmiHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_AUTH_USER = "omi.authUser";
    public static final String ATTR_QUERY_PARAMS = "omi.queryParams";

    private final JwtTokenService jwtTokenService;

    public OmiHandshakeInterceptor(JwtTokenService jwtTokenService) {
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
        Map<String, String> params = parseQuery(request.getURI());
        String token = extractBearerToken(request.getHeaders());
        if (token.isBlank()) {
            token = params.getOrDefault("token", "");
        }
        Optional<AuthUser> user = jwtTokenService.verify(token);
        if (user.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(ATTR_AUTH_USER, user.get());
        attributes.put(ATTR_QUERY_PARAMS, params);
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception) {
        // No post-handshake action required.
    }

    private String extractBearerToken(HttpHeaders headers) {
        List<String> authHeaders = headers.get(HttpHeaders.AUTHORIZATION);
        if (authHeaders == null) {
            return "";
        }
        for (String header : authHeaders) {
            if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                return header.substring(7).trim();
            }
        }
        return "";
    }

    private Map<String, String> parseQuery(URI uri) {
        Map<String, String> result = new HashMap<>();
        String query = uri.getRawQuery();
        if (query == null || query.isBlank()) {
            return result;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String val = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                result.put(key, val);
            }
        }
        return result;
    }
}
