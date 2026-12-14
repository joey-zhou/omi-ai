package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.audio.AudioStorageService;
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

    public ConversationLifecycleService(
            MemoryRepository memoryRepository,
            AudioStorageService audioStorageService,
            OmiAiGateway aiGateway,
            QdrantVectorClient qdrantClient) {
        this.memoryRepository = memoryRepository;
        this.audioStorageService = audioStorageService;
        this.aiGateway = aiGateway;
        this.qdrantClient = qdrantClient;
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
        Instant now = Instant.now();
        long conversationId = memoryRepository.createConversation(
                userId, deviceId, source, language, "PROCESSING", startedAt);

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
                now);
        memoryRepository.insertActionItems(conversationId, userId, extraction.actionItems());

        indexConversationVectors(userId, conversationId, extraction, savedSegments, now.getEpochSecond());
        log.info("Finalized conversation id={} user={} segments={} durationMs={}",
                conversationId, userId, savedSegments.size(), durationMs);
        return conversationId;
    }

    public List<MemoryModels.ConversationSummary> listConversations(long userId, int limit, int offset) {
        return memoryRepository.listConversations(userId, limit, offset);
    }

    public Optional<MemoryModels.ConversationDetail> getConversationDetail(long userId, long conversationId) {
        return memoryRepository.findConversationDetail(userId, conversationId);
    }

    public List<MemoryModels.MemoryMatch> listOrSearchMemories(long userId, String query, int limit) {
        if (query == null || query.isBlank()) {
            return memoryRepository.listRecentSegmentsAsMemories(userId, limit);
        }
        float[] queryVector = aiGateway.embed(query);
        return qdrantClient.search(userId, queryVector, limit);
    }

    public MemoryModels.ChatAskResult askMemories(long userId, String question, int limit) {
        float[] queryVector = aiGateway.embed(question);
        List<MemoryModels.MemoryMatch> matches = qdrantClient.search(userId, queryVector, Math.max(1, limit));
        return aiGateway.answerWithMemories(question, matches);
    }

    private void indexConversationVectors(
            long userId,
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
            payload.put("conversationId", conversationId);
            payload.put("segmentId", segment.id());
            payload.put("speakerId", segment.speakerId() == null ? 0L : segment.speakerId());
            payload.put("speakerLabel", segment.speakerLabel());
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
            } catch (RuntimeException ex) {
                log.error("Failed to index {} points into Qdrant for conversation {}", points.size(), conversationId, ex);
            }
        }
    }
}
