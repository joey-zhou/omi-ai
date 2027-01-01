package io.github.joeyzhou.omi.sink;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.device.DeviceService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Coordinates Memory Sink CRUD and rule-based async dispatching across registered {@link MemorySink} plugins.
 */
@Service
public class MemorySinkDispatcher {

    private static final Logger log = LoggerFactory.getLogger(MemorySinkDispatcher.class);
    private static final Set<String> SUPPORTED_TYPES = Set.of(WebhookMemorySink.TYPE, ObsidianVaultMemorySink.TYPE);

    private final MemorySinkRepository sinkRepository;
    private final MemoryRepository memoryRepository;
    private final DeviceService deviceService;
    private final WebhookMemorySink webhookSink;
    private final Map<String, MemorySink> sinkByType;
    private final OmiProperties properties;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public MemorySinkDispatcher(
            MemorySinkRepository sinkRepository,
            MemoryRepository memoryRepository,
            DeviceService deviceService,
            WebhookMemorySink webhookSink,
            List<MemorySink> sinks,
            OmiProperties properties) {
        this.sinkRepository = sinkRepository;
        this.memoryRepository = memoryRepository;
        this.deviceService = deviceService;
        this.webhookSink = webhookSink;
        this.sinkByType = sinks.stream().collect(Collectors.toMap(MemorySink::sinkType, Function.identity()));
        this.properties = properties;
    }

    public List<MemorySink.MemorySinkRecord> list(long userId, Long spaceId) {
        return sinkRepository.listForScope(userId, spaceId);
    }

