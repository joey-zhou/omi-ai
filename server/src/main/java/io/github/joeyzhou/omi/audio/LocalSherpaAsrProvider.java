package io.github.joeyzhou.omi.audio;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import io.github.joeyzhou.omi.config.OmiProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pure-CPU local ASR provider backed by Apache-2.0 {@code sherpa-onnx} JNI bindings.
 * Supports clean-room Whisper (MIT), streaming Zipformer transducer (Apache-2.0), Paraformer,
 * and SenseVoice bundles. Returns an empty string (never fake placeholder text) when weights are missing.
 */
@Component
public class LocalSherpaAsrProvider implements AsrProvider {

    public static final String PROVIDER_ID = "local-sherpa";

    private static final Logger log = LoggerFactory.getLogger(LocalSherpaAsrProvider.class);

    private final Path modelDir;
    private final int numThreads;
    private final ModelKind detectedKind;
    private final OfflineRecognizer offlineRecognizer;
    private final OnlineRecognizer onlineRecognizer;

    public LocalSherpaAsrProvider(OmiProperties properties) {
        this.modelDir = Path.of(properties.getAsr().getSherpaModelDir());
        this.numThreads = Math.max(1, properties.getAudio().getInferenceThreads());

        Optional<SherpaModelBundle> bundleOpt = detectModelBundle(this.modelDir);
        if (bundleOpt.isEmpty()) {
            log.warn(
                    "Sherpa-ONNX weights not mounted under {}; local ASR disabled (no placeholder text will be emitted). "
                            + "Run 'python scripts/download_clean_models.py' or configure OMI_ASR_PROVIDER/Key.",
                    this.modelDir);
            this.detectedKind = ModelKind.NONE;
            this.offlineRecognizer = null;
            this.onlineRecognizer = null;
            return;
        }

        SherpaModelBundle bundle = bundleOpt.get();
        OfflineRecognizer off = null;
        OnlineRecognizer on = null;
        ModelKind loaded = ModelKind.NONE;
        try {
            if (bundle.kind() == ModelKind.ZIPFORMER_STREAMING) {
                on = createOnlineRecognizer(bundle, this.numThreads);
            } else {
                off = createOfflineRecognizer(bundle, this.numThreads);
            }
            loaded = bundle.kind();
            log.info("Loaded pure-CPU Sherpa-ONNX ASR model ({}) from {}", loaded, this.modelDir);
        } catch (RuntimeException | LinkageError ex) {
            log.warn("Failed to initialize Sherpa-ONNX ASR model ({}) from {}", bundle.kind(), this.modelDir, ex);
        }
        this.detectedKind = loaded;
        this.offlineRecognizer = off;
        this.onlineRecognizer = on;
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    public boolean isModelReady() {
        return offlineRecognizer != null || onlineRecognizer != null;
    }

    public ModelKind detectedKind() {
        return detectedKind;
    }

    public Path modelDir() {
        return modelDir;
    }

    @Override
    public String transcribe(byte[] pcm16kMono, String language) {
        if (!isModelReady() || pcm16kMono == null || pcm16kMono.length < AudioCodecNormalizer.BYTES_PER_MS * 100) {
            return "";
        }
        float[] samples = pcm16kMonoToFloatSamples(pcm16kMono);
        if (onlineRecognizer != null) {
            return transcribeOnline(samples);
        }
        return transcribeOffline(samples, language);
    }

    private String transcribeOffline(float[] samples, String language) {
        OfflineStream stream = offlineRecognizer.createStream();
        try {
            if (detectedKind == ModelKind.WHISPER && language != null && !language.isBlank()) {
                stream.setOption("language", normalizeWhisperLanguage(language));
            }
            stream.acceptWaveform(samples, AudioCodecNormalizer.TARGET_SAMPLE_RATE);
            offlineRecognizer.decode(stream);
            String text = offlineRecognizer.getResult(stream).getText();
            return text == null ? "" : text.trim();
        } finally {
            stream.release();
        }
    }

    private String transcribeOnline(float[] samples) {
        OnlineStream stream = onlineRecognizer.createStream();
        try {
            stream.acceptWaveform(samples, AudioCodecNormalizer.TARGET_SAMPLE_RATE);
            stream.inputFinished();
            while (onlineRecognizer.isReady(stream)) {
                onlineRecognizer.decode(stream);
            }
            String text = onlineRecognizer.getResult(stream).getText();
            return text == null ? "" : text.trim();
        } finally {
            stream.release();
        }
    }

    /**
     * Converts 16 kHz signed 16-bit little-endian mono PCM into normalized float samples in {@code [-1.0, 1.0]}.
     */
    public static float[] pcm16kMonoToFloatSamples(byte[] pcm16kMono) {
        int count = pcm16kMono.length / 2;
        float[] samples = new float[count];
        for (int i = 0; i < count; i++) {
            short sample = (short) ((pcm16kMono[i * 2] & 0xFF) | ((pcm16kMono[i * 2 + 1] & 0xFF) << 8));
            samples[i] = sample / 32768.0f;
        }
        return samples;
    }

    /**
     * Detects supported clean-room Sherpa-ONNX model layouts under {@code dir} without loading native JNI libraries.
     */
    public static Optional<SherpaModelBundle> detectModelBundle(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return Optional.empty();
        }
        List<Path> files;
        try (Stream<Path> listing = Files.list(dir)) {
            files = listing
                    .filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException ex) {
            log.warn("Unable to scan Sherpa-ONNX model directory {}", dir, ex);
            return Optional.empty();
        }

        // 1. Whisper ONNX (MIT): *-encoder(.int8).onnx + *-decoder(.int8).onnx + (*-)tokens.txt
        Optional<Path> whisperEnc = findFirst(files, name -> name.endsWith("-encoder.int8.onnx"))
                .or(() -> findFirst(files, name -> name.endsWith("-encoder.onnx")));
        Optional<Path> whisperDec = findFirst(files, name -> name.endsWith("-decoder.int8.onnx"))
                .or(() -> findFirst(files, name -> name.endsWith("-decoder.onnx")));
        Optional<Path> whisperTokens = findFirst(files, name -> name.endsWith("-tokens.txt"))
                .or(() -> findFirst(files, name -> name.equals("tokens.txt")));
        if (whisperEnc.isPresent() && whisperDec.isPresent() && whisperTokens.isPresent()) {
            return Optional.of(new SherpaModelBundle(
                    ModelKind.WHISPER, whisperEnc.get(), whisperDec.get(), null, whisperTokens.get()));
        }

        // 2. Streaming Zipformer Transducer (Apache-2.0): encoder-*.onnx + decoder-*.onnx + joiner-*.onnx + tokens.txt
        Optional<Path> zfEnc = findFirst(files, name -> name.startsWith("encoder") && name.endsWith(".int8.onnx"))
                .or(() -> findFirst(files, name -> name.startsWith("encoder") && name.endsWith(".onnx")));
        Optional<Path> zfDec = findFirst(files, name -> name.startsWith("decoder") && name.endsWith(".int8.onnx"))
                .or(() -> findFirst(files, name -> name.startsWith("decoder") && name.endsWith(".onnx")));
        Optional<Path> zfJoin = findFirst(files, name -> name.startsWith("joiner") && name.endsWith(".int8.onnx"))
                .or(() -> findFirst(files, name -> name.startsWith("joiner") && name.endsWith(".onnx")));
        Optional<Path> tokens = findFirst(files, name -> name.equals("tokens.txt"));
        if (zfEnc.isPresent() && zfDec.isPresent() && zfJoin.isPresent() && tokens.isPresent()) {
            return Optional.of(new SherpaModelBundle(
                    ModelKind.ZIPFORMER_STREAMING, zfEnc.get(), zfDec.get(), zfJoin.get(), tokens.get()));
        }

        // 3. Single-file offline Paraformer / SenseVoice ONNX: model(.int8).onnx + tokens.txt
        Optional<Path> singleModel = findFirst(files, name -> name.equals("model.int8.onnx"))
                .or(() -> findFirst(files, name -> name.equals("model.onnx")));
        if (singleModel.isPresent() && tokens.isPresent()) {
            String dirLower = dir.getFileName() == null ? "" : dir.getFileName().toString().toLowerCase(Locale.ROOT);
            ModelKind kind = dirLower.contains("sense") ? ModelKind.SENSE_VOICE : ModelKind.PARAFORMER;
            return Optional.of(new SherpaModelBundle(kind, singleModel.get(), null, null, tokens.get()));
        }
        return Optional.empty();
    }

