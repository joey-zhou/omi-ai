package io.github.joeyzhou.omi.settings;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.config.OmiProperties;
import jakarta.annotation.PostConstruct;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/**
 * Persists and hot-applies runtime LLM and ASR provider settings directly into {@link OmiProperties}
 * so self-hosters can switch providers or rotate keys from the Web UI without restarting Docker.
 */
@Service
public class RuntimeSettingsService {

    private static final Logger log = LoggerFactory.getLogger(RuntimeSettingsService.class);

    private final JdbcTemplate jdbcTemplate;
    private final OmiProperties properties;
    private final AsrRouter asrRouter;
    private final RestClient restClient;

    public RuntimeSettingsService(
            JdbcTemplate jdbcTemplate,
            OmiProperties properties,
            AsrRouter asrRouter,
            RestClient.Builder restClientBuilder) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.asrRouter = asrRouter;
        this.restClient = restClientBuilder.build();
    }

    @PostConstruct
    public void loadPersistedOverrides() {
        try {
            Map<String, String> stored = new LinkedHashMap<>();
            jdbcTemplate.query(
                    "SELECT setting_key, setting_value FROM omi_runtime_setting",
                    rs -> {
                        stored.put(rs.getString("setting_key"), rs.getString("setting_value"));
                    });
            if (!stored.isEmpty()) {
                applyToProperties(stored);
                log.info("Loaded {} persisted runtime setting override(s)", stored.size());
            }
        } catch (RuntimeException ex) {
            log.debug("Runtime settings table unavailable during bootstrap: {}", ex.getMessage());
        }
    }

    public synchronized RuntimeSettingsView getMaskedView() {
        OmiProperties.Llm llm = properties.getLlm();
        OmiProperties.Asr asr = properties.getAsr();
        AsrRouter.AsrStatus asrStatus = asrRouter.inspectStatus();
        return new RuntimeSettingsView(
                llm.getProvider(),
                llm.getBaseUrl(),
                llm.getModel(),
                maskSecret(llm.getApiKey()),
                hasSecret(llm.getApiKey()),
                asr.getProvider(),
                asr.getBaseUrl(),
                asr.getModel(),
                maskSecret(asr.getApiKey()),
                hasSecret(asr.getApiKey()),
                asrStatus.ready(),
                asrStatus.mode(),
                asrStatus.message());
    }

    public synchronized RuntimeSettingsView update(RuntimeSettingsUpdate req) {
        Map<String, String> updates = new LinkedHashMap<>();
        if (req.llmProvider() != null) {
            updates.put("llm.provider", req.llmProvider().trim());
        }
        if (req.llmBaseUrl() != null) {
            updates.put("llm.baseUrl", req.llmBaseUrl().trim());
        }
        if (req.llmModel() != null) {
            updates.put("llm.model", req.llmModel().trim());
        }
        if (req.llmApiKey() != null && !req.llmApiKey().contains("****")) {
            updates.put("llm.apiKey", req.llmApiKey().trim());
        }
        if (req.asrProvider() != null) {
            updates.put("asr.provider", req.asrProvider().trim());
        }
        if (req.asrBaseUrl() != null) {
            updates.put("asr.baseUrl", req.asrBaseUrl().trim());
        }
        if (req.asrModel() != null) {
            updates.put("asr.model", req.asrModel().trim());
        }
        if (req.asrApiKey() != null && !req.asrApiKey().contains("****")) {
            updates.put("asr.apiKey", req.asrApiKey().trim());
        }

        for (Map.Entry<String, String> entry : updates.entrySet()) {
            jdbcTemplate.update(
                    """
                    INSERT INTO omi_runtime_setting (setting_key, setting_value)
                    VALUES (?, ?)
                    ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value)
                    """,
                    entry.getKey(),
                    entry.getValue());
        }
        applyToProperties(updates);
        log.info("Hot-updated {} runtime LLM/ASR setting(s)", updates.size());
        return getMaskedView();
    }

    public ProbeResult testLlmConnection() {
        OmiProperties.Llm llm = properties.getLlm();
        boolean ollama = "ollama".equalsIgnoreCase(llm.getProvider());
        if (!ollama && !hasSecret(llm.getApiKey())) {
            return new ProbeResult(true, 200, 0L, "当前未配置云端 LLM Key，运行于纯本地规则回退模式");
        }
        String base = llm.getBaseUrl() == null || llm.getBaseUrl().isBlank()
                ? "https://api.openai.com/v1"
                : llm.getBaseUrl().replaceAll("/+$", "");
        long start = System.currentTimeMillis();
        try {
            RestClient.RequestHeadersSpec<?> req = restClient.get()
                    .uri(base + "/models")
                    .accept(MediaType.APPLICATION_JSON);
            if (hasSecret(llm.getApiKey())) {
                req = req.header(HttpHeaders.AUTHORIZATION, "Bearer " + llm.getApiKey());
            }
            int code = req.retrieve().toBodilessEntity().getStatusCode().value();
            return new ProbeResult(true, code, System.currentTimeMillis() - start, "LLM 端点连通正常");
        } catch (RuntimeException ex) {
            return new ProbeResult(false, 0, System.currentTimeMillis() - start, ex.getMessage());
        }
    }

    private void applyToProperties(Map<String, String> map) {
        if (map.containsKey("llm.provider")) properties.getLlm().setProvider(map.get("llm.provider"));
        if (map.containsKey("llm.baseUrl")) properties.getLlm().setBaseUrl(map.get("llm.baseUrl"));
        if (map.containsKey("llm.model")) properties.getLlm().setModel(map.get("llm.model"));
        if (map.containsKey("llm.apiKey")) properties.getLlm().setApiKey(map.get("llm.apiKey"));
        if (map.containsKey("asr.provider")) properties.getAsr().setProvider(map.get("asr.provider"));
        if (map.containsKey("asr.baseUrl")) properties.getAsr().setBaseUrl(map.get("asr.baseUrl"));
        if (map.containsKey("asr.model")) properties.getAsr().setModel(map.get("asr.model"));
        if (map.containsKey("asr.apiKey")) properties.getAsr().setApiKey(map.get("asr.apiKey"));
    }

    private static boolean hasSecret(String key) {
        return key != null && !key.isBlank() && !"disabled".equalsIgnoreCase(key.trim());
    }

    static String maskSecret(String key) {
        if (!hasSecret(key)) {
            return "";
        }
        String k = key.trim();
        if (k.length() <= 8) {
            return "****";
        }
        return k.substring(0, 4) + "****" + k.substring(k.length() - 4);
    }

    public record RuntimeSettingsView(
            String llmProvider,
            String llmBaseUrl,
            String llmModel,
            String llmApiKeyMasked,
            boolean llmConfigured,
            String asrProvider,
            String asrBaseUrl,
            String asrModel,
            String asrApiKeyMasked,
            boolean asrConfigured,
            boolean asrReady,
            String asrMode,
            String asrStatusMessage) {
    }

    public record RuntimeSettingsUpdate(
            String llmProvider,
            String llmBaseUrl,
            String llmModel,
            String llmApiKey,
            String asrProvider,
            String asrBaseUrl,
            String asrModel,
            String asrApiKey) {
    }

    public record ProbeResult(boolean ok, int httpStatus, long elapsedMs, String message) {
    }
}
