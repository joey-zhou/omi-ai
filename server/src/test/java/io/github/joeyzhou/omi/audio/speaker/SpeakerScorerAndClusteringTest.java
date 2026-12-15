package io.github.joeyzhou.omi.audio.speaker;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SpeakerScorerAndClusteringTest {

    @Test
    void whiteningAndAsNormRemainSymmetricAndCalibrateCohortBias() {
        float[] mean = new float[]{1.0f, 1.0f, 1.0f, 1.0f};
        float[] invStd = new float[]{1.0f, 1.0f, 1.0f, 1.0f};

        float[] a = SpeakerScorer.whiten(new float[]{2.0f, 1.0f, 1.0f, 1.0f}, mean, invStd);
        float[] b = SpeakerScorer.whiten(new float[]{1.9f, 1.1f, 1.0f, 1.0f}, mean, invStd);
        float[] impostor = SpeakerScorer.whiten(new float[]{1.0f, 1.0f, 2.0f, 1.0f}, mean, invStd);

        List<float[]> cohort = List.of(
                SpeakerScorer.l2Normalize(new float[]{0.0f, 1.0f, 0.2f, 0.1f}),
                SpeakerScorer.l2Normalize(new float[]{0.1f, 0.1f, 1.0f, 0.2f}),
                SpeakerScorer.l2Normalize(new float[]{0.0f, 0.2f, 0.1f, 1.0f}),
                SpeakerScorer.l2Normalize(new float[]{-0.3f, 0.7f, 0.5f, 0.2f}));

        SpeakerScorer.ScoreResult ab = SpeakerScorer.scoreWithAsNorm(a, b, cohort, 3);
        SpeakerScorer.ScoreResult ba = SpeakerScorer.scoreWithAsNorm(b, a, cohort, 3);
        SpeakerScorer.ScoreResult imp = SpeakerScorer.scoreWithAsNorm(a, impostor, cohort, 3);

        assertThat(ab.asNormZ()).isCloseTo(ba.asNormZ(), within(1e-6));
        assertThat(ab.calibratedScore()).isGreaterThan(0.85);
        assertThat(imp.calibratedScore()).isLessThan(0.35);

        // Edge boundary: zero vectors and mismatched dimensions return 0 cleanly without NaN.
        assertThat(SpeakerScorer.cosineSimilarity(new float[]{0, 0}, new float[]{1, 0})).isZero();
        assertThat(SpeakerScorer.cosineSimilarity(new float[]{1, 0}, new float[]{1, 0, 0})).isZero();
    }

    @Test
    void diarizationMatchesKnownVoiceprintsAndClustersUnknownSpeakersIntoLabels() {
        float[] aliceVec = SpeakerScorer.l2Normalize(new float[]{1.0f, 0.0f, 0.0f, 0.0f});
        float[] bobVec = SpeakerScorer.l2Normalize(new float[]{0.0f, 1.0f, 0.0f, 0.0f});
        float[] unknown1 = SpeakerScorer.l2Normalize(new float[]{0.0f, 0.0f, 1.0f, 0.0f});
        float[] unknown1Variant = SpeakerScorer.l2Normalize(new float[]{0.0f, 0.0f, 0.96f, 0.28f});
        float[] unknown2 = SpeakerScorer.l2Normalize(new float[]{0.0f, 0.0f, 0.0f, 1.0f});

        List<SpeakerProfileRepository.SpeakerProfile> known = List.of(
                new SpeakerProfileRepository.SpeakerProfile(10L, 1L, "Alice", aliceVec, 3, false),
                new SpeakerProfileRepository.SpeakerProfile(11L, 1L, "Bob", bobVec, 2, false));

        SpeakerDiarizationService.DiarizationSession session =
                new SpeakerDiarizationService.DiarizationSession(known, 0.65, 0.60, 10, null);

        SpeakerDiarizationService.SpeakerAssignment hitAlice =
                session.assignEmbedding(new float[]{0.98f, 0.10f, 0.05f, 0.0f});
        assertThat(hitAlice.speakerId()).isEqualTo(10L);
        assertThat(hitAlice.speakerLabel()).isEqualTo("Alice");

        SpeakerDiarizationService.SpeakerAssignment firstAnon = session.assignEmbedding(unknown1);
        SpeakerDiarizationService.SpeakerAssignment sameAnon = session.assignEmbedding(unknown1Variant);
        SpeakerDiarizationService.SpeakerAssignment secondAnon = session.assignEmbedding(unknown2);

        assertThat(firstAnon.speakerId()).isNull();
        assertThat(firstAnon.speakerLabel()).isEqualTo("Speaker A");
        assertThat(sameAnon.speakerLabel()).isEqualTo("Speaker A");
        assertThat(secondAnon.speakerLabel()).isEqualTo("Speaker B");
    }

    @Test
    void localSpectralExtractorSeparatesDistinctVocalPitchBands() {
        byte[] lowVoice = synthHarmonicVoice(135.0, 500);
        byte[] lowVoiceRepeat = synthHarmonicVoice(138.0, 500);
        byte[] highVoice = synthHarmonicVoice(310.0, 500);

        float[] embLow1 = SpeakerEmbeddingExtractor.extractSpectralEmbedding(toFloat(lowVoice));
        float[] embLow2 = SpeakerEmbeddingExtractor.extractSpectralEmbedding(toFloat(lowVoiceRepeat));
        float[] embHigh = SpeakerEmbeddingExtractor.extractSpectralEmbedding(toFloat(highVoice));

        double sameSpeaker = SpeakerScorer.cosineSimilarity(embLow1, embLow2);
        double diffSpeaker = SpeakerScorer.cosineSimilarity(embLow1, embHigh);
        assertThat(sameSpeaker).isGreaterThan(0.90);
        assertThat(sameSpeaker).isGreaterThan(diffSpeaker + 0.20);
    }

    private byte[] synthHarmonicVoice(double f0Hz, int durationMs) {
        int samples = 16 * durationMs;
        ByteBuffer buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            double t = i / 16_000.0;
            double v = 0.6 * Math.sin(2 * Math.PI * f0Hz * t)
                    + 0.3 * Math.sin(2 * Math.PI * f0Hz * 2.0 * t)
                    + 0.15 * Math.sin(2 * Math.PI * f0Hz * 3.0 * t);
            buf.putShort((short) (v * 14_000));
        }
        return buf.array();
    }

    private float[] toFloat(byte[] pcm) {
        float[] out = new float[pcm.length / 2];
        for (int i = 0; i < out.length; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | ((pcm[i * 2 + 1] & 0xFF) << 8));
            out[i] = s / 32768.0f;
        }
        return out;
    }
}
