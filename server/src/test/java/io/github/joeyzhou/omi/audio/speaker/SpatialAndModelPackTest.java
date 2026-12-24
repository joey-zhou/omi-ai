package io.github.joeyzhou.omi.audio.speaker;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.LocalSherpaAsrProvider;
import io.github.joeyzhou.omi.audio.OpenAiCompatibleAsrProvider;
import io.github.joeyzhou.omi.audio.model.CleanRoomModelRegistry;
import io.github.joeyzhou.omi.config.OmiProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("CC-BY-4.0", "VoxCeleb-1/2, LibriSpeech")).isTrue();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("CC-BY-NC-ND-4.0", "open speech")).isFalse();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("AGPL-3.0", "layout ocr")).isFalse();
        assertThat(CleanRoomModelRegistry.isPermissiveCleanRoom("Apache-2.0", "Trained with ST-CMDS and RAMC")).isFalse();

        Path manifest = Path.of("..", "docs", "models.manifest.example.json");
        if (!Files.isRegularFile(manifest)) {
            manifest = Path.of("docs", "models.manifest.example.json");
        }
        CleanRoomModelRegistry registry = new CleanRoomModelRegistry(new OmiProperties(), new ObjectMapper());
        List<CleanRoomModelRegistry.ModelPackStatus> packs = registry.loadFromManifest(manifest);
        assertThat(packs).isNotEmpty();
        assertThat(packs).allMatch(CleanRoomModelRegistry.ModelPackStatus::licenseCompliant);
        assertThat(packs).extracting(CleanRoomModelRegistry.ModelPackStatus::role)
                .contains("vad", "speaker", "asr_encoder", "asr_decoder", "asr_tokens");
    }

    @Test
    void localSherpaNeverEmitsPlaceholderTextAndDetectsCleanRoomBundles(@TempDir Path tempDir) throws Exception {
        OmiProperties props = new OmiProperties();
        props.getAsr().setSherpaModelDir(tempDir.resolve("missing").toString());
        LocalSherpaAsrProvider missing = new LocalSherpaAsrProvider(props);
        assertThat(missing.isModelReady()).isFalse();
        assertThat(missing.transcribe(new byte[16_000], "zh")).isEmpty();

        float[] samples = LocalSherpaAsrProvider.pcm16kMonoToFloatSamples(new byte[]{ 0x00, 0x40, 0x00, (byte) 0xC0 });
        assertThat(samples[0]).isCloseTo(0.5f, within(1e-4f));
        assertThat(samples[1]).isCloseTo(-0.5f, within(1e-4f));

        Path whisperDir = tempDir.resolve("whisper");
        Files.createDirectories(whisperDir);
        Files.writeString(whisperDir.resolve("tiny-encoder.int8.onnx"), "stub");
        Files.writeString(whisperDir.resolve("tiny-decoder.int8.onnx"), "stub");
        Files.writeString(whisperDir.resolve("tiny-tokens.txt"), "stub");
        Optional<LocalSherpaAsrProvider.SherpaModelBundle> whisper = LocalSherpaAsrProvider.detectModelBundle(whisperDir);
        assertThat(whisper).isPresent();
        assertThat(whisper.get().kind()).isEqualTo(LocalSherpaAsrProvider.ModelKind.WHISPER);

        Path zfDir = tempDir.resolve("zipformer");
        Files.createDirectories(zfDir);
        Files.writeString(zfDir.resolve("encoder-epoch-99-avg-1.int8.onnx"), "stub");
        Files.writeString(zfDir.resolve("decoder-epoch-99-avg-1.int8.onnx"), "stub");
        Files.writeString(zfDir.resolve("joiner-epoch-99-avg-1.int8.onnx"), "stub");
        Files.writeString(zfDir.resolve("tokens.txt"), "stub");
        Optional<LocalSherpaAsrProvider.SherpaModelBundle> zipformer = LocalSherpaAsrProvider.detectModelBundle(zfDir);
        assertThat(zipformer).isPresent();
        assertThat(zipformer.get().kind()).isEqualTo(LocalSherpaAsrProvider.ModelKind.ZIPFORMER_STREAMING);

        // Sidecar provider requires no API key and routes cleanly without placeholder fallback.
        OmiProperties sidecarProps = new OmiProperties();
        sidecarProps.getAsr().setProvider(OpenAiCompatibleAsrProvider.LOCAL_SIDECAR_PROVIDER_ID);
        sidecarProps.getAsr().setBaseUrl("http://local-asr:8000/v1");
        sidecarProps.getAsr().setApiKey("");
        assertThat(OpenAiCompatibleAsrProvider.isConfigured(sidecarProps.getAsr())).isTrue();

        OpenAiCompatibleAsrProvider remote = mock(OpenAiCompatibleAsrProvider.class);
        when(remote.transcribe(any(), anyString())).thenReturn("Real CPU sidecar transcription");
        try (var pool = Executors.newSingleThreadExecutor()) {
            AsrRouter router = new AsrRouter(sidecarProps, missing, remote, pool);
            assertThat(router.inspectStatus().ready()).isTrue();
            assertThat(router.inspectStatus().mode()).isEqualTo("LOCAL_SIDECAR");
            assertThat(router.transcribe(new byte[16_000], "zh")).isEqualTo("Real CPU sidecar transcription");

            sidecarProps.getAsr().setProvider(LocalSherpaAsrProvider.PROVIDER_ID);
            assertThat(router.inspectStatus().ready()).isFalse();
            assertThat(router.transcribe(new byte[16_000], "zh")).isEmpty();
        }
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
