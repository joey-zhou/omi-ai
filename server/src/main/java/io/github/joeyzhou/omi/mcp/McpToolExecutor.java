package io.github.joeyzhou.omi.mcp;

import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Executes standard Model Context Protocol (MCP 2025-03-26) JSON-RPC 2.0 requests against
 * user-isolated and team-space-scoped voice memories, conversations, and action items.
 */
@Service
public class McpToolExecutor {

    public static final String PROTOCOL_VERSION = "2025-03-26";

    private final ConversationLifecycleService lifecycleService;
    private final MemoryRepository memoryRepository;
    private final TeamSpaceService teamSpaceService;
    private final ObjectMapper objectMapper;

    public McpToolExecutor(
            ConversationLifecycleService lifecycleService,
            MemoryRepository memoryRepository,
            TeamSpaceService teamSpaceService,
            ObjectMapper objectMapper) {
        this.lifecycleService = lifecycleService;
        this.memoryRepository = memoryRepository;
        this.teamSpaceService = teamSpaceService;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> handleRpc(AuthUser user, JsonNode request) {
        Object id = extractId(request.get("id"));
        String method = request.path("method").asText("");
        JsonNode params = request.path("params");

        try {
            return switch (method) {
                case "initialize" -> ok(id, Map.of(
                        "protocolVersion", PROTOCOL_VERSION,
                        "capabilities", Map.of("tools", Map.of("listChanged", false)),
                        "serverInfo", Map.of("name", "omi-ai-memory-mcp", "version", "0.3.0")));
                case "ping" -> ok(id, Map.of());
                case "tools/list" -> ok(id, Map.of("tools", toolDefinitions()));
                case "tools/call" -> executeTool(id, user, params);
                default -> error(id, -32601, "Method not found: " + method);
            };
        } catch (IllegalArgumentException ex) {
            return error(id, -32602, ex.getMessage());
        } catch (RuntimeException ex) {
            return ok(id, Map.of(
                    "isError", true,
                    "content", List.of(Map.of("type", "text", "text", "Error: " + ex.getMessage()))));
        }
    }

    private Map<String, Object> executeTool(Object id, AuthUser user, JsonNode params) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        Long spaceId = nullableLong(args, "space_id");

        Object resultObj = switch (name) {
            case "search_memories" -> {
                String query = args.path("query").asText("").trim();
                int limit = clamp(args.path("limit").asInt(10), 1, 30);
                yield lifecycleService.listOrSearchMemories(user.userId(), spaceId, query, limit);
            }
            case "list_conversations" -> {
                if (spaceId != null) {
                    teamSpaceService.requireRead(user.userId(), spaceId);
                }
                String date = nullableText(args, "date");
                String keyword = nullableText(args, "keyword");
                int limit = clamp(args.path("limit").asInt(20), 1, 50);
                yield memoryRepository.listConversationsFiltered(user.userId(), spaceId, date, null, keyword, limit, 0);
            }
            case "get_conversation" -> {
                long convId = args.path("conversation_id").asLong(-1L);
                if (convId <= 0) {
                    throw new IllegalArgumentException("conversation_id must be a positive integer");
                }
                yield teamSpaceService.findReadableConversation(user.userId(), convId)
                        .orElseThrow(() -> new IllegalArgumentException("Conversation not found: " + convId));
            }
            case "list_action_items" -> {
                if (spaceId != null) {
                    teamSpaceService.requireRead(user.userId(), spaceId);
                }
                boolean onlyOpen = !args.has("only_open") || args.path("only_open").asBoolean(true);
                int limit = clamp(args.path("limit").asInt(30), 1, 100);
                yield memoryRepository.listActionItemsForScope(user.userId(), spaceId, onlyOpen, limit);
            }
            case "ask_memories" -> {
                String question = args.path("question").asText("").trim();
                if (question.isBlank()) {
                    throw new IllegalArgumentException("question must not be blank");
                }
                int limit = clamp(args.path("limit").asInt(5), 1, 15);
                yield lifecycleService.askMemories(user.userId(), spaceId, question, limit);
            }
            default -> throw new IllegalArgumentException("Unknown MCP tool: " + name);
        };

        String serialized = objectMapper.writeValueAsString(resultObj);
        return ok(id, Map.of(
                "isError", false,
                "content", List.of(Map.of("type", "text", "text", serialized))));
    }

    public static List<Map<String, Object>> toolDefinitions() {
        return List.of(
                toolSchema(
                        "search_memories",
                        "Semantic vector search across personal or team voice transcripts, PDF attachments, and Omi Glass frames in local Qdrant.",
                        Map.of(
                                "query", Map.of("type", "string", "description", "Semantic search query"),
                                "space_id", Map.of("type", "integer", "description", "Optional shared team space ID"),
                                "limit", Map.of("type", "integer", "description", "Max results (1-30, default 10)")),
                        List.of("query")),
                toolSchema(
                        "list_conversations",
                        "List recent recorded conversations filtered by optional team space, date (YYYY-MM-DD), or keyword.",
                        Map.of(
                                "space_id", Map.of("type", "integer", "description", "Optional shared team space ID"),
                                "date", Map.of("type", "string", "description", "Optional date filter YYYY-MM-DD"),
                                "keyword", Map.of("type", "string", "description", "Optional title/summary keyword"),
                                "limit", Map.of("type", "integer", "description", "Max conversations (1-50, default 20)")),
                        List.of()),
                toolSchema(
                        "get_conversation",
                        "Fetch full details of a conversation including speaker-labeled segments, 360-degree DOA angles, summary, and action items.",
                        Map.of(
                                "conversation_id", Map.of("type", "integer", "description", "Conversation numeric ID")),
                        List.of("conversation_id")),
                toolSchema(
                        "list_action_items",
                        "List extracted action items across conversations (defaults to open/unchecked items).",
                        Map.of(
                                "space_id", Map.of("type", "integer", "description", "Optional shared team space ID"),
                                "only_open", Map.of("type", "boolean", "description", "Return only unchecked items (default true)"),
                                "limit", Map.of("type", "integer", "description", "Max items (1-100, default 30)")),
                        List.of()),
                toolSchema(
                        "ask_memories",
                        "Ask a natural-language question answered via Qdrant retrieval over personal or shared team voice memories.",
                        Map.of(
                                "question", Map.of("type", "string", "description", "Question to ask the memory store"),
                                "space_id", Map.of("type", "integer", "description", "Optional shared team space ID"),
                                "limit", Map.of("type", "integer", "description", "Top-K memory snippets (1-15, default 5)")),
                        List.of("question")));
    }

    private static Map<String, Object> toolSchema(
            String name,
            String description,
            Map<String, Object> properties,
            List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return Map.of("name", name, "description", description, "inputSchema", schema);
    }

    private static Map<String, Object> ok(Object id, Object result) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("error", Map.of("code", code, "message", message));
        return resp;
    }

    private static Object extractId(JsonNode idNode) {
        if (idNode == null || idNode.isNull()) {
            return null;
        }
        if (idNode.isNumber()) {
            return idNode.asLong();
        }
        return idNode.asText();
    }

    private static Long nullableLong(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.path(field).isNull()) {
            return null;
        }
        long v = node.path(field).asLong(0L);
        return v > 0 ? v : null;
    }

    private static String nullableText(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.path(field).isNull()) {
            return null;
        }
        String s = node.path(field).asText("").trim();
        return s.isEmpty() ? null : s;
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
