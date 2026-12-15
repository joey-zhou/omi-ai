package io.github.joeyzhou.omi.audio.speaker;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.InferenceExecutorConfig;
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
 * Local CPU speaker embedding extractor.
 * Uses a clean-room licensed ERes2NetV2 ONNX model on the bounded platform inference pool when mounted,
 * or falls back to a deterministic 192-dim multi-band spectral + pitch acoustic embedding so multi-speaker
 * clustering works completely offline out of the box.
 */
@Component
public class SpeakerEmbeddingExtractor {

    public static final int EMBEDDING_DIM = 192;

    private static final Logger log = LoggerFactory.getLogger(SpeakerEmbeddingExtractor.class);
    private static final int FBANK_BINS = 80;
    private static final int FRAME_LEN = 400; // 25 ms @ 16 kHz
    private static final int FRAME_HOP = 160; // 10 ms @ 16 kHz

    private final ExecutorService inferenceExecutor;
    private final OrtEnvironment ortEnv;
    private final OrtSession ortSession;
    private final String inputName;

    public SpeakerEmbeddingExtractor(
            OmiProperties properties,
            @Qualifier(InferenceExecutorConfig.ONNX_INFERENCE_EXECUTOR) ExecutorService inferenceExecutor) {
        this.inferenceExecutor = inferenceExecutor;
        Path modelPath = Path.of(properties.getAudio().getSpeakerModelPath());
        OrtEnvironment env = null;
        OrtSession session = null;
        String resolvedInput = "feats";
        if (Files.isRegularFile(modelPath)) {
            try {
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                opts.setIntraOpNumThreads(2);
                session = env.createSession(modelPath.toString(), opts);
                resolvedInput = session.getInputNames().stream().findFirst().orElse("feats");
                log.info("Loaded clean-room ERes2NetV2 speaker ONNX model from {} (input={})", modelPath, resolvedInput);
            } catch (OrtException ex) {
                log.warn("Failed to load speaker ONNX model at {}, using local spectral fallback", modelPath, ex);
                session = null;
            }
        } else {
            log.info("Speaker ONNX model not mounted at {}; using local CPU spectral speaker extractor", modelPath);
        }
        this.ortEnv = env;
        this.ortSession = session;
        this.inputName = resolvedInput;
    }

    public float[] extract(byte[] pcm16kMono) {
        if (pcm16kMono == null || pcm16kMono.length < FRAME_LEN * 2) {
            return new float[0];
        }
        float[] samples = pcmToFloat(pcm16kMono);
        if (ortSession != null) {
            try {
                return inferenceExecutor.submit(() -> runOnnx(samples)).get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException ex) {
                log.warn("ERes2NetV2 ONNX inference failed; falling back to local spectral embedding", ex.getCause());
            }
        }
        return extractSpectralEmbedding(samples);
    }

