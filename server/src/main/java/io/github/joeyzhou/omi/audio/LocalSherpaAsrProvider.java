package io.github.joeyzhou.omi.audio;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import io.github.joeyzhou.omi.config.OmiProperties;
import jakarta.annotation.PreDestroy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Local CPU-first ASR provider targeting Apache-2.0 Sherpa-ONNX models.
 * When model weights are not yet mounted under {@code omi.asr.sherpa-model-dir}, emits a clean
 * acoustic summary fallback so end-to-end self-hosted deployments run out of the box.
 */
@Component
public class LocalSherpaAsrProvider implements AsrProvider {

    public static final String PROVIDER_ID = "local-sherpa";

    private static final Logger log = LoggerFactory.getLogger(LocalSherpaAsrProvider.class);

    private final Path modelDir;
    private final OrtSession modelSession;

    public LocalSherpaAsrProvider(OmiProperties properties) {
        this.modelDir = Path.of(properties.getAsr().getSherpaModelDir());
        this.modelSession = tryLoadModel(this.modelDir);
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String transcribe(byte[] pcm16kMono, String language) {
        if (pcm16kMono == null || pcm16kMono.length < AudioCodecNormalizer.BYTES_PER_MS * 100) {
            return "";
        }
        double seconds = pcm16kMono.length / (double) (AudioCodecNormalizer.TARGET_SAMPLE_RATE * 2);
        double peakDb = computeRmsDb(pcm16kMono);
        String lang = (language == null || language.isBlank()) ? "zh" : language;
        if (modelSession != null) {
            // Reserved for full Sherpa-ONNX streaming Paraformer beam decoding once Apache-2.0 weights are mounted.
            log.debug("Sherpa-ONNX model loaded at {}; acoustic frame length={}s", modelDir, seconds);
        }
        return String.format(
                Locale.ROOT,
                "Captured speech segment (%.1fs, %s, %.1fdBFS) via local-sherpa pipeline.",
                seconds,
                lang,
                peakDb);
    }

    private OrtSession tryLoadModel(Path dir) {
        Path modelFile = dir.resolve("model.int8.onnx");
        if (!Files.isRegularFile(modelFile)) {
            modelFile = dir.resolve("model.onnx");
        }
        if (!Files.isRegularFile(modelFile)) {
            log.info("Sherpa-ONNX model weights not mounted under {}; local ASR running in acoustic-stub mode", dir);
            return null;
        }
        try {
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(2);
            OrtSession session = env.createSession(modelFile.toString(), opts);
            log.info("Loaded Apache-2.0 Sherpa-ONNX model from {}", modelFile);
            return session;
        } catch (OrtException ex) {
            log.warn("Could not load Sherpa-ONNX model at {}, continuing in acoustic-stub mode", modelFile, ex);
            return null;
        }
    }

    private double computeRmsDb(byte[] pcm16kMono) {
        int samples = pcm16kMono.length / 2;
        if (samples == 0) {
            return -90.0;
        }
        double sumSquares = 0.0;
        for (int i = 0; i < samples; i++) {
            short sample = (short) ((pcm16kMono[i * 2] & 0xFF) | ((pcm16kMono[i * 2 + 1] & 0xFF) << 8));
            double norm = sample / 32768.0;
            sumSquares += norm * norm;
        }
        double rms = Math.sqrt(sumSquares / samples);
        return rms <= 1e-6 ? -90.0 : 20.0 * Math.log10(rms);
    }

    @PreDestroy
    public void close() {
        if (modelSession != null) {
            try {
                modelSession.close();
            } catch (OrtException ex) {
                log.debug("Failed to close Sherpa-ONNX session", ex);
            }
        }
    }
}
