package io.github.joeyzhou.omi.audio.speaker;

import io.github.joeyzhou.omi.audio.model.CleanRoomModelRegistry;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SpatialAndModelPackTest {

    @Test
    void circularDoaAngleDiffHandlesWrapAroundAndFusesSixConferenceSpeakers() {
        assertThat(SpatialSpeakerFusion.circularAngleDiffDeg(355.0, 5.0)).isCloseTo(10.0, within(1e-6));
        assertThat(SpatialSpeakerFusion.circularAngleDiffDeg(10.0, 190.0)).isCloseTo(180.0, within(1e-6));

        // 6 participants seated every 60 deg around a ReSpeaker XVF3800 with moderately similar voices
        SpeakerDiarizationService.DiarizationSession session = new SpeakerDiarizationService.DiarizationSession(
                List.of(), 0.72, 0.78, 10, 0.45, 22.0, null);

        int[] seats = { 0, 60, 120, 180, 240, 300 };
        Set<String> assigned = new HashSet<>();
        for (int i = 0; i < seats.length; i++) {
            float[] voice = makeSimilarVoice(i);
            SpeakerDiarizationService.SpeakerAssignment a = session.assignEmbedding(voice, seats[i]);
            assigned.add(a.speakerLabel());
        }
        assertThat(assigned).hasSize(6);

        // Speaker seated near 0 deg (356 deg slight head turn) maps back to Speaker A
        SpeakerDiarizationService.SpeakerAssignment wrapTurn =
                session.assignEmbedding(makeSimilarVoice(0), 356);
        assertThat(wrapTurn.speakerLabel()).isEqualTo("Speaker A");
    }

    @Test
    void cleanRoomRegistryAcceptsPermissiveAndRejectsNcNdOrAgplPacks() {
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("Apache-2.0", "Librispeech + Aishell-1")).isTrue();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("MIT", "Public clean-room speech")).isTrue();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("CC-BY-NC-ND-4.0", "open speech")).isFalse();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("AGPL-3.0", "layout ocr")).isFalse();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("Apache-2.0", "Trained with ST-CMDS and RAMC")).isFalse();
    }

    private static float[] makeSimilarVoice(int idx) {
        float[] v = new float[16];
        for (int i = 0; i < v.length; i++) {
            v[i] = 0.6f;
        }
        v[idx % v.length] = 1.15f;
        return SpeakerScorer.l2Normalize(v);
    }
}
