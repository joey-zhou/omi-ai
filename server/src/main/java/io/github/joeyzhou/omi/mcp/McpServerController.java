package io.github.joeyzhou.omi.mcp;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Streamable HTTP Model Context Protocol (MCP) JSON-RPC 2.0 endpoint at {@code POST /mcp}.
 * Compatible with Claude Desktop, Cursor, Antigravity, Cherry Studio, and any MCP HTTP client.
 */
@RestController
public class McpServerController {

    private final McpToolExecutor executor;

    public McpServerController(McpToolExecutor executor) {
        this.executor = executor;
    }

    @PostMapping(value = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handleMcp(@RequestBody JsonNode payload) {
        AuthUser user = AuthContext.requireUser();
        String method = payload.path("method").asText("");
        if (method.startsWith("notifications/") || !payload.has("id")) {
            return ResponseEntity.accepted().build();
        }
        return ResponseEntity.ok(executor.handleRpc(user, payload));
    }
}
