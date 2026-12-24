package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.audio.AudioStorageService;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import io.github.joeyzhou.omi.webhook.WebhookCardFormatter;
import io.github.joeyzhou.omi.webhook.WebhookDeliveryService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Orchestrates conversation finalization (WAV persistence, MySQL write, LLM summary/action extraction,
 * Qdrant vector indexing) and cross-session semantic RAG queries.
 */
@Service
public class ConversationLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(ConversationLifecycleService.class);

    private final MemoryRepository memoryRepository;
    private final AudioStorageService audioStorageService;
    private final OmiAiGateway aiGateway;
    private final QdrantVectorClient qdrantClient;
    private final TeamSpaceService teamSpaceService;
    private final WebhookDeliveryService webhookDeliveryService;

    public ConversationLifecycleService(
            MemoryRepository memoryRepository,
            AudioStorageService audioStorageService,
            OmiAiGateway aiGateway,
            QdrantVectorClient qdrantClient,
            TeamSpaceService teamSpaceService,
            WebhookDeliveryService webhookDeliveryService) {
        this.memoryRepository = memoryRepository;
        this.audioStorageService = audioStorageService;
        this.aiGateway = aiGateway;
        this.qdrantClient = qdrantClient;
        this.teamSpaceService = teamSpaceService;
        this.webhookDeliveryService = webhookDeliveryService;
    }

    public long finalizeConversation(
            long userId,
            String deviceId,
            String source,
            String language,
            Instant startedAt,
            long durationMs,
            byte[] fullPcm16kMono,
            List<MemoryModels.DraftSegment> segments) {
        return finalizeConversation(userId, null, deviceId, source, language, startedAt, durationMs, fullPcm16kMono, segments);
    }

    public long finalizeConversation(
            long userId,
            Long spaceId,
            String deviceId,
            String source,
            String language,
            Instant startedAt,
            long durationMs,
            byte[] fullPcm16kMono,
            List<MemoryModels.DraftSegment> segments) {
        Instant now = Instant.now();
        Instant effectiveStartedAt = startedAt == null ? now : startedAt;
        // Preserve original device capture timeline for offline/backfilled recordings instead of overwriting with upload time.
        Instant effectiveEndedAt = durationMs > 0 ? effectiveStartedAt.plusMillis(durationMs) : now;
        long conversationId = memoryRepository.createConversation(
                userId, spaceId, deviceId, source, language, "PROCESSING", effectiveStartedAt);

        String audioPath = audioStorageService.saveConversationWav(userId, conversationId, fullPcm16kMono);
        List<MemoryModels.TranscriptSegment> savedSegments = memoryRepository.insertSegments(
                conversationId, userId, segments);

        String fullTranscript = savedSegments.stream()
                .map(s -> s.speakerLabel() + ": " + s.text())
                .collect(Collectors.joining("\n"));
        MemoryModels.ExtractionResult extraction = aiGateway.extractConversationInsights(fullTranscript, language);

        memoryRepository.updateConversationFinalized(
                conversationId,
                extraction.title(),
                extraction.summary(),
                "COMPLETED",
                audioPath,
                durationMs,
                effectiveEndedAt);
        memoryRepository.insertActionItems(conversationId, userId, extraction.actionItems());

        indexConversationVectors(userId, spaceId, conversationId, extraction, savedSegments, effectiveStartedAt.getEpochSecond());
        webhookDeliveryService.dispatchConversationAsync(
                userId,
                spaceId,
                new WebhookCardFormatter.CardPayload(
                        conversationId,
                        extraction.title(),
                        extraction.summary(),
                        deviceId == null || deviceId.isBlank() ? source : deviceId,
                        extraction.actionItems()));
        log.info("Finalized conversation id={} user={} spaceId={} segments={} durationMs={}",
                conversationId, userId, spaceId, savedSegments.size(), durationMs);
        return conversationId;
    }

    public List<MemoryModels.ConversationSummary> listConversations(long userId, int limit, int offset) {
        return memoryRepository.listConversations(userId, limit, offset);
    }

    public Optional<MemoryModels.ConversationDetail> getConversationDetail(long userId, long conversationId) {
        return teamSpaceService.findReadableConversation(userId, conversationId);
    }

    public List<MemoryModels.MemoryMatch> listOrSearchMemories(long userId, String query, int limit) {
        return listOrSearchMemories(userId, null, query, limit);
    }

    public List<MemoryModels.MemoryMatch> listOrSearchMemories(long userId, Long spaceId, String query, int limit) {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        if (query == null || query.isBlank()) {
            return memoryRepository.listRecentSegmentsAsMemories(userId, limit);
        }
        float[] queryVector = aiGateway.embed(query);
        return qdrantClient.search(userId, spaceId, queryVector, limit);
    }

    public MemoryModels.ChatAskResult askMemories(long userId, String question, int limit) {
        return askMemories(userId, null, question, limit);
    }

    public MemoryModels.ChatAskResult askMemories(long userId, Long spaceId, String question, int limit) {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        float[] queryVector = aiGateway.embed(question);
        List<MemoryModels.MemoryMatch> matches = qdrantClient.search(userId, spaceId, queryVector, Math.max(1, limit));
        return aiGateway.answerWithMemories(question, matches);
    }

    /**
     * Persists a pre-structured external memory (e.g. from the official Omi App Developer Webhook),
     * indexes its segments and summary in Qdrant, and triggers configured outbound webhook cards.
     */
    public ExternalMemoryResult finalizeExternalMemory(
            long userId,
            String deviceId,
            String source,
            String language,
            String title,
            String summary,
            Instant startedAt,
            Instant endedAt,
            List<MemoryModels.DraftSegment> segments,
            List<String> actionItems) {
        Instant now = Instant.now();
        Instant effectiveStart = startedAt == null ? now : startedAt;
        Instant effectiveEnd = endedAt == null ? effectiveStart : endedAt;
        long durationMs = Math.max(0L, effectiveEnd.toEpochMilli() - effectiveStart.toEpochMilli());
        if (durationMs == 0L && segments != null && !segments.isEmpty()) {
            durationMs = segments.stream().mapToLong(MemoryModels.DraftSegment::endMs).max().orElse(0L);
            effectiveEnd = effectiveStart.plusMillis(durationMs);
        }

        long conversationId = memoryRepository.createConversation(
                userId, null, deviceId, source, language, "COMPLETED", effectiveStart);
        List<MemoryModels.TranscriptSegment> savedSegments = memoryRepository.insertSegments(
                conversationId, userId, segments == null ? List.of() : segments);

        String effectiveTitle = title == null ? "" : title.trim();
        String effectiveSummary = summary == null ? "" : summary.trim();
        List<String> effectiveActions = actionItems == null ? List.of() : actionItems;

        if (effectiveTitle.isBlank() || effectiveSummary.isBlank()) {
            String fullTranscript = savedSegments.stream()
                    .map(s -> s.speakerLabel() + ": " + s.text())
                    .collect(Collectors.joining("\n"));
            if (!fullTranscript.isBlank()) {
                MemoryModels.ExtractionResult extracted = aiGateway.extractConversationInsights(fullTranscript, language);
                if (effectiveTitle.isBlank()) {
                    effectiveTitle = extracted.title();
                }
                if (effectiveSummary.isBlank()) {
                    effectiveSummary = extracted.summary();
                }
                if (effectiveActions.isEmpty()) {
                    effectiveActions = extracted.actionItems();
                }
            }
        }
        if (effectiveTitle.isBlank()) {
            effectiveTitle = "Omi Webhook Memory #" + conversationId;
        }

        memoryRepository.updateConversationFinalized(
                conversationId, effectiveTitle, effectiveSummary, "COMPLETED", null, durationMs, effectiveEnd);
        memoryRepository.insertActionItems(conversationId, userId, effectiveActions);

        int indexedPoints = indexConversationVectors(
                userId,
                null,
                conversationId,
                new MemoryModels.ExtractionResult(effectiveTitle, effectiveSummary, effectiveActions),
                savedSegments,
                effectiveStart.getEpochSecond());

        webhookDeliveryService.dispatchConversationAsync(
                userId,
                null,
                new WebhookCardFormatter.CardPayload(
                        conversationId,
                        effectiveTitle,
                        effectiveSummary,
                        deviceId == null || deviceId.isBlank() ? source : deviceId,
                        effectiveActions));
        log.info("Finalized external webhook memory id={} user={} segments={} actions={} qdrantPoints={}",
                conversationId, userId, savedSegments.size(), effectiveActions.size(), indexedPoints);
        return new ExternalMemoryResult(conversationId, savedSegments.size(), effectiveActions.size(), indexedPoints);
    }

    private int indexConversationVectors(
            long userId,
            Long spaceId,
            long conversationId,
            MemoryModels.ExtractionResult extraction,
            List<MemoryModels.TranscriptSegment> segments,
            long timestampEpochSec) {
        List<QdrantVectorClient.VectorPoint> points = new ArrayList<>();
        for (MemoryModels.TranscriptSegment segment : segments) {
            if (segment.text() == null || segment.text().isBlank()) {
                continue;
            }
            float[] vector = aiGateway.embed(segment.text());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("userId", userId);
            payload.put("spaceId", spaceId == null ? 0L : spaceId);
            payload.put("conversationId", conversationId);
            payload.put("segmentId", segment.id());
            payload.put("speakerId", segment.speakerId() == null ? 0L : segment.speakerId());
            payload.put("speakerLabel", segment.speakerLabel());
            if (segment.doaAngleDeg() != null) {
                payload.put("doaAngleDeg", segment.doaAngleDeg());
            }
            payload.put("text", segment.text());
            payload.put("timestamp", timestampEpochSec);
            String pointId = QdrantVectorClient.deterministicPointId(userId, conversationId, "seg-" + segment.seqNo());
            points.add(new QdrantVectorClient.VectorPoint(pointId, vector, payload));
        }

        if (extraction.summary() != null && !extraction.summary().isBlank()) {
            String summaryText = extraction.title() + " - " + extraction.summary();
            float[] vector = aiGateway.embed(summaryText);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("userId", userId);
            payload.put("spaceId", spaceId == null ? 0L : spaceId);
            payload.put("conversationId", conversationId);
            payload.put("speakerLabel", "Summary");
            payload.put("text", summaryText);
            payload.put("timestamp", timestampEpochSec);
            String pointId = QdrantVectorClient.deterministicPointId(userId, conversationId, "summary");
            points.add(new QdrantVectorClient.VectorPoint(pointId, vector, payload));
        }

        if (!points.isEmpty()) {
            try {
                qdrantClient.upsertPoints(points);
                return points.size();
            } catch (RuntimeException ex) {
                log.error("Failed to index {} points into Qdrant for conversation {}", points.size(), conversationId, ex);
            }
        }
        return 0;
    }

    public record ExternalMemoryResult(
            long conversationId,
            int segmentCount,
            int actionItemCount,
            int qdrantIndexedCount) {
    }
}
