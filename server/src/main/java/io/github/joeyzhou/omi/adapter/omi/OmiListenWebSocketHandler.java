package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.SpeechSeparationProcessor;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.audio.speaker.SpeakerDiarizationService;
import io.github.joeyzhou.omi.audio.speaker.SpeakerProfileRepository;
import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.SyncJobRecord;
import io.github.joeyzhou.omi.memory.SyncJobStatus;
import io.github.joeyzhou.omi.memory.SyncJobStore;
import io.github.joeyzhou.omi.memory.SyncLeaseStore;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * WebSocket handler serving both {@code WS /v4/listen} (Omi wearable / companion / browser streams)
 * and {@code WS /v1/custom-stt} (official Omi iOS &amp; Android App Custom Live STT + Saved Recordings
 * backlog protocol with {@code recording_id} idempotency, {@code recorded_at} preservation, and {@code Done} acks).
 */
@Component
public class OmiListenWebSocketHandler extends AbstractWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(OmiListenWebSocketHandler.class);
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 512 * 1024;
    private static final Pattern RECORDING_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,128}$");
    private static final String CUSTOM_STT_LEASE_PREFIX = "omi:custom-stt:recording:";

    private final OmiAudioCodecNormalizer codecNormalizer;
    private final VoiceActivityDetector vadDetector;
    private final SpeechSeparationProcessor speechSeparator;
    private final AsrRouter asrRouter;
    private final SpeakerDiarizationService diarizationService;
    private final SpeakerProfileRepository speakerProfileRepository;
    private final ConversationLifecycleService lifecycleService;
    private final MemoryRepository memoryRepository;
    private final SyncJobStore syncJobStore;
    private final SyncLeaseStore syncLeaseStore;
    private final TeamSpaceService teamSpaceService;
    private final OmiProperties properties;
    private final ObjectMapper objectMapper;

    private final Map<String, ActiveSession> sessions = new ConcurrentHashMap<>();
    private final Executor asyncFinalizer;
    private final ExecutorService managedExecutor;

    @Autowired
    public OmiListenWebSocketHandler(
            OmiAudioCodecNormalizer codecNormalizer,
            VoiceActivityDetector vadDetector,
            SpeechSeparationProcessor speechSeparator,
            AsrRouter asrRouter,
            SpeakerDiarizationService diarizationService,
            SpeakerProfileRepository speakerProfileRepository,
            ConversationLifecycleService lifecycleService,
            MemoryRepository memoryRepository,
            SyncJobStore syncJobStore,
            SyncLeaseStore syncLeaseStore,
            TeamSpaceService teamSpaceService,
            OmiProperties properties,
            ObjectMapper objectMapper) {
        this(codecNormalizer, vadDetector, speechSeparator, asrRouter, diarizationService,
                speakerProfileRepository, lifecycleService, memoryRepository, syncJobStore, syncLeaseStore,
                teamSpaceService, properties, objectMapper, Executors.newVirtualThreadPerTaskExecutor(), true);
    }

    OmiListenWebSocketHandler(
            OmiAudioCodecNormalizer codecNormalizer,
            VoiceActivityDetector vadDetector,
            SpeechSeparationProcessor speechSeparator,
            AsrRouter asrRouter,
            SpeakerDiarizationService diarizationService,
            SpeakerProfileRepository speakerProfileRepository,
            ConversationLifecycleService lifecycleService,
            MemoryRepository memoryRepository,
            SyncJobStore syncJobStore,
            SyncLeaseStore syncLeaseStore,
            TeamSpaceService teamSpaceService,
            OmiProperties properties,
            ObjectMapper objectMapper,
            Executor executor,
            boolean manageExecutor) {
        this.codecNormalizer = codecNormalizer;
        this.vadDetector = vadDetector;
        this.speechSeparator = speechSeparator;
        this.asrRouter = asrRouter;
        this.diarizationService = diarizationService;
        this.speakerProfileRepository = speakerProfileRepository;
        this.lifecycleService = lifecycleService;
        this.memoryRepository = memoryRepository;
        this.syncJobStore = syncJobStore;
        this.syncLeaseStore = syncLeaseStore;
        this.teamSpaceService = teamSpaceService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.asyncFinalizer = executor;
        this.managedExecutor = (manageExecutor && executor instanceof ExecutorService es) ? es : null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void afterConnectionEstablished(WebSocketSession rawSession) {
        AuthUser user = (AuthUser) rawSession.getAttributes().get(OmiHandshakeInterceptor.ATTR_AUTH_USER);
        Map<String, String> params = (Map<String, String>) rawSession.getAttributes()
                .getOrDefault(OmiHandshakeInterceptor.ATTR_QUERY_PARAMS, Map.of());
        String requestPath = String.valueOf(
                rawSession.getAttributes().getOrDefault(OmiHandshakeInterceptor.ATTR_REQUEST_PATH, ""));
        if (user == null) {
            closeQuietly(rawSession, CloseStatus.POLICY_VIOLATION);
            return;
        }

        boolean customSttMode = isCustomSttMode(requestPath, params);
        int sampleRate = parseInt(params.get("sample_rate"), 16_000);
        int channels = Math.max(1, parseInt(params.get("channels"), 1));
        String codecParam = params.getOrDefault("codec", params.getOrDefault("encoding", "pcm16"));
        OmiCodec codec;
        try {
            codec = OmiCodec.fromQuery(codecParam, sampleRate);
        } catch (IllegalArgumentException ex) {
            log.warn("Rejecting stream session {} due to unsupported codec '{}'", rawSession.getId(), codecParam);
            closeQuietly(rawSession, CloseStatus.BAD_DATA);
            return;
        }

        String recordingId = normalizeRecordingId(params.get("recording_id"));
        if (params.containsKey("recording_id") && recordingId == null) {
            log.warn("Rejecting stream session {} due to invalid recording_id format", rawSession.getId());
            closeQuietly(rawSession, CloseStatus.BAD_DATA);
            return;
        }

        Instant recordedAt = parseOptionalInstant(params.get("recorded_at"));
        String source = params.getOrDefault("source", customSttMode ? "omi_custom_stt" : "mobile");
        String language = params.getOrDefault("language", "zh");
        String deviceId = params.getOrDefault("device_id", params.getOrDefault("uid", "omi-" + user.userId()));
        boolean offlineRecording = recordingId != null || "offline".equalsIgnoreCase(source);

        Long spaceId = parseNullableLong(params.get("space_id"));
        if (spaceId != null) {
            try {
                teamSpaceService.requireEdit(user.userId(), spaceId);
            } catch (RuntimeException ex) {
                log.warn("Rejecting stream session {} due to forbidden space_id={}", rawSession.getId(), spaceId);
                closeQuietly(rawSession, CloseStatus.POLICY_VIOLATION);
                return;
            }
        }

        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);

        // Immediately acknowledge retries for an already-stored saved recording so the phone stops streaming early.
        if (recordingId != null) {
            String recordingScopeKey = recordingScopeKey(user.userId());
            Optional<SyncJobRecord> existing = syncJobStore.findByDeviceAndSequence(recordingScopeKey, recordingId);
            if (existing.isPresent() && existing.get().status() == SyncJobStatus.COMPLETED) {
                OmiProtocolDtos.CustomSttDoneDto done = buildDuplicateDone(user.userId(), recordingId, existing.get());
                sendJson(safeSession, done);
                closeQuietly(safeSession, CloseStatus.NORMAL);
                log.info("Fast-acked duplicate offline recording_id={} user={}", recordingId, user.username());
                return;
            }
        }

        long timeoutSec = parseLong(
                params.get("conversation_timeout"),
                properties.getAudio().getConversationSilenceTimeoutSec());

        SpeakerDiarizationService.DiarizationSession speakerSession =
                diarizationService.newSession(user.userId());

        OmiListenSession listenSession = customSttMode
                ? new OmiListenSession(
                        user,
                        spaceId,
                        deviceId,
                        source,
                        codec,
                        channels,
                        language,
                        properties.getAudio().getUtteranceSilenceMs(),
                        timeoutSec * 1000L,
                        recordedAt,
                        offlineRecording,
                        codecNormalizer,
                        vadDetector,
                        speechSeparator::enhanceUtterance,
                        asrRouter::transcribe,
                        speakerSession::assignFromAudio,
                        speakerProfileRepository::serializeEmbedding,
                        snapshot -> lifecycleService.finalizeConversation(
                                snapshot.userId(),
                                snapshot.spaceId(),
                                snapshot.deviceId(),
                                snapshot.source(),
                                snapshot.language(),
                                snapshot.startedAt(),
                                snapshot.durationMs(),
                                snapshot.pcm16kMono(),
                                snapshot.segments()),
                        segments -> pushSegments(safeSession, true, segments),
                        event -> {})
                : new OmiListenSession(
                        user,
                        spaceId,
                        deviceId,
                        source,
                        codec,
                        channels,
                        language,
                        properties.getAudio().getUtteranceSilenceMs(),
                        timeoutSec * 1000L,
                        recordedAt,
                        offlineRecording,
                        codecNormalizer,
                        vadDetector,
                        speechSeparator::enhanceUtterance,
                        asrRouter::transcribe,
                        speakerSession::assignFromAudio,
                        speakerProfileRepository::serializeEmbedding,
                        (snapshot, listener) -> lifecycleService.finalizeConversationStreaming(
                                snapshot.userId(),
                                snapshot.spaceId(),
                                snapshot.deviceId(),
                                snapshot.source(),
                                snapshot.language(),
                                snapshot.startedAt(),
                                snapshot.durationMs(),
                                snapshot.pcm16kMono(),
                                snapshot.segments(),
                                true,
                                listener),
                        segments -> pushSegments(safeSession, false, segments),
                        event -> sendJson(safeSession, event));

        sessions.put(
                rawSession.getId(),
                new ActiveSession(
                        safeSession,
                        listenSession,
                        customSttMode,
                        offlineRecording,
                        recordingId,
                        codec,
                        sampleRate,
                        language,
                        new AtomicBoolean(false)));

        if (!customSttMode) {
            sendJson(safeSession, new OmiProtocolDtos.ListenEventDto(
                    "session_ready",
                    null,
                    "codec=" + codec.wireName() + ",sample_rate=16000"));
        }
        log.info("Opened {} session={} user={} codec={} source={} recordingId={}",
                customSttMode ? OmiProtocolConstants.WS_CUSTOM_STT_PATH : OmiProtocolConstants.WS_LISTEN_PATH,
                rawSession.getId(), user.username(), codec.wireName(), source, recordingId);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        ActiveSession active = sessions.get(session.getId());
        if (active == null || active.closeStreamHandled().get()) {
            return;
        }
        ByteBuffer payload = message.getPayload();
        byte[] bytes = new byte[payload.remaining()];
        payload.get(bytes);
        active.listenSession().onAudioFrame(bytes, System.currentTimeMillis());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        ActiveSession active = sessions.get(session.getId());
        if (active == null) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(message.getPayload());
            String type = node.path("type").asText("");
            if ("ping".equalsIgnoreCase(type)) {
                sendJson(active.wsSession(), new OmiProtocolDtos.ListenEventDto("pong", null, null));
            } else if ("doa".equalsIgnoreCase(type) && node.has("angle_deg")) {
                active.listenSession().onDoaAngle(node.path("angle_deg").asInt(0));
            } else if ("CloseStream".equalsIgnoreCase(type)) {
                if (active.closeStreamHandled().compareAndSet(false, true)) {
                    asyncFinalizer.execute(() -> handleCloseStream(session.getId(), active));
                }
            } else if ("finalize".equalsIgnoreCase(type)) {
                asyncFinalizer.execute(() -> active.listenSession().finalizeActiveConversation(System.currentTimeMillis()));
            }
        } catch (RuntimeException ex) {
            log.debug("Ignoring malformed control text frame on session {}", session.getId(), ex);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ActiveSession removed = sessions.remove(session.getId());
        if (removed == null) {
            return;
        }
        if (removed.closeStreamHandled().get()) {
            log.info("Closed confirmed stream session={} status={}", session.getId(), status);
            return;
        }
        if (removed.recordingId() != null) {
            // An offline recording that dropped before CloseStream must NOT persist partial audio or send Done.
            removed.listenSession().discardWithoutFinalizing();
            log.info("Discarded unconfirmed offline stream session={} recordingId={} status={}",
                    session.getId(), removed.recordingId(), status);
            return;
        }
        asyncFinalizer.execute(() -> removed.listenSession().close(System.currentTimeMillis()));
        log.info("Closed stream session={} status={}", session.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("WebSocket transport error on session {}", session.getId(), exception);
        ActiveSession removed = sessions.remove(session.getId());
        if (removed == null || removed.closeStreamHandled().get()) {
            return;
        }
        if (removed.recordingId() != null) {
            removed.listenSession().discardWithoutFinalizing();
            return;
        }
        asyncFinalizer.execute(() -> removed.listenSession().close(System.currentTimeMillis()));
    }

    @Scheduled(fixedDelay = 5_000L)
    public void sweepSilenceTimeouts() {
        long now = System.currentTimeMillis();
        for (ActiveSession active : sessions.values()) {
            if (!active.offlineRecording()) {
                asyncFinalizer.execute(() -> active.listenSession().checkSilenceTimeout(now));
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        if (managedExecutor != null) {
            managedExecutor.shutdown();
        }
    }

    private void handleCloseStream(String sessionId, ActiveSession active) {
        long now = System.currentTimeMillis();
        if (active.recordingId() == null) {
            try {
                active.listenSession().close(now);
            } finally {
                sessions.remove(sessionId);
                closeQuietly(active.wsSession(), CloseStatus.NORMAL);
            }
            return;
        }

        long userId = active.listenSession().user().userId();
        String scopeKey = recordingScopeKey(userId);
        String recordingId = active.recordingId();
        String leaseKey = CUSTOM_STT_LEASE_PREFIX + scopeKey + ":" + recordingId;
        String ownerToken = UUID.randomUUID().toString();
        long leaseMs = Math.max(30_000L, properties.getSync().getLeaseMs());

        if (!syncLeaseStore.tryAcquire(leaseKey, ownerToken, leaseMs)) {
            // Another concurrent connection is finalizing this same recording_id; close without Done so client retries safely.
            active.listenSession().discardWithoutFinalizing();
            sessions.remove(sessionId);
            closeQuietly(active.wsSession(), CloseStatus.SERVICE_OVERLOAD);
            return;
        }

        try {
            Optional<SyncJobRecord> existing = syncJobStore.findByDeviceAndSequence(scopeKey, recordingId);
            if (existing.isPresent() && existing.get().status() == SyncJobStatus.COMPLETED) {
                active.listenSession().discardWithoutFinalizing();
                sendJson(active.wsSession(), buildDuplicateDone(userId, recordingId, existing.get()));
                closeQuietly(active.wsSession(), CloseStatus.NORMAL);
                return;
            }

            OmiListenSession.FinalizationResult result = active.listenSession().closeAndReport(now);
            syncJobStore.recordCompletedStreamJob(
                    userId,
                    scopeKey,
                    recordingId,
                    active.codec().codecId(),
                    active.sampleRate(),
                    active.language(),
                    result.conversationId());
            sendJson(
                    active.wsSession(),
                    new OmiProtocolDtos.CustomSttDoneDto(
                            "Done",
                            recordingId,
                            result.segmentCount(),
                            result.audioSeconds(),
                            false));
            closeQuietly(active.wsSession(), CloseStatus.NORMAL);
            log.info("Confirmed offline recording_id={} convId={} segments={} audioSeconds={}",
                    recordingId, result.conversationId(), result.segmentCount(), result.audioSeconds());
        } catch (RuntimeException ex) {
            log.warn("Failed to commit offline recording_id={} (omitting Done so client retries)", recordingId, ex);
            closeQuietly(active.wsSession(), CloseStatus.SERVER_ERROR);
        } finally {
            syncLeaseStore.release(leaseKey, ownerToken);
            sessions.remove(sessionId);
        }
    }

    private OmiProtocolDtos.CustomSttDoneDto buildDuplicateDone(long userId, String recordingId, SyncJobRecord existing) {
        int segmentCount = 0;
        double audioSeconds = 0.0;
        if (existing.conversationId() != null) {
            Optional<MemoryModels.ConversationDetail> detail =
                    memoryRepository.findConversationDetail(userId, existing.conversationId());
            if (detail.isPresent()) {
                segmentCount = detail.get().segments().size();
                audioSeconds = Math.round((detail.get().conversation().durationMs() / 1000.0) * 100.0) / 100.0;
            }
        }
        return new OmiProtocolDtos.CustomSttDoneDto("Done", recordingId, segmentCount, audioSeconds, true);
    }

    private void pushSegments(
            WebSocketSession session,
            boolean customSttMode,
            List<OmiProtocolDtos.TranscriptSegmentDto> segments) {
        if (customSttMode) {
            sendJson(session, new OmiProtocolDtos.CustomSttResultsDto("Results", segments));
        } else {
            sendJson(session, segments);
        }
    }

    private boolean isCustomSttMode(String requestPath, Map<String, String> params) {
        if (requestPath != null && requestPath.endsWith(OmiProtocolConstants.WS_CUSTOM_STT_PATH)) {
            return true;
        }
        String protocol = params.getOrDefault("protocol", params.getOrDefault("format", ""));
        return "custom_stt".equalsIgnoreCase(protocol) || "custom-stt".equalsIgnoreCase(protocol);
    }

    private String recordingScopeKey(long userId) {
        return "custom-stt-u" + userId;
    }

    private String normalizeRecordingId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return RECORDING_ID_PATTERN.matcher(trimmed).matches() ? trimmed : null;
    }

    private Instant parseOptionalInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            log.debug("Ignoring unparseable recorded_at value '{}'", raw);
            return null;
        }
    }

    private void sendJson(WebSocketSession session, Object payload) {
        if (!session.isOpen()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            session.sendMessage(new TextMessage(json));
        } catch (IOException | RuntimeException ex) {
            log.debug("Failed to push JSON frame to session {}", session.getId(), ex);
        }
    }

    private void closeQuietly(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException ignored) {
            // Session already closed.
        }
    }

    private int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private long parseLong(String raw, long fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private Long parseNullableLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private record ActiveSession(
            WebSocketSession wsSession,
            OmiListenSession listenSession,
            boolean customSttMode,
            boolean offlineRecording,
            String recordingId,
            OmiCodec codec,
            int sampleRate,
            String language,
            AtomicBoolean closeStreamHandled) {
    }
}
