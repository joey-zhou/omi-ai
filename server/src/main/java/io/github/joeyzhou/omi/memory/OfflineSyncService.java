package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.AudioCodecKind;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.AudioStorageService;
import io.github.joeyzhou.omi.audio.SpeechUtterance;
import io.github.joeyzhou.omi.audio.SpeechUtteranceBuffer;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.audio.speaker.SpeakerDiarizationService;
import io.github.joeyzhou.omi.audio.speaker.SpeakerProfileRepository;
import io.github.joeyzhou.omi.config.OmiProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Idempotent offline audio sync coordinator with Redis lease locking and automatic stale-job recovery,
 * eliminating the stuck "Uploaded · processing" failure mode on flaky mobile networks.
 */
@Service
public class OfflineSyncService {

    private static final Logger log = LoggerFactory.getLogger(OfflineSyncService.class);
    private static final String LEASE_KEY_PREFIX = "omi:sync:lease:";

    private final SyncJobStore jobStore;
    private final SyncLeaseStore leaseStore;
    private final AudioStorageService audioStorage;
    private final AudioCodecNormalizer codecNormalizer;
    private final CodecIdResolver codecIdResolver;
    private final VoiceActivityDetector vadDetector;
    private final AsrRouter asrRouter;
    private final SpeakerDiarizationService diarizationService;
    private final SpeakerProfileRepository speakerProfileRepository;
    private final ConversationLifecycleService lifecycleService;
    private final OmiProperties properties;
    private final Clock clock;

    @Autowired
    public OfflineSyncService(
            SyncJobStore jobStore,
            SyncLeaseStore leaseStore,
            AudioStorageService audioStorage,
            AudioCodecNormalizer codecNormalizer,
            CodecIdResolver codecIdResolver,
            VoiceActivityDetector vadDetector,
            AsrRouter asrRouter,
            SpeakerDiarizationService diarizationService,
            SpeakerProfileRepository speakerProfileRepository,
            ConversationLifecycleService lifecycleService,
            OmiProperties properties) {
        this(jobStore, leaseStore, audioStorage, codecNormalizer, codecIdResolver,
                vadDetector, asrRouter, diarizationService, speakerProfileRepository,
                lifecycleService, properties, Clock.systemUTC());
    }

    public OfflineSyncService(
            SyncJobStore jobStore,
            SyncLeaseStore leaseStore,
            AudioStorageService audioStorage,
            AudioCodecNormalizer codecNormalizer,
            CodecIdResolver codecIdResolver,
            VoiceActivityDetector vadDetector,
            AsrRouter asrRouter,
            ConversationLifecycleService lifecycleService,
            OmiProperties properties,
            Clock clock) {
        this(jobStore, leaseStore, audioStorage, codecNormalizer, codecIdResolver,
                vadDetector, asrRouter, null, null, lifecycleService, properties, clock);
    }

