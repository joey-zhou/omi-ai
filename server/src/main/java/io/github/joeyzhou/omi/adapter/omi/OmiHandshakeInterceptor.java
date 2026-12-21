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
 * Authenticates {@code WS /v4/listen} and {@code WS /v1/custom-stt} handshakes via
 * {@code Authorization: Bearer|Token <jwt>}, {@code X-API-Key}, or query {@code token}/{@code api_key},
 * and parses stream parameters into WebSocket session attributes.
 */
@Component
public class OmiHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_AUTH_USER = "omi.authUser";
    public static final String ATTR_QUERY_PARAMS = "omi.queryParams";
    public static final String ATTR_REQUEST_PATH = "omi.requestPath";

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
        String token = extractAuthToken(request.getHeaders());
        if (token.isBlank()) {
            token = params.getOrDefault("token", params.getOrDefault("api_key", ""));
        }
        Optional<AuthUser> user = jwtTokenService.verify(token);
        if (user.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(ATTR_AUTH_USER, user.get());
        attributes.put(ATTR_QUERY_PARAMS, params);
        attributes.put(ATTR_REQUEST_PATH, request.getURI().getPath() == null ? "" : request.getURI().getPath());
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

    private String extractAuthToken(HttpHeaders headers) {
        List<String> authHeaders = headers.get(HttpHeaders.AUTHORIZATION);
        if (authHeaders != null) {
            for (String header : authHeaders) {
                if (header == null) {
                    continue;
                }
                if (header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                    return header.substring(7).trim();
                }
                if (header.regionMatches(true, 0, "Token ", 0, 6)) {
                    return header.substring(6).trim();
                }
            }
        }
        String apiKey = headers.getFirst("X-API-Key");
        return apiKey == null ? "" : apiKey.trim();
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
