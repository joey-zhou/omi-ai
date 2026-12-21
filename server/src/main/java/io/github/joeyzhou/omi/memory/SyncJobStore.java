package io.github.joeyzhou.omi.memory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence boundary for idempotent offline sync jobs keyed by {@code (deviceId, sequenceId)}.
 */
public interface SyncJobStore {

    SyncJobRecord upsertUploaded(
            long userId,
            String deviceId,
            String sequenceId,
            int codecId,
            int sampleRate,
            String language,
            String audioPath);

    Optional<SyncJobRecord> findById(long jobId);

    Optional<SyncJobRecord> findByIdForUser(long jobId, long userId);

    Optional<SyncJobRecord> findByDeviceAndSequence(String deviceId, String sequenceId);

    void markTransition(long jobId, SyncJobStatus status, int attemptCount, Instant leaseUntil, String lastError);

    void markCompleted(long jobId, long conversationId);

    SyncJobRecord recordCompletedStreamJob(
            long userId,
            String deviceId,
            String sequenceId,
            int codecId,
            int sampleRate,
            String language,
            Long conversationId);

    List<SyncJobRecord> findRecoverableStaleJobs(Instant now, int maxAttempts, int limit);
}
