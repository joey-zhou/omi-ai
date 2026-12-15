package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.SpeechSeparationProcessor;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.audio.speaker.SpeakerDiarizationService;
import io.github.joeyzhou.omi.audio.speaker.SpeakerProfileRepository;
import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * Real-time {@code WS /v4/listen} handler bridging Omi wearable binary audio streams to
 * codec normalization, VAD, ASR, and async conversation finalization into MySQL + Qdrant.
 */
@Component
public class OmiListenWebSocketHandler extends AbstractWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(OmiListenWebSocketHandler.class);
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 512 * 1024;

    private final OmiAudioCodecNormalizer codecNormalizer;
    private final VoiceActivityDetector vadDetector;
    private final SpeechSeparationProcessor speechSeparator;
    private final AsrRouter asrRouter;
    private final SpeakerDiarizationService diarizationService;
    private final SpeakerProfileRepository speakerProfileRepository;
    private final ConversationLifecycleService lifecycleService;
    private final TeamSpaceService teamSpaceService;
    private final OmiProperties properties;
    private final ObjectMapper objectMapper;

    private final Map<String, ActiveSession> sessions = new ConcurrentHashMap<>();
    private final ExecutorService asyncFinalizer = Executors.newVirtualThreadPerTaskExecutor();

    public OmiListenWebSocketHandler(
            OmiAudioCodecNormalizer codecNormalizer,
            VoiceActivityDetector vadDetector,
            SpeechSeparationProcessor speechSeparator,
            AsrRouter asrRouter,
            SpeakerDiarizationService diarizationService,
            SpeakerProfileRepository speakerProfileRepository,
            ConversationLifecycleService lifecycleService,
            TeamSpaceService teamSpaceService,
            OmiProperties properties,
            ObjectMapper objectMapper) {
        this.codecNormalizer = codecNormalizer;
        this.vadDetector = vadDetector;
        this.speechSeparator = speechSeparator;
        this.asrRouter = asrRouter;
        this.diarizationService = diarizationService;
        this.speakerProfileRepository = speakerProfileRepository;
        this.lifecycleService = lifecycleService;
        this.teamSpaceService = teamSpaceService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void afterConnectionEstablished(WebSocketSession rawSession) {
        AuthUser user = (AuthUser) rawSession.getAttributes().get(OmiHandshakeInterceptor.ATTR_AUTH_USER);
        Map<String, String> params = (Map<String, String>) rawSession.getAttributes()
                .getOrDefault(OmiHandshakeInterceptor.ATTR_QUERY_PARAMS, Map.of());
        if (user == null) {
            closeQuietly(rawSession, CloseStatus.POLICY_VIOLATION);
            return;
        }

        int sampleRate = parseInt(params.get("sample_rate"), 16_000);
        int channels = Math.max(1, parseInt(params.get("channels"), 1));
        String codecParam = params.getOrDefault("codec", "pcm16");
        OmiCodec codec;
        try {
            codec = OmiCodec.fromQuery(codecParam, sampleRate);
        } catch (IllegalArgumentException ex) {
            log.warn("Rejecting /v4/listen session {} due to unsupported codec '{}'", rawSession.getId(), codecParam);
            closeQuietly(rawSession, CloseStatus.BAD_DATA);
            return;
        }

        String source = params.getOrDefault("source", "mobile");
        String language = params.getOrDefault("language", "zh");
        String deviceId = params.getOrDefault("device_id", params.getOrDefault("uid", "omi-" + user.userId()));
        Long spaceId = parseNullableLong(params.get("space_id"));
        if (spaceId != null) {
            try {
                teamSpaceService.requireEdit(user.userId(), spaceId);
            } catch (RuntimeException ex) {
                log.warn("Rejecting /v4/listen session {} due to forbidden space_id={}", rawSession.getId(), spaceId);
                closeQuietly(rawSession, CloseStatus.POLICY_VIOLATION);
                return;
            }
        }
        long timeoutSec = parseLong(
                params.get("conversation_timeout"),
                properties.getAudio().getConversationSilenceTimeoutSec());

        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);

        SpeakerDiarizationService.DiarizationSession speakerSession =
                diarizationService.newSession(user.userId());

        OmiListenSession listenSession = new OmiListenSession(
                user,
                spaceId,
                deviceId,
                source,
                codec,
                channels,
                language,
                properties.getAudio().getUtteranceSilenceMs(),
                timeoutSec * 1000L,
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
                segments -> sendJson(safeSession, segments),
                event -> sendJson(safeSession, event));

        sessions.put(rawSession.getId(), new ActiveSession(safeSession, listenSession));
        sendJson(safeSession, new OmiProtocolDtos.ListenEventDto(
                "session_ready",
                null,
                "codec=" + codec.wireName() + ",sample_rate=16000"));
        log.info("Opened /v4/listen session={} user={} codec={} source={}",
                rawSession.getId(), user.username(), codec.wireName(), source);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        ActiveSession active = sessions.get(session.getId());
        if (active == null) {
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
            } else if ("finalize".equalsIgnoreCase(type)) {
                asyncFinalizer.submit(() -> active.listenSession().finalizeActiveConversation(System.currentTimeMillis()));
            }
        } catch (RuntimeException ex) {
            log.debug("Ignoring malformed control text frame on session {}", session.getId(), ex);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ActiveSession removed = sessions.remove(session.getId());
        if (removed != null) {
            asyncFinalizer.submit(() -> removed.listenSession().close(System.currentTimeMillis()));
            log.info("Closed /v4/listen session={} status={}", session.getId(), status);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("WebSocket transport error on session {}", session.getId(), exception);
        ActiveSession removed = sessions.remove(session.getId());
        if (removed != null) {
            asyncFinalizer.submit(() -> removed.listenSession().close(System.currentTimeMillis()));
        }
    }

    @Scheduled(fixedDelay = 5_000L)
    public void sweepSilenceTimeouts() {
        long now = System.currentTimeMillis();
        for (ActiveSession active : sessions.values()) {
            asyncFinalizer.submit(() -> active.listenSession().checkSilenceTimeout(now));
        }
    }

    @PreDestroy
    public void shutdown() {
        asyncFinalizer.shutdown();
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
            session.close(status);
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

    private record ActiveSession(WebSocketSession wsSession, OmiListenSession listenSession) {
    }
}
