package io.github.joeyzhou.omi.webhook;

import io.github.joeyzhou.omi.space.TeamSpaceService;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages webhook subscriptions and delivers formatted meeting/action-item cards asynchronously on virtual threads.
 */
@Service
public class WebhookDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(WebhookDeliveryService.class);
    private static final Set<String> PLATFORMS = Set.of("wecom", "feishu", "dingtalk", "slack", "generic");

    private final WebhookRepository webhookRepository;
    private final TeamSpaceService teamSpaceService;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final ExecutorService dispatcher = Executors.newVirtualThreadPerTaskExecutor();

    public WebhookDeliveryService(
            WebhookRepository webhookRepository,
            TeamSpaceService teamSpaceService,
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper) {
        this.webhookRepository = webhookRepository;
        this.teamSpaceService = teamSpaceService;
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
    }

    public List<WebhookRepository.WebhookRecord> list(long userId, Long spaceId) {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        return webhookRepository.listForUser(userId, spaceId);
    }

    public WebhookRepository.WebhookRecord create(
            long userId,
            Long spaceId,
            String name,
            String rawPlatform,
            String endpointUrl,
            String secret) {
        if (spaceId != null) {
            teamSpaceService.requireEdit(userId, spaceId);
        }
        String platform = rawPlatform == null ? "" : rawPlatform.trim().toLowerCase(Locale.ROOT);
        if (!PLATFORMS.contains(platform)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported webhook platform: " + rawPlatform);
        }
        if (endpointUrl == null || (!endpointUrl.startsWith("http://") && !endpointUrl.startsWith("https://"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook URL must start with http:// or https://");
        }
        return webhookRepository.create(userId, spaceId, name.trim(), platform, endpointUrl.trim(), secret);
    }

    public void delete(long userId, long webhookId) {
        WebhookRepository.WebhookRecord record = requireManageable(userId, webhookId);
        webhookRepository.deleteById(record.id());
    }

    public DeliveryResult sendTest(long userId, long webhookId) {
        WebhookRepository.WebhookRecord target = requireManageable(userId, webhookId);
        WebhookCardFormatter.CardPayload sample = new WebhookCardFormatter.CardPayload(
                0L,
                "Omi AI Webhook 连通性测试",
                "这是一条来自自托管 omi-ai 节点的测试卡片，说明企微/飞书/钉钉/Slack 推送已就绪。",
                "omi-ai-workspace",
                List.of("确认会议纪要与待办卡片正常送达", "按需开启会议室空间自动推送"));
        return deliverSingle(target, sample);
    }

    public void dispatchConversationAsync(long userId, Long spaceId, WebhookCardFormatter.CardPayload card) {
        List<WebhookRepository.WebhookRecord> targets = webhookRepository.findEnabledTargets(userId, spaceId);
        if (targets.isEmpty()) {
            return;
        }
        for (WebhookRepository.WebhookRecord target : targets) {
            dispatcher.submit(() -> deliverSingle(target, card));
        }
    }

    private DeliveryResult deliverSingle(WebhookRepository.WebhookRecord target, WebhookCardFormatter.CardPayload card) {
        long start = System.currentTimeMillis();
        try {
            long epochSec = Instant.now().getEpochSecond();
            Map<String, Object> payload = WebhookCardFormatter.formatPayload(
                    target.platform(), card, target.secret(), epochSec);
            byte[] jsonBytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);

            RestClient.RequestBodySpec spec = restClient.post()
                    .uri(target.endpointUrl())
                    .contentType(MediaType.APPLICATION_JSON);
            if (target.secret() != null && !target.secret().isBlank() && "generic".equals(target.platform())) {
                spec = spec.header("X-Omi-Signature", WebhookCardFormatter.computeGenericSignature(jsonBytes, target.secret()));
            }
            ResponseEntity<String> resp = spec.body(jsonBytes).retrieve().toEntity(String.class);
            long elapsed = System.currentTimeMillis() - start;
            log.info("Delivered webhook id={} platform={} status={} elapsedMs={}",
                    target.id(), target.platform(), resp.getStatusCode().value(), elapsed);
            return new DeliveryResult(true, resp.getStatusCode().value(), elapsed, "Delivered");
        } catch (RuntimeException ex) {
            long elapsed = System.currentTimeMillis() - start;
            log.warn("Webhook delivery failed for id={} platform={}: {}",
                    target.id(), target.platform(), ex.getMessage());
            return new DeliveryResult(false, 0, elapsed, ex.getMessage());
        }
    }

    private WebhookRepository.WebhookRecord requireManageable(long userId, long webhookId) {
        WebhookRepository.WebhookRecord record = webhookRepository.findById(webhookId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Webhook not found"));
        if (record.userId() == userId) {
            return record;
        }
        if (record.spaceId() != null) {
            teamSpaceService.requireEdit(userId, record.spaceId());
            return record;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No permission to manage webhook");
    }

    @PreDestroy
    public void shutdown() {
        dispatcher.shutdown();
    }

    public record DeliveryResult(boolean delivered, int httpStatus, long elapsedMs, String message) {
    }
}
