package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.security.AuthUser;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Official BasedHardware/omi App Developer Webhook receiver endpoints.
 */
@RestController
@RequestMapping("/v1/webhooks/omi")
public class OmiWebhookController {

    private final OmiWebhookService webhookService;

    public OmiWebhookController(OmiWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping("/transcript")
    public OmiWebhookService.TranscriptWebhookResponse receiveTranscript(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = "X-Omi-Webhook-Secret", required = false) String secretHeader,
            @RequestParam(value = "token", required = false) String queryToken,
            @RequestParam(value = "secret", required = false) String querySecret,
            @RequestParam(value = "uid", required = false) String queryUid,
            @RequestParam(value = "session_id", required = false) String querySessionId,
            @RequestBody JsonNode payload) {
        String uid = resolveUid(queryUid, payload);
        AuthUser user = webhookService.authenticate(authHeader, apiKeyHeader, queryToken, secretHeader, querySecret, uid);
        return webhookService.ingestTranscript(user, querySessionId, payload);
    }

    @PostMapping("/memory")
    public OmiWebhookService.MemoryWebhookResponse receiveMemory(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = "X-Omi-Webhook-Secret", required = false) String secretHeader,
            @RequestParam(value = "token", required = false) String queryToken,
            @RequestParam(value = "secret", required = false) String querySecret,
            @RequestParam(value = "uid", required = false) String queryUid,
            @RequestParam(value = "session_id", required = false) String querySessionId,
            @RequestBody JsonNode payload) {
        String uid = resolveUid(queryUid, payload);
        AuthUser user = webhookService.authenticate(authHeader, apiKeyHeader, queryToken, secretHeader, querySecret, uid);
        return webhookService.ingestMemory(user, querySessionId, payload);
    }

    private static String resolveUid(String queryUid, JsonNode payload) {
        if (queryUid != null && !queryUid.isBlank()) {
            return queryUid.trim();
        }
        if (payload != null && payload.isObject()) {
            String bodyUid = payload.path("uid").asText("");
            if (!bodyUid.isBlank()) {
                return bodyUid.trim();
            }
        }
        return null;
    }
}
