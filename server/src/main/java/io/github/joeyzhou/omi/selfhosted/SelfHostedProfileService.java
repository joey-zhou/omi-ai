package io.github.joeyzhou.omi.selfhosted;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.device.DeviceService;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.settings.RuntimeSettingsService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds the portable self-hosted integration profile exported by {@code GET /api/self-hosted/profile}
 * without exposing raw secrets.
 */
@Service
public class SelfHostedProfileService {

    public static final String SERVER_VERSION = "0.5.0";
    private static final String TOKEN_PLACEHOLDER = "<YOUR_LOCAL_JWT_TOKEN>";

    private final DeviceService deviceService;
    private final RuntimeSettingsService runtimeSettingsService;
    private final OmiProperties properties;
    private final ObjectMapper objectMapper;

    public SelfHostedProfileService(
            DeviceService deviceService,
            RuntimeSettingsService runtimeSettingsService,
            OmiProperties properties,
            ObjectMapper objectMapper) {
        this.deviceService = deviceService;
        this.runtimeSettingsService = runtimeSettingsService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public SelfHostedProfile exportProfile(AuthUser user, String rawProto, String rawHost, String defaultLanguage) {
        String httpBase = buildSafeHttpBase(rawProto, rawHost);
        String wsBase = httpBase.startsWith("https://")
                ? "wss://" + httpBase.substring("https://".length())
                : "ws://" + httpBase.substring("http://".length());
        String lang = DeviceService.normalizeLanguage(defaultLanguage, "zh");

        boolean webhookSecretSet = properties.getWebhook().getSecret() != null
                && !properties.getWebhook().getSecret().isBlank();
        RuntimeSettingsService.RuntimeSettingsView runtime = runtimeSettingsService.getMaskedView();
        List<DeviceService.DeviceProfile> devices = deviceService.listDevices(user.userId());

        Endpoints endpoints = new Endpoints(
                httpBase,
                wsBase + "/v4/listen?language=" + lang,
                wsBase + "/v1/custom-stt?language=" + lang,
                httpBase + "/v1/webhooks/omi/transcript",
                httpBase + "/v1/webhooks/omi/memory",
                httpBase + "/v1/sync/audio",
                httpBase + "/mcp",
                httpBase + "/v1/export/obsidian",
                httpBase + "/v1/conversations/{id}/summary/stream");

        AuthInfo auth = new AuthInfo(
                "bearer_jwt",
                "Authorization: Bearer " + TOKEN_PLACEHOLDER,
                "Authorization: Bearer " + TOKEN_PLACEHOLDER,
                webhookSecretSet,
                webhookSecretSet
                        ? "Bearer JWT header, or ?uid=" + user.username() + "&secret=<OMI_WEBHOOK_SECRET>"
                        : "Authorization: Bearer " + TOKEN_PLACEHOLDER + " (or ?token=" + TOKEN_PLACEHOLDER + ")");

        RuntimeSummary runtimeSummary = new RuntimeSummary(
                runtime.llmProvider(),
                runtime.llmModel(),
                runtime.asrProvider(),
                runtime.asrReady(),
                runtime.asrMode());

        List<String> wizardSteps = List.of(
                "Official Omi App Custom STT: paste customSttWsUrl and auth.customSttHeaderExample under Developer Settings -> Transcription -> Custom.",
                "Developer Webhooks: paste transcriptWebhookUrl and memoryWebhookUrl into Omi App Developer Webhooks with your JWT or configured OMI_WEBHOOK_SECRET.",
                "MCP Client: import copySnippets.mcpConfigJson into Claude Desktop, Cursor, Antigravity, or Cherry Studio.");

        Map<String, String> snippets = new LinkedHashMap<>();
        snippets.put("customSttEnv",
                "OMI_CUSTOM_STT_URL=" + endpoints.customSttWsUrl() + "\n"
                        + "OMI_AUTH_HEADER=\"" + auth.customSttHeaderExample() + "\"");
        snippets.put("curlWebhookTest",
                "curl -X POST \"" + endpoints.transcriptWebhookUrl() + "?session_id=smoke-1\" "
                        + "-H \"Authorization: Bearer " + TOKEN_PLACEHOLDER + "\" "
                        + "-H \"Content-Type: application/json\" "
                        + "-d '[{\"text\":\"Hello from self-hosted omi-ai\",\"speaker\":\"SPEAKER_00\",\"start\":0.0,\"end\":1.2}]'");
        snippets.put("mcpConfigJson", buildMcpConfigJson(endpoints.mcpUrl()));

        return new SelfHostedProfile(
                "1.0",
                SERVER_VERSION,
                Instant.now(),
                new ProfileUser(user.userId(), user.username(), user.displayName()),
                endpoints,
                auth,
                runtimeSummary,
                devices,
                wizardSteps,
                snippets);
    }

    /**
     * Sanitizes forwarded scheme/host headers so reverse-proxied nodes emit accurate URLs without header injection.
     */
    static String buildSafeHttpBase(String rawProto, String rawHost) {
        String proto = (rawProto != null && rawProto.trim().equalsIgnoreCase("https")) ? "https" : "http";
        String host = rawHost == null ? "" : rawHost.split("[,\\r\\n]")[0].trim();
        if (host.isBlank() || !host.matches("^(\\[[0-9a-fA-F:]+]|[A-Za-z0-9.-]+)(:[0-9]{1,5})?$")) {
            host = "localhost:8080";
        }
        return proto + "://" + host;
    }

    private String buildMcpConfigJson(String mcpUrl) {
        Map<String, Object> doc = Map.of(
                "mcpServers", Map.of(
                        "omi-ai-memory", Map.of(
                                "type", "http",
                                "url", mcpUrl,
                                "headers", Map.of("Authorization", "Bearer " + TOKEN_PLACEHOLDER))));
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(doc);
        } catch (RuntimeException ex) {
            return "{}";
        }
    }

    public record SelfHostedProfile(
            String schemaVersion,
            String serverVersion,
            Instant generatedAt,
            ProfileUser user,
            Endpoints endpoints,
            AuthInfo auth,
            RuntimeSummary runtime,
            List<DeviceService.DeviceProfile> devices,
            List<String> wizardSteps,
            Map<String, String> copySnippets) {
    }

    public record ProfileUser(long userId, String username, String displayName) {
    }

    public record Endpoints(
            String apiBaseUrl,
            String listenWsUrl,
            String customSttWsUrl,
            String transcriptWebhookUrl,
            String memoryWebhookUrl,
            String offlineSyncUrl,
            String mcpUrl,
            String obsidianExportUrl,
            String summaryStreamUrlTemplate) {
    }

    public record AuthInfo(
            String type,
            String headerExample,
            String customSttHeaderExample,
            boolean webhookSecretConfigured,
            String webhookAuthHint) {
    }

    public record RuntimeSummary(
            String llmProvider,
            String llmModel,
            String asrProvider,
            boolean asrReady,
            String asrMode) {
    }
}
