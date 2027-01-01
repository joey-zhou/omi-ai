package io.github.joeyzhou.omi.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed configuration properties under the {@code omi.*} namespace.
 */
@ConfigurationProperties(prefix = "omi")
public class OmiProperties {

    private final Jwt jwt = new Jwt();
    private final Auth auth = new Auth();
    private final Storage storage = new Storage();
    private final Qdrant qdrant = new Qdrant();
    private final Audio audio = new Audio();
    private final Asr asr = new Asr();
    private final Llm llm = new Llm();
    private final Embedding embedding = new Embedding();
    private final Sync sync = new Sync();
    private final Webhook webhook = new Webhook();
    private final Obsidian obsidian = new Obsidian();
    private final MemorySinkProps memorySink = new MemorySinkProps();

    public Jwt getJwt() {
        return jwt;
    }

    public Auth getAuth() {
        return auth;
    }

    public Storage getStorage() {
        return storage;
    }

    public Qdrant getQdrant() {
        return qdrant;
    }

    public Audio getAudio() {
        return audio;
    }

    public Asr getAsr() {
        return asr;
    }

    public Llm getLlm() {
        return llm;
    }

    public Embedding getEmbedding() {
        return embedding;
    }

    public Sync getSync() {
        return sync;
    }

    public Webhook getWebhook() {
        return webhook;
    }

    public Obsidian getObsidian() {
        return obsidian;
    }

    public MemorySinkProps getMemorySink() {
        return memorySink;
    }

    public static class Jwt {
        private String secret = "change-me-to-a-strong-random-32-byte-secret";
        private long expirationSeconds = 604800L;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public long getExpirationSeconds() {
            return expirationSeconds;
        }

        public void setExpirationSeconds(long expirationSeconds) {
            this.expirationSeconds = expirationSeconds;
        }
    }

    public static class Auth {
        private String bootstrapUsername = "admin";
        private String bootstrapPassword = "omi123456";
        private String bootstrapDisplayName = "Owner";

        public String getBootstrapUsername() {
            return bootstrapUsername;
        }

        public void setBootstrapUsername(String bootstrapUsername) {
            this.bootstrapUsername = bootstrapUsername;
        }

        public String getBootstrapPassword() {
            return bootstrapPassword;
        }

        public void setBootstrapPassword(String bootstrapPassword) {
            this.bootstrapPassword = bootstrapPassword;
        }

        public String getBootstrapDisplayName() {
            return bootstrapDisplayName;
        }

        public void setBootstrapDisplayName(String bootstrapDisplayName) {
            this.bootstrapDisplayName = bootstrapDisplayName;
        }
    }

    public static class Storage {
        private String audioDir = "./data/audio";
        private String visionDir = "./data/vision";
        private String attachmentDir = "./data/attachments";

        public String getAudioDir() {
            return audioDir;
        }

        public void setAudioDir(String audioDir) {
            this.audioDir = audioDir;
        }

        public String getVisionDir() {
            return visionDir;
        }

        public void setVisionDir(String visionDir) {
            this.visionDir = visionDir;
        }

        public String getAttachmentDir() {
            return attachmentDir;
        }

        public void setAttachmentDir(String attachmentDir) {
            this.attachmentDir = attachmentDir;
        }
    }

    public static class Qdrant {
        private String host = "localhost";
        private int port = 6333;
        private String collection = "omi_memories";
        private int vectorSize = 384;

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getCollection() {
            return collection;
        }

        public void setCollection(String collection) {
            this.collection = collection;
        }

        public int getVectorSize() {
            return vectorSize;
        }

        public void setVectorSize(int vectorSize) {
            this.vectorSize = vectorSize;
        }
    }

    public static class Audio {
        private int inferenceThreads = 2;
        private int inferenceQueueCapacity = 64;
        private String sileroVadModelPath = "./models/silero_vad.onnx";
        private String speakerModelPath = "./models/nemo_en_titanet_small.onnx";
        private String endpointModelPath = "./models/endpoint_clean.onnx";
        private String separatorModelPath = "./models/separator_clean.onnx";
        private String modelsManifestPath = "./models/manifest.json";
        private double speakerMatchThreshold = 0.65;
        private double speakerClusterThreshold = 0.58;
        private int speakerAsnormTopk = 20;
        private double doaFusionWeight = 0.35;
        private double doaSigmaDeg = 26.0;
        private float vadSpeechThreshold = 0.5f;
        private float vadEnergyThreshold = 0.015f;
        private long utteranceSilenceMs = 800L;
        private long conversationSilenceTimeoutSec = 120L;

        public int getInferenceThreads() {
            return inferenceThreads;
        }

        public void setInferenceThreads(int inferenceThreads) {
            this.inferenceThreads = inferenceThreads;
        }

        public int getInferenceQueueCapacity() {
            return inferenceQueueCapacity;
        }

        public void setInferenceQueueCapacity(int inferenceQueueCapacity) {
            this.inferenceQueueCapacity = inferenceQueueCapacity;
        }

        public String getSileroVadModelPath() {
            return sileroVadModelPath;
        }

