package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.adapter.omi.OmiAudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.AudioStorageService;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.config.OmiProperties;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfflineSyncIdempotencyTest {

    @TempDir
    Path tempDir;

    private InMemorySyncJobStore jobStore;
    private InMemoryLeaseStore leaseStore;
    private MutableClock clock;
    private AsrRouter asrRouter;
    private ConversationLifecycleService lifecycleService;
    private OfflineSyncService syncService;

    @BeforeEach
    void setUp() {
        OmiProperties props = new OmiProperties();
        props.getStorage().setAudioDir(tempDir.toString());
        props.getSync().setLeaseMs(5_000L);
        props.getSync().setMaxAttempts(3);

        jobStore = new InMemorySyncJobStore();
        leaseStore = new InMemoryLeaseStore();
        clock = new MutableClock(Instant.parse("2026-12-09T12:00:00Z"));
        AudioStorageService storage = new AudioStorageService(props);
        AudioCodecNormalizer rawNormalizer = new AudioCodecNormalizer();
        OmiAudioCodecNormalizer omiNormalizer = new OmiAudioCodecNormalizer(rawNormalizer);
        VoiceActivityDetector alwaysSpeechVad = () -> frame -> new VoiceActivityDetector.VadResult(true, 0.95f);

        asrRouter = mock(AsrRouter.class);
        lifecycleService = mock(ConversationLifecycleService.class);
        syncService = new OfflineSyncService(
                jobStore,
                leaseStore,
                storage,
                rawNormalizer,
                omiNormalizer,
                alwaysSpeechVad,
                asrRouter,
                lifecycleService,
                props,
                clock);
    }

    @Test
    void deduplicatesUploadsByDeviceAndSequenceWithoutDuplicateProcessing() {
        when(asrRouter.transcribe(any(), anyString())).thenReturn("Offline memo about Qdrant migration");
        when(lifecycleService.finalizeConversation(
                anyLong(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any()))
                .thenReturn(101L);

        byte[] pcm = new byte[1024 * 10];
        SyncJobRecord first = syncService.submitOfflineBatch(
                1L, "esp32-s3-01", "seq-0001", 0, 16_000, "zh", pcm, true);
        SyncJobRecord duplicate = syncService.submitOfflineBatch(
                1L, "esp32-s3-01", "seq-0001", 0, 16_000, "zh", pcm, true);

        assertThat(first.status()).isEqualTo(SyncJobStatus.COMPLETED);
        assertThat(first.conversationId()).isEqualTo(101L);
        assertThat(duplicate.id()).isEqualTo(first.id());
        assertThat(duplicate.status()).isEqualTo(SyncJobStatus.COMPLETED);
        assertThat(duplicate.conversationId()).isEqualTo(101L);

        verify(lifecycleService, times(1)).finalizeConversation(
                anyLong(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any());
    }

    @Test
    void recoversStaleJobAfterTransientFailureAndRespectsActiveLease() {
        AtomicInteger calls = new AtomicInteger();
        when(asrRouter.transcribe(any(), anyString())).thenAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("Transient ASR timeout");
            }
            return "Recovered transcript";
        });
        when(lifecycleService.finalizeConversation(
                anyLong(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any()))
                .thenReturn(202L);

        SyncJobRecord afterFirstFailure = syncService.submitOfflineBatch(
                1L, "esp32-s3-02", "seq-0002", 0, 16_000, "zh", new byte[1024 * 10], true);

        // Transient failure leaves job recoverable instead of stuck forever in processing.
        assertThat(afterFirstFailure.status()).isEqualTo(SyncJobStatus.UPLOADED);
        assertThat(afterFirstFailure.attemptCount()).isEqualTo(1);
        assertThat(afterFirstFailure.lastError()).contains("Transient ASR timeout");

        // While another worker holds the Redis lease, recovery must skip execution.
        leaseStore.tryAcquire("omi:sync:lease:" + afterFirstFailure.id(), "other-worker", 5_000L);
        assertThat(syncService.recoverStaleJobs()).isZero();

        // Once the lease expires/releases, recovery completes the job cleanly.
        leaseStore.release("omi:sync:lease:" + afterFirstFailure.id(), "other-worker");
        clock.advanceMillis(1_000L);
        assertThat(syncService.recoverStaleJobs()).isEqualTo(1);

        SyncJobRecord completed = jobStore.findById(afterFirstFailure.id()).orElseThrow();
        assertThat(completed.status()).isEqualTo(SyncJobStatus.COMPLETED);
        assertThat(completed.conversationId()).isEqualTo(202L);
        assertThat(completed.attemptCount()).isEqualTo(2);
    }

    @Test
    void transitionsToFailedOnceMaxAttemptsExhausted() {
        when(asrRouter.transcribe(any(), anyString())).thenThrow(new IllegalStateException("Permanent error"));

        SyncJobRecord job = syncService.submitOfflineBatch(
                1L, "esp32-s3-03", "seq-0003", 0, 16_000, "zh", new byte[1024 * 10], true);
        assertThat(job.status()).isEqualTo(SyncJobStatus.UPLOADED);

        clock.advanceMillis(1_000L);
        syncService.recoverStaleJobs();
        clock.advanceMillis(1_000L);
        syncService.recoverStaleJobs();

        SyncJobRecord exhausted = jobStore.findById(job.id()).orElseThrow();
        assertThat(exhausted.status()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(exhausted.attemptCount()).isEqualTo(3);

        // Further sweeps must ignore terminal FAILED jobs.
        clock.advanceMillis(10_000L);
        assertThat(syncService.recoverStaleJobs()).isZero();
    }

    private static final class InMemorySyncJobStore implements SyncJobStore {

        private final AtomicLong seq = new AtomicLong(1L);
        private final Map<Long, SyncJobRecord> byId = new HashMap<>();
        private final Map<String, Long> byKey = new HashMap<>();

        @Override
        public SyncJobRecord upsertUploaded(
                long userId,
                String deviceId,
                String sequenceId,
                int codecId,
                int sampleRate,
                String language,
                String audioPath) {
            String key = deviceId + "::" + sequenceId;
            Long existingId = byKey.get(key);
            if (existingId != null) {
                return byId.get(existingId);
            }
            long id = seq.getAndIncrement();
            SyncJobRecord created = new SyncJobRecord(
                    id, userId, deviceId, sequenceId, codecId, sampleRate, language,
                    audioPath, SyncJobStatus.UPLOADED, 0, null, null, null);
            byId.put(id, created);
            byKey.put(key, id);
            return created;
        }

        @Override
        public Optional<SyncJobRecord> findById(long jobId) {
            return Optional.ofNullable(byId.get(jobId));
        }

        @Override
        public Optional<SyncJobRecord> findByIdForUser(long jobId, long userId) {
            return findById(jobId).filter(j -> j.userId() == userId);
        }

        @Override
        public Optional<SyncJobRecord> findByDeviceAndSequence(String deviceId, String sequenceId) {
            Long id = byKey.get(deviceId + "::" + sequenceId);
            return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
        }

        @Override
        public void markTransition(long jobId, SyncJobStatus status, int attemptCount, Instant leaseUntil, String lastError) {
            SyncJobRecord old = byId.get(jobId);
            byId.put(jobId, new SyncJobRecord(
                    old.id(), old.userId(), old.deviceId(), old.sequenceId(), old.codecId(),
                    old.sampleRate(), old.language(), old.audioPath(), status, attemptCount,
                    old.conversationId(), leaseUntil, lastError));
        }

        @Override
        public void markCompleted(long jobId, long conversationId) {
            SyncJobRecord old = byId.get(jobId);
            byId.put(jobId, new SyncJobRecord(
                    old.id(), old.userId(), old.deviceId(), old.sequenceId(), old.codecId(),
                    old.sampleRate(), old.language(), old.audioPath(), SyncJobStatus.COMPLETED,
                    old.attemptCount(), conversationId, null, null));
        }

        @Override
        public SyncJobRecord recordCompletedStreamJob(
                long userId,
                String deviceId,
                String sequenceId,
                int codecId,
                int sampleRate,
                String language,
                Long conversationId) {
            String key = deviceId + "::" + sequenceId;
            Long existingId = byKey.get(key);
            if (existingId != null) {
                return byId.get(existingId);
            }
            long id = seq.getAndIncrement();
            SyncJobRecord created = new SyncJobRecord(
                    id, userId, deviceId, sequenceId, codecId, sampleRate, language,
                    null, SyncJobStatus.COMPLETED, 1, conversationId, null, null);
            byId.put(id, created);
            byKey.put(key, id);
            return created;
        }

        @Override
        public List<SyncJobRecord> findRecoverableStaleJobs(Instant now, int maxAttempts, int limit) {
            return byId.values().stream()
                    .filter(j -> j.status().isRecoverable())
                    .filter(j -> j.attemptCount() < maxAttempts)
                    .filter(j -> j.leaseUntil() == null || !j.leaseUntil().isAfter(now))
                    .limit(limit)
                    .toList();
        }
    }

    private static final class InMemoryLeaseStore implements SyncLeaseStore {

        private final Map<String, String> owners = new HashMap<>();

        @Override
        public synchronized boolean tryAcquire(String leaseKey, String ownerToken, long leaseMs) {
            return owners.putIfAbsent(leaseKey, ownerToken) == null;
        }

        @Override
        public synchronized boolean renew(String leaseKey, String ownerToken, long leaseMs) {
            return ownerToken.equals(owners.get(leaseKey));
        }

        @Override
        public synchronized void release(String leaseKey, String ownerToken) {
            if (ownerToken.equals(owners.get(leaseKey))) {
                owners.remove(leaseKey);
            }
        }
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceMillis(long deltaMs) {
            current.updateAndGet(t -> t.plusMillis(deltaMs));
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