    private static OfflineRecognizer createOfflineRecognizer(SherpaModelBundle bundle, int threads) {
        OfflineModelConfig.Builder modelBuilder = OfflineModelConfig.builder()
                .setTokens(bundle.tokens().toString())
                .setNumThreads(threads)
                .setProvider("cpu")
                .setDebug(false);

        switch (bundle.kind()) {
            case WHISPER -> modelBuilder.setWhisper(OfflineWhisperModelConfig.builder()
                    .setEncoder(bundle.primaryModel().toString())
                    .setDecoder(bundle.decoderModel().toString())
                    .setLanguage("")
                    .setTask("transcribe")
                    .build());
            case SENSE_VOICE -> modelBuilder.setSenseVoice(OfflineSenseVoiceModelConfig.builder()
                    .setModel(bundle.primaryModel().toString())
                    .setLanguage("auto")
                    .setInverseTextNormalization(true)
                    .build());
            case PARAFORMER -> modelBuilder.setParaformer(OfflineParaformerModelConfig.builder()
                    .setModel(bundle.primaryModel().toString())
                    .build());
            default -> throw new IllegalStateException("Unsupported offline model kind: " + bundle.kind());
        }

        OfflineRecognizerConfig config = OfflineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder()
                        .setSampleRate(AudioCodecNormalizer.TARGET_SAMPLE_RATE)
                        .setFeatureDim(80)
                        .build())
                .setOfflineModelConfig(modelBuilder.build())
                .setDecodingMethod("greedy_search")
                .build();
        return new OfflineRecognizer(config);
    }

    private static OnlineRecognizer createOnlineRecognizer(SherpaModelBundle bundle, int threads) {
        OnlineTransducerModelConfig transducer = OnlineTransducerModelConfig.builder()
                .setEncoder(bundle.primaryModel().toString())
                .setDecoder(bundle.decoderModel().toString())
                .setJoiner(bundle.joinerModel().toString())
                .build();
        OnlineModelConfig modelConfig = OnlineModelConfig.builder()
                .setTransducer(transducer)
                .setTokens(bundle.tokens().toString())
                .setNumThreads(threads)
                .setProvider("cpu")
                .setDebug(false)
                .build();
        OnlineRecognizerConfig config = OnlineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder()
                        .setSampleRate(AudioCodecNormalizer.TARGET_SAMPLE_RATE)
                        .setFeatureDim(80)
                        .build())
                .setOnlineModelConfig(modelConfig)
                .setDecodingMethod("greedy_search")
                .setEnableEndpoint(false)
                .build();
        return new OnlineRecognizer(config);
    }

    private static String normalizeWhisperLanguage(String language) {
        String lower = language.trim().toLowerCase(Locale.ROOT);
        int dash = lower.indexOf('-');
        return dash > 0 ? lower.substring(0, dash) : lower;
    }

    private static Optional<Path> findFirst(List<Path> files, java.util.function.Predicate<String> nameMatcher) {
        return files.stream()
                .filter(p -> nameMatcher.test(p.getFileName().toString().toLowerCase(Locale.ROOT)))
                .findFirst();
    }

    @PreDestroy
    public void close() {
        if (offlineRecognizer != null) {
            offlineRecognizer.release();
        }
        if (onlineRecognizer != null) {
            onlineRecognizer.release();
        }
    }

    public enum ModelKind {
        NONE,
        WHISPER,
        ZIPFORMER_STREAMING,
        PARAFORMER,
        SENSE_VOICE
    }

    public record SherpaModelBundle(
            ModelKind kind,
            Path primaryModel,
            Path decoderModel,
            Path joinerModel,
            Path tokens) {
    }
}