        public void setSileroVadModelPath(String sileroVadModelPath) {
            this.sileroVadModelPath = sileroVadModelPath;
        }

        public String getSpeakerModelPath() {
            return speakerModelPath;
        }

        public void setSpeakerModelPath(String speakerModelPath) {
            this.speakerModelPath = speakerModelPath;
        }

        public double getSpeakerMatchThreshold() {
            return speakerMatchThreshold;
        }

        public void setSpeakerMatchThreshold(double speakerMatchThreshold) {
            this.speakerMatchThreshold = speakerMatchThreshold;
        }

        public double getSpeakerClusterThreshold() {
            return speakerClusterThreshold;
        }

        public void setSpeakerClusterThreshold(double speakerClusterThreshold) {
            this.speakerClusterThreshold = speakerClusterThreshold;
        }

        public int getSpeakerAsnormTopk() {
            return speakerAsnormTopk;
        }

        public void setSpeakerAsnormTopk(int speakerAsnormTopk) {
            this.speakerAsnormTopk = speakerAsnormTopk;
        }

        public String getEndpointModelPath() {
            return endpointModelPath;
        }

        public void setEndpointModelPath(String endpointModelPath) {
            this.endpointModelPath = endpointModelPath;
        }

        public String getSeparatorModelPath() {
            return separatorModelPath;
        }

        public void setSeparatorModelPath(String separatorModelPath) {
            this.separatorModelPath = separatorModelPath;
        }

        public String getModelsManifestPath() {
            return modelsManifestPath;
        }

        public void setModelsManifestPath(String modelsManifestPath) {
            this.modelsManifestPath = modelsManifestPath;
        }

        public double getDoaFusionWeight() {
            return doaFusionWeight;
        }

        public void setDoaFusionWeight(double doaFusionWeight) {
            this.doaFusionWeight = doaFusionWeight;
        }

        public double getDoaSigmaDeg() {
            return doaSigmaDeg;
        }

        public void setDoaSigmaDeg(double doaSigmaDeg) {
            this.doaSigmaDeg = doaSigmaDeg;
        }

        public float getVadSpeechThreshold() {
            return vadSpeechThreshold;
        }

        public void setVadSpeechThreshold(float vadSpeechThreshold) {
            this.vadSpeechThreshold = vadSpeechThreshold;
        }

        public float getVadEnergyThreshold() {
            return vadEnergyThreshold;
        }

        public void setVadEnergyThreshold(float vadEnergyThreshold) {
            this.vadEnergyThreshold = vadEnergyThreshold;
        }

        public long getUtteranceSilenceMs() {
            return utteranceSilenceMs;
        }

        public void setUtteranceSilenceMs(long utteranceSilenceMs) {
            this.utteranceSilenceMs = utteranceSilenceMs;
        }

        public long getConversationSilenceTimeoutSec() {
            return conversationSilenceTimeoutSec;
        }

        public void setConversationSilenceTimeoutSec(long conversationSilenceTimeoutSec) {
            this.conversationSilenceTimeoutSec = conversationSilenceTimeoutSec;
        }
    }

    public static class Asr {
        private String provider = "local-sherpa";
        private String baseUrl = "https://api.openai.com/v1";
        private String apiKey = "";
        private String model = "whisper-1";
        private String sherpaModelDir = "./models/sherpa-asr";

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getSherpaModelDir() {
            return sherpaModelDir;
        }

        public void setSherpaModelDir(String sherpaModelDir) {
            this.sherpaModelDir = sherpaModelDir;
        }
    }

    public static class Llm {
        private String provider = "openai-compatible";
        private String baseUrl = "https://api.openai.com/v1";
        private String apiKey = "";
        private String model = "gpt-4o-mini";

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }
    }

    public static class Embedding {
        private String baseUrl = "";
        private String apiKey = "";
        private String model = "text-embedding-3-small";

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }
    }

    public static class Sync {
        private long leaseMs = 60_000L;
        private int maxAttempts = 5;
        private long recoveryIntervalMs = 15_000L;

        public long getLeaseMs() {
            return leaseMs;
        }

        public void setLeaseMs(long leaseMs) {
            this.leaseMs = leaseMs;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public long getRecoveryIntervalMs() {
            return recoveryIntervalMs;
        }

        public void setRecoveryIntervalMs(long recoveryIntervalMs) {
            this.recoveryIntervalMs = recoveryIntervalMs;
        }
    }

    public static class Webhook {
        private String secret = "";

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }
    }

    public static class Obsidian {
        private String vaultDir = "./data/obsidian";

        public String getVaultDir() {
            return vaultDir;
        }

        public void setVaultDir(String vaultDir) {
            this.vaultDir = vaultDir;
        }
    }

    public static class MemorySinkProps {
        private boolean allowPrivateUrls = false;
        private int maxRetries = 3;
        private int connectTimeoutMs = 5_000;
        private int requestTimeoutMs = 10_000;

        public boolean isAllowPrivateUrls() {
            return allowPrivateUrls;
        }

        public void setAllowPrivateUrls(boolean allowPrivateUrls) {
            this.allowPrivateUrls = allowPrivateUrls;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(int requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }
    }
}
