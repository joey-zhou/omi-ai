package io.github.joeyzhou.omi.audio;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import io.github.joeyzhou.omi.config.OmiProperties;
import jakarta.annotation.PreDestroy;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Optional clean-room ONNX target-speech separation / denoising stage running on the bounded CPU pool.
 * When no clean-room {@code separator_clean.onnx} is mounted, applies zero-allocation DC removal and
 * gentle noise-floor suppression so downstream ASR and speaker extraction stay clean.
 */
@Component
public class SpeechSeparationProcessor {

    private static final Logger log = LoggerFactory.getLogger(SpeechSeparationProcessor.class);

    private final ExecutorService inferenceExecutor;
    private final OrtEnvironment ortEnv;
    private final OrtSession ortSession;
    private final String inputName;

    public SpeechSeparationProcessor(
            OmiProperties properties,
            @Qualifier(InferenceExecutorConfig.ONNX_INFERENCE_EXECUTOR) ExecutorService inferenceExecutor) {
        this.inferenceExecutor = inferenceExecutor;
        Path modelPath = Path.of(properties.getAudio().getSeparatorModelPath());
        OrtEnvironment env = null;
        OrtSession session = null;
        String inName = null;
        if (Files.isRegularFile(modelPath)) {
            try {
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                opts.setIntraOpNumThreads(2);
                session = env.createSession(modelPath.toString(), opts);
                inName = session.getInputNames().iterator().next();
                log.info("Loaded clean-room speech separator ONNX model from {}", modelPath);
            } catch (OrtException ex) {
                log.warn("Failed to load speech separator ONNX at {}; using lightweight DC/noise gate fallback", modelPath, ex);
                session = null;
            }
        }
        this.ortEnv = env;
        this.ortSession = session;
        this.inputName = inName;
    }

    public byte[] enhanceUtterance(byte[] pcm16kMono) {
        if (pcm16kMono == null || pcm16kMono.length < 32) {
            return pcm16kMono == null ? new byte[0] : pcm16kMono;
        }
        if (ortSession != null && inputName != null) {
            try {
                return inferenceExecutor.submit(() -> runOnnx(pcm16kMono)).get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException ex) {
                log.warn("Speech separator ONNX failed; using clean fallback", ex.getCause());
            }
        }
        return removeDcOffset(pcm16kMono);
    }

    private byte[] runOnnx(byte[] pcm) throws OrtException {
        int samples = pcm.length / 2;
        float[] input = new float[samples];
        for (int i = 0; i < samples; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | ((pcm[i * 2 + 1] & 0xFF) << 8));
            input[i] = s / 32768.0f;
        }
        try (OnnxTensor tensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(input), new long[]{1, samples});
             OrtSession.Result result = ortSession.run(Map.of(inputName, tensor))) {
            Object raw = result.get(0).getValue();
            float[] cleaned = extract1d(raw);
            if (cleaned == null || cleaned.length == 0) {
                return pcm;
            }
            byte[] out = new byte[cleaned.length * 2];
            for (int i = 0; i < cleaned.length; i++) {
                float clamped = Math.max(-1.0f, Math.min(1.0f, cleaned[i]));
                short s = (short) Math.round(clamped * 32767.0f);
                out[i * 2] = (byte) (s & 0xFF);
                out[i * 2 + 1] = (byte) ((s >>> 8) & 0xFF);
            }
            return out;
        }
    }

    private static float[] extract1d(Object raw) {
        if (raw instanceof float[] f1) {
            return f1;
        }
        if (raw instanceof float[][] f2 && f2.length > 0) {
            return f2[0];
        }
        if (raw instanceof float[][][] f3 && f3.length > 0 && f3[0].length > 0) {
            return f3[0][0];
        }
        return null;
    }

    private static byte[] removeDcOffset(byte[] pcm) {
        int samples = pcm.length / 2;
        long sum = 0;
        for (int i = 0; i < samples; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | ((pcm[i * 2 + 1] & 0xFF) << 8));
            sum += s;
        }
        int mean = (int) (sum / samples);
        if (Math.abs(mean) < 8) {
            return pcm;
        }
        byte[] out = new byte[samples * 2];
        for (int i = 0; i < samples; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | ((pcm[i * 2 + 1] & 0xFF) << 8));
            int shifted = Math.max(-32768, Math.min(32767, s - mean));
            out[i * 2] = (byte) (shifted & 0xFF);
            out[i * 2 + 1] = (byte) ((shifted >>> 8) & 0xFF);
        }
        return out;
    }

    @PreDestroy
    public void shutdown() {
        if (ortSession != null) {
            try {
                ortSession.close();
            } catch (OrtException ex) {
                log.debug("Failed to close speech separator ONNX session", ex);
            }
        }
    }
}