    public MemorySink.MemorySinkRecord create(long userId, CreateSinkRequest req) {
        String type = req.sinkType() == null ? "" : req.sinkType().trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported sink type: " + req.sinkType());
        }
        String endpointUrl = req.endpointUrl() == null ? null : req.endpointUrl().trim();
        if (WebhookMemorySink.TYPE.equals(type)) {
            try {
                webhookSink.validateEndpoint(endpointUrl);
            } catch (IllegalArgumentException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
            }
        }
        int retries = req.maxRetries() == null ? properties.getMemorySink().getMaxRetries() : req.maxRetries();
        return sinkRepository.create(
                userId,
                req.spaceId(),
                req.name().trim(),
                type,
                endpointUrl,
                req.secret(),
                req.matchDeviceUid(),
                req.matchTag(),
                req.minSegments() == null ? 0 : req.minSegments(),
                Boolean.TRUE.equals(req.includeTranscript()),
                Math.max(1, Math.min(retries, 5)));
    }

    public MemorySink.MemorySinkRecord setEnabled(long userId, long sinkId, boolean enabled) {
        MemorySink.MemorySinkRecord existing = requireOwned(userId, sinkId);
        sinkRepository.updateEnabled(existing.id(), enabled);
        return sinkRepository.findById(existing.id()).orElse(existing);
    }

    public void delete(long userId, long sinkId) {
        MemorySink.MemorySinkRecord existing = requireOwned(userId, sinkId);
        sinkRepository.deleteById(existing.id());
    }

    public MemorySink.SinkDeliveryResult sendTest(long userId, long sinkId) {
        MemorySink.MemorySinkRecord rule = requireOwned(userId, sinkId);
        MemorySink sink = resolveSink(rule.sinkType());
        MemorySink.MemorySinkEvent sample = new MemorySink.MemorySinkEvent(
                0L,
                userId,
                rule.spaceId(),
                "omi-test-pendant",
                "办公吊坠（测试）",
                "memory_sink_test",
                "zh",
                "Omi AI Memory Sink 连通性测试",
                "外部记忆导出通道校验成功。",
                Instant.now(),
                Instant.now(),
                5_000L,
                List.of("测试", "随身录音"),
                List.of(new MemoryModels.ActionItem(0L, 0L, "确认外部 Webhook 签名校验", false, null)),
                List.of(new MemoryModels.TranscriptSegment(0L, 0L, 0, null, "Owner", true, "这是一条测试转写。", 0L, 5_000L)));
        MemorySink.SinkDeliveryResult result = sink.deliver(rule, sample);
        sinkRepository.recordDeliveryStatus(rule.id(), result.status(), result.delivered() ? null : result.message());
        return result;
    }

    public MemorySink.SinkDeliveryResult dispatchConversationToSink(long userId, long sinkId, long conversationId) {
        MemorySink.MemorySinkRecord rule = requireOwned(userId, sinkId);
        MemoryModels.ConversationDetail detail = memoryRepository.findConversationDetailById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
        MemorySink.MemorySinkEvent event = toEvent(detail);
        MemorySink.SinkDeliveryResult result = resolveSink(rule.sinkType()).deliver(rule, event);
        sinkRepository.recordDeliveryStatus(rule.id(), result.status(), result.delivered() ? null : result.message());
        return result;
    }

    public void dispatchConversationAsync(long userId, Long spaceId, long conversationId) {
        List<MemorySink.MemorySinkRecord> rules = sinkRepository.findEnabledForDispatch(userId, spaceId);
        if (rules.isEmpty()) {
            return;
        }
        executor.submit(() -> dispatchNow(rules, conversationId));
    }

    void dispatchNow(List<MemorySink.MemorySinkRecord> rules, long conversationId) {
        Optional<MemoryModels.ConversationDetail> detailOpt = memoryRepository.findConversationDetailById(conversationId);
        if (detailOpt.isEmpty()) {
            return;
        }
        MemorySink.MemorySinkEvent event = toEvent(detailOpt.get());
        for (MemorySink.MemorySinkRecord rule : rules) {
            MemorySink sink = sinkByType.get(rule.sinkType());
            if (sink == null || !sink.matches(rule, event)) {
                continue;
            }
            try {
                MemorySink.SinkDeliveryResult result = sink.deliver(rule, event);
                sinkRepository.recordDeliveryStatus(rule.id(), result.status(), result.delivered() ? null : result.message());
            } catch (RuntimeException ex) {
                log.warn("Memory sink id={} failed for conversation {}", rule.id(), conversationId, ex);
                sinkRepository.recordDeliveryStatus(rule.id(), "FAILED", ex.getMessage());
            }
        }
    }

    private MemorySink.MemorySinkEvent toEvent(MemoryModels.ConversationDetail detail) {
        MemoryModels.ConversationSummary conv = detail.conversation();
        Optional<DeviceService.DeviceProfile> device = deviceService.findDevice(conv.userId(), conv.deviceId());
        String displayName = device.map(DeviceService.DeviceProfile::displayName)
                .orElse(conv.deviceId() == null ? conv.source() : conv.deviceId());
        List<String> tags = device.map(DeviceService.DeviceProfile::tags).orElse(List.of());
        return new MemorySink.MemorySinkEvent(
                conv.id(),
                conv.userId(),
                conv.spaceId(),
                conv.deviceId(),
                displayName,
                conv.source(),
                conv.language(),
                conv.title(),
                conv.summary(),
                conv.startedAt(),
                conv.endedAt(),
                conv.durationMs(),
                tags,
                detail.actionItems(),
                detail.segments());
    }

    public MemorySink.MemorySinkRecord requireOwned(long userId, long sinkId) {
        MemorySink.MemorySinkRecord record = sinkRepository.findById(sinkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory sink not found"));
        if (record.userId() != userId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No permission to manage memory sink");
        }
        return record;
    }

    private MemorySink resolveSink(String sinkType) {
        MemorySink sink = sinkByType.get(sinkType);
        if (sink == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Memory sink unavailable: " + sinkType);
        }
        return sink;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }

    public record CreateSinkRequest(
            Long spaceId,
            String name,
            String sinkType,
            String endpointUrl,
            String secret,
            String matchDeviceUid,
            String matchTag,
            Integer minSegments,
            Boolean includeTranscript,
            Integer maxRetries) {
    }
}
