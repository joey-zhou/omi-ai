package io.github.joeyzhou.omi.memory;

import java.time.Instant;

/**
 * Snapshot of an idempotent offline audio upload job keyed uniquely by {@code (deviceId, sequenceId)}.
 */
public record SyncJobRecord(
        long id,
        long userId,
        String deviceId,
        String sequenceId,
        int codecId,
        int sampleRate,
        String language,
        String audioPath,
        SyncJobStatus status,
        int attemptCount,
        Long conversationId,
        Instant leaseUntil,
        String lastError) {
}
