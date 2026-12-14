package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.SileroVadDetector;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.security.AuthUser;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OmiListenSessionTest {

    private final OmiAudioCodecNormalizer normalizer = new OmiAudioCodecNormalizer(new AudioCodecNormalizer());

    @Test
    void streamsSegmentsInRealTimeAndFinalizesAfterSilenceTimeout() {
        List<OmiProtocolDtos.TranscriptSegmentDto> pushedSegments = new ArrayList<>();
        List<OmiProtocolDtos.ListenEventDto> pushedEvents = new ArrayList<>();
        List<OmiListenSession.FinalizationSnapshot> finalized = new ArrayList<>();
        AtomicInteger asrCount = new AtomicInteger();

        OmiListenSession session = new OmiListenSession(
                new AuthUser(1L, "alice", "Alice"),
                "omi-dev-1",
                "mobile",
                OmiCodec.PCM16,
                1,
                "zh",
                160L,
                5_000L,
                normalizer,
                energyVad(),
                (pcm, lang) -> "Utterance #" + asrCount.incrementAndGet(),
                snapshot -> {
                    finalized.add(snapshot);
                    return 42L;
                },
                pushedSegments::addAll,
                pushedEvents::add);

        // Stream 480 ms of voiced audio followed by 320 ms of silence to trigger utterance completion.
        session.onAudioFrame(tonePcm16k(480, 12_000), 1_000L);
        session.onAudioFrame(silencePcm16k(320), 1_500L);

        assertThat(pushedSegments).hasSize(1);
        assertThat(pushedSegments.getFirst().text()).isEqualTo("Utterance #1");
        assertThat(pushedSegments.getFirst().endMs()).isGreaterThan(pushedSegments.getFirst().startMs());

        // Before silence timeout expires, conversation must stay open.
        assertThat(session.checkSilenceTimeout(5_000L)).isNull();
        assertThat(finalized).isEmpty();

        // Once silence timeout elapses, session finalizes and emits start + created events.
        Long convId = session.checkSilenceTimeout(7_000L);
        assertThat(convId).isEqualTo(42L);
        assertThat(finalized).hasSize(1);
        assertThat(finalized.getFirst().segments()).hasSize(1);
        assertThat(pushedEvents)
                .extracting(OmiProtocolDtos.ListenEventDto::type)
                .containsExactly("memory_processing_started", "memory_created");

        // Closing after finalization without new speech must not double-finalize.
        assertThat(session.close(8_000L)).isNull();
        assertThat(finalized).hasSize(1);
    }

    @Test
    void flushesTrailingSpeechOnCloseAndIgnoresSilentOnlySession() {
        List<OmiListenSession.FinalizationSnapshot> finalized = new ArrayList<>();
        List<OmiProtocolDtos.TranscriptSegmentDto> pushed = new ArrayList<>();

        OmiListenSession activeSpeech = new OmiListenSession(
                new AuthUser(2L, "bob", "Bob"),
                "omi-dev-2",
                "mobile",
                OmiCodec.PCM16,
                1,
                "en",
                500L,
                30_000L,
                normalizer,
                energyVad(),
                (pcm, lang) -> "Closing sentence",
                snapshot -> {
                    finalized.add(snapshot);
                    return 99L;
                },
                pushed::addAll,
                event -> {
                });

        // No trailing silence sent before disconnect; close() must flush and finalize.
        activeSpeech.onAudioFrame(tonePcm16k(640, 10_000), 1_000L);
        assertThat(pushed).isEmpty();
        Long convId = activeSpeech.close(2_000L);
        assertThat(convId).isEqualTo(99L);
        assertThat(pushed).hasSize(1);
        assertThat(finalized).hasSize(1);

        // Pure silence session must close cleanly without creating an empty conversation.
        OmiListenSession silentOnly = new OmiListenSession(
                new AuthUser(2L, "bob", "Bob"),
                "omi-dev-2",
                "mobile",
                OmiCodec.PCM16,
                1,
                "en",
                500L,
                30_000L,
                normalizer,
                energyVad(),
                (pcm, lang) -> "Should not run",
                snapshot -> {
                    finalized.add(snapshot);
                    return 100L;
                },
                segments -> {
                },
                event -> {
                });
        silentOnly.onAudioFrame(silencePcm16k(640), 1_000L);
        assertThat(silentOnly.close(2_000L)).isNull();
        assertThat(finalized).hasSize(1);
    }

    private VoiceActivityDetector energyVad() {
        return () -> frame -> {
            int samples = frame.length / 2;
            double sum = 0.0;
            for (int i = 0; i < samples; i++) {
                short s = (short) ((frame[i * 2] & 0xFF) | ((frame[i * 2 + 1] & 0xFF) << 8));
                double norm = s / 32768.0;
                sum += norm * norm;
            }
            float rms = (float) Math.sqrt(sum / Math.max(1, samples));
            return new VoiceActivityDetector.VadResult(rms >= 0.02f, rms);
        };
    }

    private byte[] tonePcm16k(int durationMs, int amplitude) {
        int frames = Math.max(1, (durationMs * AudioCodecNormalizer.BYTES_PER_MS) / SileroVadDetector.SILERO_FRAME_BYTES);
        int samples = frames * SileroVadDetector.SILERO_FRAME_SAMPLES;
        ByteBuffer buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            short val = (short) (Math.sin(2.0 * Math.PI * 300.0 * i / 16_000.0) * amplitude);
            buf.putShort(val);
        }
        return buf.array();
    }

    private byte[] silencePcm16k(int durationMs) {
        int frames = Math.max(1, (durationMs * AudioCodecNormalizer.BYTES_PER_MS) / SileroVadDetector.SILERO_FRAME_BYTES);
        return new byte[frames * SileroVadDetector.SILERO_FRAME_BYTES];
    }
}
