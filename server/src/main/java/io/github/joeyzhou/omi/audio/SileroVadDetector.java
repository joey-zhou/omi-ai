package io.github.joeyzhou.omi.audio;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import io.github.joeyzhou.omi.config.OmiProperties;
import jakarta.annotation.PreDestroy;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Silero VAD detector executing ONNX inference on the bounded platform pool when
 * {@code silero_vad.onnx} (MIT) is present, with deterministic RMS energy fallback otherwise.
 */
@Component
public class SileroVadDetector implements VoiceActivityDetector {

    public static final int SILERO_FRAME_SAMPLES = 512;
    public static final int SILERO_FRAME_BYTES = SILERO_FRAME_SAMPLES * 2;

    private static final Logger log = LoggerFactory.getLogger(SileroVadDetector.class);

    private final ExecutorService inferenceExecutor;
    private final float speechThreshold;
    private final float energyThreshold;
    private final OrtEnvironment ortEnv;
    private final OrtSession ortSession;
    private final boolean sileroV5Layout;

    public SileroVadDetector(
            OmiProperties properties,
            @Qualifier(InferenceExecutorConfig.ONNX_INFERENCE_EXECUTOR) ExecutorService inferenceExecutor) {
        this.inferenceExecutor = inferenceExecutor;
        this.speechThreshold = properties.getAudio().getVadSpeechThreshold();
        this.energyThreshold = properties.getAudio().getVadEnergyThreshold();

        Path modelPath = Path.of(properties.getAudio().getSileroVadModelPath());
        OrtEnvironment env = null;
        OrtSession session = null;
        boolean v5 = false;
        if (Files.isRegularFile(modelPath)) {
            try {
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                opts.setIntraOpNumThreads(1);
                session = env.createSession(modelPath.toString(), opts);
                Set<String> inputs = session.getInputNames();
                v5 = inputs.contains("state");
                log.info("Loaded Silero VAD ONNX model from {} (layout={})", modelPath, v5 ? "v5" : "v4");
            } catch (OrtException ex) {
                log.warn("Failed to load Silero VAD ONNX model at {}, using energy VAD fallback", modelPath, ex);
                session = null;
            }
        } else {
            log.info("Silero VAD model not found at {}; using adaptive RMS energy VAD fallback", modelPath);
        }
        this.ortEnv = env;
        this.ortSession = session;
        this.sileroV5Layout = v5;
    }

    @Override
    public VadSession newSession() {
        if (ortSession == null) {
            return this::detectByEnergy;
        }
        return new OnnxVadSession();
    }

    private VadResult detectByEnergy(byte[] pcm16kFrame) {
        int samples = pcm16kFrame.length / 2;
        if (samples == 0) {
            return new VadResult(false, 0.0f);
        }
        double sumSquares = 0.0;
        for (int i = 0; i < samples; i++) {
            short sample = (short) ((pcm16kFrame[i * 2] & 0xFF) | ((pcm16kFrame[i * 2 + 1] & 0xFF) << 8));
            double norm = sample / 32768.0;
            sumSquares += norm * norm;
        }
        float rms = (float) Math.sqrt(sumSquares / samples);
        float probability = Math.min(1.0f, rms / Math.max(0.001f, energyThreshold * 2.0f));
        return new VadResult(rms >= energyThreshold, probability);
    }

    @PreDestroy
    public void shutdown() {
        if (ortSession != null) {
            try {
                ortSession.close();
            } catch (OrtException ex) {
                log.debug("Failed to close Silero VAD ONNX session", ex);
            }
        }
    }

    private final class OnnxVadSession implements VadSession {

        // Silero v5 uses a single [2, 1, 128] state tensor; v4 uses separate h/c [2, 1, 64] tensors.
        private float[] state = sileroV5Layout ? new float[2 * 128] : new float[0];
        private float[] h = sileroV5Layout ? new float[0] : new float[2 * 64];
        private float[] c = sileroV5Layout ? new float[0] : new float[2 * 64];

        @Override
        public VadResult detect(byte[] pcm16kFrame) {
            if (pcm16kFrame.length < SILERO_FRAME_BYTES) {
                return detectByEnergy(pcm16kFrame);
            }
            float[] audio = new float[SILERO_FRAME_SAMPLES];
            for (int i = 0; i < SILERO_FRAME_SAMPLES; i++) {
                short sample = (short) ((pcm16kFrame[i * 2] & 0xFF) | ((pcm16kFrame[i * 2 + 1] & 0xFF) << 8));
                audio[i] = sample / 32768.0f;
            }
            try {
                return inferenceExecutor.submit(() -> runOnnx(audio)).get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return detectByEnergy(pcm16kFrame);
            } catch (ExecutionException ex) {
                log.warn("Silero ONNX VAD inference failed; falling back to energy VAD", ex.getCause());
                return detectByEnergy(pcm16kFrame);
            }
        }

        private VadResult runOnnx(float[] audio) throws OrtException {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            try (OnnxTensor inputTensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(audio), new long[]{1, SILERO_FRAME_SAMPLES});
                 OnnxTensor srTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(new long[]{AudioCodecNormalizer.TARGET_SAMPLE_RATE}), new long[]{1})) {
                inputs.put("input", inputTensor);
                inputs.put("sr", srTensor);
                if (sileroV5Layout) {
                    try (OnnxTensor stateTensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(state), new long[]{2, 1, 128})) {
                        inputs.put("state", stateTensor);
                        try (OrtSession.Result result = ortSession.run(inputs)) {
                            float[][] output = (float[][]) result.get(0).getValue();
                            float[][][] nextState = (float[][][]) result.get(1).getValue();
                            flatten3d(nextState, state);
                            float prob = output[0][0];
                            return new VadResult(prob >= speechThreshold, prob);
                        }
                    }
                } else {
                    try (OnnxTensor hTensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(h), new long[]{2, 1, 64});
                         OnnxTensor cTensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(c), new long[]{2, 1, 64})) {
                        inputs.put("h", hTensor);
                        inputs.put("c", cTensor);
                        try (OrtSession.Result result = ortSession.run(inputs)) {
                            float[][] output = (float[][]) result.get(0).getValue();
                            flatten3d((float[][][]) result.get(1).getValue(), h);
                            flatten3d((float[][][]) result.get(2).getValue(), c);
                            float prob = output[0][0];
                            return new VadResult(prob >= speechThreshold, prob);
                        }
                    }
                }
            }
        }

        private void flatten3d(float[][][] src, float[] dst) {
            int idx = 0;
            for (float[][] plane : src) {
                for (float[] row : plane) {
                    System.arraycopy(row, 0, dst, idx, row.length);
                    idx += row.length;
                }
            }
        }
    }
}
