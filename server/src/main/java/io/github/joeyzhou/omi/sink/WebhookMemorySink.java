package io.github.joeyzhou.omi.sink;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.webhook.WebhookCardFormatter;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * External memory webhook sink with SSRF protection (redirect-disabled + pre-flight DNS validation),
 * HMAC-SHA256 signing, and exponential-backoff retries for transient failures (5xx / 429 / IO).
 */
@Component
public class WebhookMemorySink implements MemorySink {

    public static final String TYPE = "webhook";
    private static final Logger log = LoggerFactory.getLogger(WebhookMemorySink.class);

    private final SsrfGuard ssrfGuard;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final long requestTimeoutMs;
    private final long backoffBaseMs;

    @Autowired
    public WebhookMemorySink(OmiProperties properties, ObjectMapper objectMapper) {
        this(
                new SsrfGuard(properties.getMemorySink().isAllowPrivateUrls()),
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(Math.max(1_000, properties.getMemorySink().getConnectTimeoutMs())))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                objectMapper,
                Math.max(1_000, properties.getMemorySink().getRequestTimeoutMs()),
                500L);
    }

    WebhookMemorySink(
            SsrfGuard ssrfGuard,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            long requestTimeoutMs,
            long backoffBaseMs) {
        this.ssrfGuard = ssrfGuard;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.requestTimeoutMs = requestTimeoutMs;
        this.backoffBaseMs = backoffBaseMs;
    }

    @Override
    public String sinkType() {
        return TYPE;
    }

    public void validateEndpoint(String endpointUrl) {
        ssrfGuard.validate(endpointUrl);
    }

    @Override
    public boolean matches(MemorySinkRecord rule, MemorySinkEvent event) {
        return ObsidianVaultMemorySink.matchesRule(rule, event);
    }

    @Override
    public SinkDeliveryResult deliver(MemorySinkRecord rule, MemorySinkEvent event) {
        int maxAttempts = Math.max(1, Math.min(rule.maxRetries(), 5));
        byte[] jsonBytes;
        try {
            jsonBytes = objectMapper.writeValueAsString(buildPayload(rule, event)).getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException ex) {
            return new SinkDeliveryResult(false, 0, 0, "FAILED", "Failed to serialize payload");
        }

        int lastStatus = 0;
        String lastError = "Unknown error";

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            URI targetUri;
            try {
                // Re-validate immediately prior to every attempt to defend against DNS rebinding.
                targetUri = ssrfGuard.validate(rule.endpointUrl());
            } catch (IllegalArgumentException ex) {
                return new SinkDeliveryResult(false, attempt, 0, "BLOCKED_SSRF", ex.getMessage());
            }

            try {
                HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(targetUri)
                        .timeout(Duration.ofMillis(requestTimeoutMs))
                        .header("Content-Type", "application/json")
                        .header("X-Omi-Event", "memory.completed")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(jsonBytes));
                if (rule.secret() != null && !rule.secret().isBlank()) {
                    reqBuilder.header(
                            "X-Omi-Signature",
                            WebhookCardFormatter.computeGenericSignature(jsonBytes, rule.secret()));
                }

                HttpResponse<String> resp = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
                lastStatus = resp.statusCode();
                if (lastStatus >= 200 && lastStatus < 300) {
                    return new SinkDeliveryResult(true, attempt, lastStatus, "DELIVERED", "HTTP " + lastStatus);
                }
                if (lastStatus >= 300 && lastStatus < 400) {
                    return new SinkDeliveryResult(
                            false, attempt, lastStatus, "BLOCKED_REDIRECT", "Redirects disabled for SSRF safety");
                }
                lastError = "HTTP " + lastStatus;
                if (lastStatus != 429 && lastStatus < 500) {
                    return new SinkDeliveryResult(false, attempt, lastStatus, "FAILED", lastError);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return new SinkDeliveryResult(false, attempt, lastStatus, "FAILED", "Interrupted");
            } catch (IOException | RuntimeException ex) {
                lastError = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            }

            if (attempt < maxAttempts && backoffBaseMs > 0L) {
                sleepBackoff(backoffBaseMs * (1L << (attempt - 1)));
            }
        }

        log.warn("Memory webhook sink id={} failed after {} attempt(s): {}", rule.id(), maxAttempts, lastError);
        return new SinkDeliveryResult(false, maxAttempts, lastStatus, "FAILED", lastError);
    }

    private Map<String, Object> buildPayload(MemorySinkRecord rule, MemorySinkEvent event) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", "omi.memory.completed");
        payload.put("conversation_id", event.conversationId());
        payload.put("space_id", event.spaceId());
        payload.put("device_uid", event.deviceUid());
        payload.put("device_name", event.deviceDisplayName());
        payload.put("source", event.source());
        payload.put("language", event.language());
        payload.put("title", event.title());
        payload.put("summary", event.summary());
        payload.put("duration_ms", event.durationMs());
        payload.put("started_at", event.startedAt() == null ? null : event.startedAt().toString());
        payload.put("ended_at", event.endedAt() == null ? null : event.endedAt().toString());
        payload.put("tags", event.tags() == null ? List.of() : event.tags());
        payload.put("action_items", event.actionItems().stream()
                .map(item -> Map.of(
                        "description", item.description(),
                        "completed", item.completed()))
                .toList());
        if (rule.includeTranscript()) {
            payload.put("segments", event.segments().stream()
                    .map(seg -> Map.of(
                            "speaker", seg.speakerLabel(),
                            "text", seg.text(),
                            "start_ms", seg.startMs(),
                            "end_ms", seg.endMs()))
                    .toList());
        }
        return payload;
    }

    private static void sleepBackoff(long delayMs) {
        try {
            Thread.sleep(Math.min(delayMs, 5_000L));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
