package io.github.joeyzhou.omi.memory;

import java.time.Instant;
import java.util.List;

/**
 * Core domain records for conversations, transcript segments, action items, vector matches, and RAG replies.
 */
public final class MemoryModels {

    private MemoryModels() {
    }

    public record ConversationSummary(
            long id,
            long userId,
            Long spaceId,
            String deviceId,
            String source,
            String language,
            String title,
            String summary,
            String status,
            String audioPath,
            long durationMs,
            Instant startedAt,
            Instant endedAt) {

        public ConversationSummary(
                long id,
                long userId,
                String deviceId,
                String source,
                String language,
                String title,
                String summary,
                String status,
                String audioPath,
                long durationMs,
                Instant startedAt,
                Instant endedAt) {
            this(id, userId, null, deviceId, source, language, title, summary, status, audioPath, durationMs, startedAt, endedAt);
        }
    }

    public record TranscriptSegment(
            long id,
            long conversationId,
            int seqNo,
            Long speakerId,
            String speakerLabel,
            boolean isUser,
            String text,
            long startMs,
            long endMs,
            Integer doaAngleDeg) {

        public TranscriptSegment(
                long id,
                long conversationId,
                int seqNo,
                Long speakerId,
                String speakerLabel,
                boolean isUser,
                String text,
                long startMs,
                long endMs) {
            this(id, conversationId, seqNo, speakerId, speakerLabel, isUser, text, startMs, endMs, null);
        }
    }

    public record DraftSegment(
            int seqNo,
            Long speakerId,
            String speakerLabel,
            boolean isUser,
            String text,
            long startMs,
            long endMs,
            String embeddingJson,
            Integer doaAngleDeg) {

        public DraftSegment(
                int seqNo,
                Long speakerId,
                String speakerLabel,
                boolean isUser,
                String text,
                long startMs,
                long endMs) {
            this(seqNo, speakerId, speakerLabel, isUser, text, startMs, endMs, null, null);
        }

        public DraftSegment(
                int seqNo,
                Long speakerId,
                String speakerLabel,
                boolean isUser,
                String text,
                long startMs,
                long endMs,
                String embeddingJson) {
            this(seqNo, speakerId, speakerLabel, isUser, text, startMs, endMs, embeddingJson, null);
        }
    }

    public record ActionItem(
            long id,
            long conversationId,
            String description,
            boolean completed,
            Instant dueAt) {
    }

    public record ConversationDetail(
            ConversationSummary conversation,
            List<TranscriptSegment> segments,
            List<ActionItem> actionItems) {
    }

    public record ExtractionResult(
            String title,
            String summary,
            List<String> actionItems) {
    }

    public record MemoryMatch(
            String pointId,
            long conversationId,
            String speakerLabel,
            String text,
            double score,
            long timestampEpochSec) {
    }

    public record ChatAskResult(
            String answer,
            String provider,
            List<MemoryMatch> matches) {
    }
}
