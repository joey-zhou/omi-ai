package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.SpeechUtterance;
import io.github.joeyzhou.omi.audio.SpeechUtteranceBuffer;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.audio.speaker.SpatialSpeakerFusion;
import io.github.joeyzhou.omi.audio.speaker.SpeakerDiarizationService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.security.AuthUser;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Transport-agnostic {@code /v4/listen} session state machine managing per-connection decoding,
 * VAD utterance emission, real-time transcript streaming, and silence-timeout / close finalization.
 */
public class OmiListenSession {

    private final AuthUser user;
    private final Long spaceId;
    private final String deviceId;
    private final String source;
    private final OmiCodec codec;
    private final String language;
    private final long conversationTimeoutMs;

    private final AudioCodecNormalizer.SessionDecoder decoder;
    private final SpeechUtteranceBuffer utteranceBuffer;
    private final UnaryOperator<byte[]> speechEnhancer;
    private final BiFunction<byte[], String, String> transcriber;
    private final BiFunction<byte[], Integer, SpeakerDiarizationService.SpeakerAssignment> speakerIdentifier;
    private final Function<float[], String> embeddingSerializer;
    private final FinalizeHandler finalizeHandler;
    private final Consumer<List<OmiProtocolDtos.TranscriptSegmentDto>> segmentSink;
    private final Consumer<OmiProtocolDtos.ListenEventDto> eventSink;

    private final ByteArrayOutputStream activePcm = new ByteArrayOutputStream();
    private final List<MemoryModels.DraftSegment> activeSegments = new ArrayList<>();

    private Instant conversationStartedAt;
    private long lastSpeechActivityMs;
    private Integer latestDoaAngleDeg;
    private int nextSegmentSeq = 0;
    private boolean closed = false;

    public OmiListenSession(
            AuthUser user,
            String deviceId,
            String source,
            OmiCodec codec,
            int channels,
            String language,
            long utteranceSilenceMs,
            long conversationTimeoutMs,
            OmiAudioCodecNormalizer normalizer,
            VoiceActivityDetector vadDetector,
            BiFunction<byte[], String, String> transcriber,
            FinalizeHandler finalizeHandler,
            Consumer<List<OmiProtocolDtos.TranscriptSegmentDto>> segmentSink,
            Consumer<OmiProtocolDtos.ListenEventDto> eventSink) {
        this(user, null, deviceId, source, codec, channels, language, utteranceSilenceMs, conversationTimeoutMs,
                normalizer, vadDetector, UnaryOperator.identity(), transcriber,
                (pcm, doa) -> new SpeakerDiarizationService.SpeakerAssignment(null, "Speaker A", new float[0], 0.0),
                vec -> null,
                finalizeHandler, segmentSink, eventSink);
    }

    public OmiListenSession(
            AuthUser user,
            Long spaceId,
            String deviceId,
            String source,
            OmiCodec codec,
            int channels,
            String language,
            long utteranceSilenceMs,
            long conversationTimeoutMs,
            OmiAudioCodecNormalizer normalizer,
            VoiceActivityDetector vadDetector,
            UnaryOperator<byte[]> speechEnhancer,
            BiFunction<byte[], String, String> transcriber,
            BiFunction<byte[], Integer, SpeakerDiarizationService.SpeakerAssignment> speakerIdentifier,
            Function<float[], String> embeddingSerializer,
            FinalizeHandler finalizeHandler,
            Consumer<List<OmiProtocolDtos.TranscriptSegmentDto>> segmentSink,
            Consumer<OmiProtocolDtos.ListenEventDto> eventSink) {
        this.user = user;
        this.spaceId = spaceId;
        this.deviceId = deviceId;
        this.source = source;
        this.codec = codec;
        this.language = (language == null || language.isBlank()) ? "zh" : language;
        this.conversationTimeoutMs = Math.max(1_000L, conversationTimeoutMs);
        this.decoder = normalizer.newSessionDecoder(codec, channels);
        this.utteranceBuffer = new SpeechUtteranceBuffer(vadDetector.newSession(), utteranceSilenceMs);
        this.speechEnhancer = speechEnhancer == null ? UnaryOperator.identity() : speechEnhancer;
        this.transcriber = transcriber;
        this.speakerIdentifier = speakerIdentifier;
        this.embeddingSerializer = embeddingSerializer;
        this.finalizeHandler = finalizeHandler;
        this.segmentSink = segmentSink;
        this.eventSink = eventSink;
    }

    /**
     * Records the latest 360-degree Direction-of-Arrival angle reported by a conference-room mic array.
     */
    public synchronized void onDoaAngle(int angleDeg) {
        this.latestDoaAngleDeg = SpatialSpeakerFusion.normalizeAngle(angleDeg);
    }

    public synchronized void onAudioFrame(byte[] rawPayload, long nowMs) {
        if (closed || rawPayload == null || rawPayload.length == 0) {
            return;
        }
        byte[] pcm16k = decoder.decode(rawPayload);
        if (pcm16k.length == 0) {
            return;
        }
        if (conversationStartedAt == null) {
            conversationStartedAt = Instant.ofEpochMilli(nowMs);
        }
        activePcm.writeBytes(pcm16k);
        List<SpeechUtterance> utterances = utteranceBuffer.accept(pcm16k);
        for (SpeechUtterance utterance : utterances) {
            handleUtterance(utterance, nowMs);
        }
    }