    public OfflineSyncService(
            SyncJobStore jobStore,
            SyncLeaseStore leaseStore,
            AudioStorageService audioStorage,
            AudioCodecNormalizer codecNormalizer,
            CodecIdResolver codecIdResolver,
            VoiceActivityDetector vadDetector,
            AsrRouter asrRouter,
            SpeakerDiarizationService diarizationService,
            SpeakerProfileRepository speakerProfileRepository,
            ConversationLifecycleService lifecycleService,
            OmiProperties properties,
            Clock clock) {
        this.jobStore = jobStore;
        this.leaseStore = leaseStore;
        this.audioStorage = audioStorage;
        this.codecNormalizer = codecNormalizer;
        this.codecIdResolver = codecIdResolver;
        this.vadDetector = vadDetector;
        this.asrRouter = asrRouter;
        this.diarizationService = diarizationService;
        this.speakerProfileRepository = speakerProfileRepository;
        this.lifecycleService = lifecycleService;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Persists an offline batch idempotently by {@code (deviceId, sequenceId)} and processes it
     * if it has not already completed.
     */
    public SyncJobRecord submitOfflineBatch(
            long userId,
            String deviceId,
            String sequenceId,
            int codecId,
            int sampleRate,
            String language,
            byte[] rawAudioBytes,
            boolean processImmediately) {
        Optional<SyncJobRecord> existing = jobStore.findByDeviceAndSequence(deviceId, sequenceId);
        if (existing.isPresent()) {
            SyncJobRecord job = existing.get();
            if (job.status() == SyncJobStatus.COMPLETED || !processImmediately) {
                return job;
            }
            return processJob(job.id()).orElse(job);
        }

        String rawPath = audioStorage.saveOfflineUploadRaw(userId, deviceId, sequenceId, rawAudioBytes);
        SyncJobRecord created = jobStore.upsertUploaded(
                userId, deviceId, sequenceId, codecId, sampleRate, language, rawPath);
        if (!processImmediately || created.status() == SyncJobStatus.COMPLETED) {
            return created;
        }
        return processJob(created.id()).orElse(created);
    }

    public Optional<SyncJobRecord> getJobForUser(long jobId, long userId) {
        return jobStore.findByIdForUser(jobId, userId);
    }

    public Optional<SyncJobRecord> processJob(long jobId) {
        Optional<SyncJobRecord> maybeJob = jobStore.findById(jobId);
        if (maybeJob.isEmpty()) {
            return Optional.empty();
        }
        SyncJobRecord job = maybeJob.get();
        int maxAttempts = properties.getSync().getMaxAttempts();
        if (job.status().isTerminal() || job.attemptCount() >= maxAttempts) {
            return Optional.of(job);
        }

        long leaseMs = properties.getSync().getLeaseMs();
        String leaseKey = LEASE_KEY_PREFIX + job.id();
        String ownerToken = UUID.randomUUID().toString();
        if (!leaseStore.tryAcquire(leaseKey, ownerToken, leaseMs)) {
            return Optional.of(job);
        }

        int nextAttempt = job.attemptCount() + 1;
        Instant now = clock.instant();
        Instant leaseUntil = now.plusMillis(leaseMs);
        try {
            // Re-read after lock acquisition to guard against stale snapshots.
            SyncJobRecord latest = jobStore.findById(job.id()).orElse(job);
            if (latest.status() == SyncJobStatus.COMPLETED) {
                return Optional.of(latest);
            }

            jobStore.markTransition(job.id(), SyncJobStatus.TRANSCRIBING, nextAttempt, leaseUntil, null);

            byte[] rawBytes = audioStorage.readRawBytes(latest.audioPath());
            AudioCodecKind codecKind = codecIdResolver.resolve(latest.codecId(), latest.sampleRate());
            byte[] pcm16k = codecNormalizer.normalize(codecKind, rawBytes);
            List<MemoryModels.DraftSegment> segments = transcribeOfflinePcm(latest.userId(), pcm16k, latest.language());

            leaseStore.renew(leaseKey, ownerToken, leaseMs);
            jobStore.markTransition(
                    job.id(),
                    SyncJobStatus.EXTRACTING,
                    nextAttempt,
                    clock.instant().plusMillis(leaseMs),
                    null);

            long durationMs = pcm16k.length / AudioCodecNormalizer.BYTES_PER_MS;
            long conversationId = lifecycleService.finalizeConversation(
                    latest.userId(),
                    latest.deviceId(),
                    "offline_sync",
                    latest.language(),
                    now,
                    durationMs,
                    pcm16k,
                    segments);

            jobStore.markCompleted(job.id(), conversationId);
            return jobStore.findById(job.id());
        } catch (RuntimeException ex) {
            boolean exhausted = nextAttempt >= maxAttempts;
            SyncJobStatus nextStatus = exhausted ? SyncJobStatus.FAILED : SyncJobStatus.UPLOADED;
            // Setting lease_until to now makes non-exhausted jobs eligible on the next recovery sweep.
            Instant recoveryLease = exhausted ? null : clock.instant();
            jobStore.markTransition(job.id(), nextStatus, nextAttempt, recoveryLease, ex.getMessage());
            log.warn("Offline sync job id={} attempt={}/{} failed: {}",
                    job.id(), nextAttempt, maxAttempts, ex.getMessage(), ex);
            return jobStore.findById(job.id());
        } finally {
            leaseStore.release(leaseKey, ownerToken);
        }
    }

    @Scheduled(fixedDelayString = "${omi.sync.recovery-interval-ms:15000}")
    public int recoverStaleJobs() {
        int maxAttempts = properties.getSync().getMaxAttempts();
        List<SyncJobRecord> staleJobs = jobStore.findRecoverableStaleJobs(clock.instant(), maxAttempts, 10);
        int processed = 0;
        for (SyncJobRecord job : staleJobs) {
            Optional<SyncJobRecord> result = processJob(job.id());
            if (result.isPresent() && result.get().status() == SyncJobStatus.COMPLETED) {
                processed++;
            }
        }
        return processed;
    }

    private List<MemoryModels.DraftSegment> transcribeOfflinePcm(long userId, byte[] pcm16k, String language) {
        SpeechUtteranceBuffer buffer = new SpeechUtteranceBuffer(
                vadDetector.newSession(),
                properties.getAudio().getUtteranceSilenceMs());
        List<SpeechUtterance> utterances = new ArrayList<>(buffer.accept(pcm16k));
        SpeechUtterance tail = buffer.flush();
        if (tail != null) {
            utterances.add(tail);
        }
        if (utterances.isEmpty() && pcm16k.length > 0) {
            long totalMs = pcm16k.length / AudioCodecNormalizer.BYTES_PER_MS;
            utterances.add(new SpeechUtterance(pcm16k, 0L, totalMs));
        }

        SpeakerDiarizationService.DiarizationSession speakerSession =
                diarizationService == null ? null : diarizationService.newSession(userId);

        List<MemoryModels.DraftSegment> segments = new ArrayList<>();
        int seq = 0;
        for (SpeechUtterance utterance : utterances) {
            String text = asrRouter.transcribe(utterance.pcm16kMono(), language);
            if (text != null && !text.isBlank()) {
                Long speakerId = null;
                String speakerLabel = "Speaker A";
                String embeddingJson = null;
                if (speakerSession != null) {
                    SpeakerDiarizationService.SpeakerAssignment assigned =
                            speakerSession.assignFromAudio(utterance.pcm16kMono());
                    speakerId = assigned.speakerId();
                    speakerLabel = assigned.speakerLabel();
                    if (speakerProfileRepository != null && assigned.embedding().length > 0) {
                        embeddingJson = speakerProfileRepository.serializeEmbedding(assigned.embedding());
                    }
                }
                segments.add(new MemoryModels.DraftSegment(
                        seq++,
                        speakerId,
                        speakerLabel,
                        false,
                        text.trim(),
                        utterance.startMs(),
                        utterance.endMs(),
                        embeddingJson));
            }
        }
        return segments;
    }
}
