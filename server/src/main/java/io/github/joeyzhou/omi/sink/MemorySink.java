package io.github.joeyzhou.omi.sink;

import io.github.joeyzhou.omi.memory.MemoryModels;
import java.time.Instant;
import java.util.List;

/**
 * Pluggable destination receiving completed conversations (e.g. Obsidian Vault, external memory webhooks).
 */
public interface MemorySink {

    String sinkType();

    boolean matches(MemorySinkRecord rule, MemorySinkEvent event);

    SinkDeliveryResult deliver(MemorySinkRecord rule, MemorySinkEvent event);

    record MemorySinkEvent(
            long conversationId,
            long userId,
            Long spaceId,
            String deviceUid,
            String deviceDisplayName,
            String source,
            String language,
            String title,
            String summary,
            Instant startedAt,
            Instant endedAt,
            long durationMs,
            List<String> tags,
            List<MemoryModels.ActionItem> actionItems,
            List<MemoryModels.TranscriptSegment> segments) {
    }

    record MemorySinkRecord(
            long id,
            long userId,
            Long spaceId,
            String name,
            String sinkType,
            String endpointUrl,
            String secret,
            String matchDeviceUid,
            String matchTag,
            int minSegments,
            boolean includeTranscript,
            int maxRetries,
            boolean enabled,
            String lastStatus,
            Instant lastAttemptAt,
            String lastError,
            Instant createdAt) {
    }

    record SinkDeliveryResult(
            boolean delivered,
            int attempts,
            int httpStatus,
            String status,
            String message) {
    }
}