    private float[] runOnnx(float[] samples) throws OrtException {
        float[][] fbank = computeLogMelBank(samples);
        int frames = fbank.length;
        float[] flat = new float[frames * FBANK_BINS];
        for (int t = 0; t < frames; t++) {
            System.arraycopy(fbank[t], 0, flat, t * FBANK_BINS, FBANK_BINS);
        }
        long[] shape = new long[]{1, frames, FBANK_BINS};
        try (OnnxTensor tensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(flat), shape);
             OrtSession.Result result = ortSession.run(Map.of(inputName, tensor))) {
            Object value = result.get(0).getValue();
            if (value instanceof float[][] matrix && matrix.length > 0) {
                return SpeakerScorer.l2Normalize(matrix[0]);
            }
            if (value instanceof float[] vec) {
                return SpeakerScorer.l2Normalize(vec);
            }
            return extractSpectralEmbedding(samples);
        }
    }

    /**
     * Extracts a deterministic 192-dim voice timbre vector combining log-spectral band means/variances,
     * spectral tilt, and pitch autocorrelation peaks so speakers with distinct formants/pitch separate cleanly.
     */
    static float[] extractSpectralEmbedding(float[] samples) {
        int bandCount = 48;
        int frames = Math.max(1, (samples.length - FRAME_LEN) / FRAME_HOP + 1);
        double[] bandMean = new double[bandCount];
        double[] bandSq = new double[bandCount];
        double[] bandDelta = new double[bandCount];
        double[] prevBand = new double[bandCount];

        // Log-spaced probe frequencies from 90 Hz to 7200 Hz capture both vocal fundamental and formants.
        double[] probeFreqs = new double[bandCount];
        for (int b = 0; b < bandCount; b++) {
            double ratio = b / (double) (bandCount - 1);
            probeFreqs[b] = 90.0 * Math.pow(7200.0 / 90.0, ratio);
        }

        int step = Math.max(1, frames / 64);
        int usedFrames = 0;
        for (int f = 0; f < frames; f += step) {
            int start = f * FRAME_HOP;
            for (int b = 0; b < bandCount; b++) {
                double energy = goertzelLogEnergy(samples, start, FRAME_LEN, probeFreqs[b]);
                bandMean[b] += energy;
                bandSq[b] += energy * energy;
                if (usedFrames > 0) {
                    bandDelta[b] += Math.abs(energy - prevBand[b]);
                }
                prevBand[b] = energy;
            }
            usedFrames++;
        }

        float[] embedding = new float[EMBEDDING_DIM];
        double globalMean = 0.0;
        for (int b = 0; b < bandCount; b++) {
            bandMean[b] /= usedFrames;
            globalMean += bandMean[b];
        }
        globalMean /= bandCount;

        for (int b = 0; b < bandCount; b++) {
            double centeredMean = bandMean[b] - globalMean;
            double var = Math.max(0.0, (bandSq[b] / usedFrames) - (bandMean[b] * bandMean[b]));
            double delta = usedFrames > 1 ? bandDelta[b] / (usedFrames - 1) : 0.0;
            embedding[b] = (float) centeredMean;
            embedding[bandCount + b] = (float) Math.sqrt(var);
            embedding[bandCount * 2 + b] = (float) delta;
        }

        // Remaining 48 dims hold normalized pitch autocorrelation profile across 75..450 Hz lags.
        int pitchStart = bandCount * 3;
        int minLag = AudioCodecNormalizer.TARGET_SAMPLE_RATE / 450; // ~35 samples
        int maxLag = AudioCodecNormalizer.TARGET_SAMPLE_RATE / 75;  // ~213 samples
        int acLen = Math.min(samples.length, 4096);
        double energy0 = 1e-6;
        for (int i = 0; i < acLen; i++) {
            energy0 += samples[i] * samples[i];
        }
        for (int k = 0; k < 48; k++) {
            int lag = minLag + (int) Math.round((maxLag - minLag) * (k / 47.0));
            double corr = 0.0;
            int n = acLen - lag;
            for (int i = 0; i < n; i++) {
                corr += samples[i] * samples[i + lag];
            }
            embedding[pitchStart + k] = (float) (corr / energy0);
        }
        return SpeakerScorer.l2Normalize(embedding);
    }

    private float[][] computeLogMelBank(float[] samples) {
        int frames = Math.max(1, (samples.length - FRAME_LEN) / FRAME_HOP + 1);
        float[][] feats = new float[frames][FBANK_BINS];
        for (int t = 0; t < frames; t++) {
            int start = t * FRAME_HOP;
            for (int b = 0; b < FBANK_BINS; b++) {
                double freq = 80.0 * Math.pow(7600.0 / 80.0, b / (double) (FBANK_BINS - 1));
                feats[t][b] = (float) goertzelLogEnergy(samples, start, FRAME_LEN, freq);
            }
        }
        return feats;
    }

    private static double goertzelLogEnergy(float[] samples, int offset, int length, double targetHz) {
        int end = Math.min(samples.length, offset + length);
        int n = end - offset;
        if (n <= 0) {
            return 0.0;
        }
        double omega = 2.0 * Math.PI * targetHz / AudioCodecNormalizer.TARGET_SAMPLE_RATE;
        double coeff = 2.0 * Math.cos(omega);
        double sPrev = 0.0;
        double sPrev2 = 0.0;
        for (int i = 0; i < n; i++) {
            double window = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / Math.max(1, n - 1));
            double s = samples[offset + i] * window + coeff * sPrev - sPrev2;
            sPrev2 = sPrev;
            sPrev = s;
        }
        double power = sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2;
        return Math.log1p(Math.max(0.0, power));
    }

    private static float[] pcmToFloat(byte[] pcm16kMono) {
        int count = pcm16kMono.length / 2;
        float[] samples = new float[count];
        for (int i = 0; i < count; i++) {
            short s = (short) ((pcm16kMono[i * 2] & 0xFF) | ((pcm16kMono[i * 2 + 1] & 0xFF) << 8));
            samples[i] = s / 32768.0f;
        }
        return samples;
    }

    @PreDestroy
    public void shutdown() {
        if (ortSession != null) {
            try {
                ortSession.close();
            } catch (OrtException ex) {
                log.debug("Failed to close speaker ONNX session", ex);
            }
        }
    }
}