    /**
     * Checks whether an active conversation with captured segments has been silent past the configured timeout.
     */
    public Long checkSilenceTimeout(long nowMs) {
        FinalizationSnapshot snapshot = null;
        synchronized (this) {
            if (closed || activeSegments.isEmpty()) {
                return null;
            }
            if (lastSpeechActivityMs > 0L && nowMs - lastSpeechActivityMs >= conversationTimeoutMs) {
                SpeechUtterance tail = utteranceBuffer.flush();
                if (tail != null) {
                    handleUtterance(tail, nowMs);
                }
                snapshot = detachActiveConversation();
            }
        }
        return snapshot == null ? null : executeFinalization(snapshot);
    }

    /**
     * Explicitly finalizes the current conversation while keeping the WebSocket session open.
     */
    public Long finalizeActiveConversation(long nowMs) {
        FinalizationSnapshot snapshot;
        synchronized (this) {
            if (closed) {
                return null;
            }
            SpeechUtterance tail = utteranceBuffer.flush();
            if (tail != null) {
                handleUtterance(tail, nowMs);
            }
            snapshot = detachActiveConversation();
        }
        return snapshot == null ? null : executeFinalization(snapshot);
    }

    /**
     * Flushes any trailing speech, finalizes buffered conversation data, and closes the session.
     */
    public Long close(long nowMs) {
        FinalizationSnapshot snapshot;
        synchronized (this) {
            if (closed) {
                return null;
            }
            SpeechUtterance tail = utteranceBuffer.flush();
            if (tail != null) {
                handleUtterance(tail, nowMs);
            }
            snapshot = detachActiveConversation();
            closed = true;
        }
        return snapshot == null ? null : executeFinalization(snapshot);
    }

    public AuthUser user() {
        return user;
    }

    public OmiCodec codec() {
        return codec;
    }

    private void handleUtterance(SpeechUtterance utterance, long nowMs) {
        byte[] enhancedPcm = speechEnhancer.apply(utterance.pcm16kMono());
        String text = transcriber.apply(enhancedPcm, language);
        if (text == null || text.isBlank()) {
            return;
        }
        String trimmed = text.trim();
        Integer doa = latestDoaAngleDeg;
        SpeakerDiarizationService.SpeakerAssignment assignment = speakerIdentifier.apply(enhancedPcm, doa);
        Long speakerId = assignment == null ? null : assignment.speakerId();
        String speakerLabel = (assignment == null || assignment.speakerLabel() == null || assignment.speakerLabel().isBlank())
                ? "Speaker A"
                : assignment.speakerLabel();
        String embeddingJson = (assignment == null || assignment.embedding() == null || assignment.embedding().length == 0)
                ? null
                : embeddingSerializer.apply(assignment.embedding());

        int seq = nextSegmentSeq++;
        MemoryModels.DraftSegment draft = new MemoryModels.DraftSegment(
                seq,
                speakerId,
                speakerLabel,
                false,
                trimmed,
                utterance.startMs(),
                utterance.endMs(),
                embeddingJson,
                doa);
        activeSegments.add(draft);
        lastSpeechActivityMs = nowMs;

        OmiProtocolDtos.TranscriptSegmentDto dto = new OmiProtocolDtos.TranscriptSegmentDto(
                "seg_" + seq,
                trimmed,
                speakerLabel,
                speakerId == null ? 0 : speakerId.intValue(),
                false,
                utterance.startMs() / 1000.0,
                utterance.endMs() / 1000.0,
                utterance.startMs(),
                utterance.endMs(),
                doa,
                Map.of());
        segmentSink.accept(List.of(dto));
    }

    private FinalizationSnapshot detachActiveConversation() {
        if (activeSegments.isEmpty() && activePcm.size() == 0) {
            return null;
        }
        if (activeSegments.isEmpty()) {
            // Audio was received without recognizable speech segments; discard empty buffer cleanly.
            activePcm.reset();
            conversationStartedAt = null;
            return null;
        }
        byte[] pcmCopy = activePcm.toByteArray();
        List<MemoryModels.DraftSegment> segmentsCopy = List.copyOf(activeSegments);
        Instant started = conversationStartedAt == null ? Instant.now() : conversationStartedAt;
        long durationMs = pcmCopy.length / AudioCodecNormalizer.BYTES_PER_MS;

        activePcm.reset();
        activeSegments.clear();
        conversationStartedAt = null;
        lastSpeechActivityMs = 0L;
        nextSegmentSeq = 0;

        return new FinalizationSnapshot(
                user.userId(),
                spaceId,
                deviceId,
                source,
                language,
                started,
                durationMs,
                pcmCopy,
                segmentsCopy);
    }

    private Long executeFinalization(FinalizationSnapshot snapshot) {
        eventSink.accept(new OmiProtocolDtos.ListenEventDto("memory_processing_started", null, null));
        long conversationId = finalizeHandler.finalizeConversation(snapshot);
        eventSink.accept(new OmiProtocolDtos.ListenEventDto("memory_created", conversationId, null));
        return conversationId;
    }

    public record FinalizationSnapshot(
            long userId,
            Long spaceId,
            String deviceId,
            String source,
            String language,
            Instant startedAt,
            long durationMs,
            byte[] pcm16kMono,
            List<MemoryModels.DraftSegment> segments) {
    }

    @FunctionalInterface
    public interface FinalizeHandler {
        long finalizeConversation(FinalizationSnapshot snapshot);
    }
}
