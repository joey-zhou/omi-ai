package io.github.joeyzhou.omi.audio;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Cloud or self-hosted OpenAI-compatible {@code /audio/transcriptions} ASR provider
 * supporting zero-key local CPU sidecars (e.g. {@code speaches} / Whisper-ONNX) as well as
 * OpenAI, Aliyun Bailian, and Volcengine endpoints.
 */
@Component
public class OpenAiCompatibleAsrProvider implements AsrProvider {

    public static final String PROVIDER_ID = "openai";
    public static final String LOCAL_SIDECAR_PROVIDER_ID = "local-sidecar";

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleAsrProvider.class);
    private static final Set<String> LOCAL_PROVIDER_ALIASES = Set.of(
            "local-sidecar", "local-openai", "local-whisper", "speaches", "whisper-onnx");

    private final OmiProperties properties;
    private final RestClient restClient;

    public OpenAiCompatibleAsrProvider(OmiProperties properties, RestClient.Builder restClientBuilder) {
        this.properties = properties;
        this.restClient = restClientBuilder.build();
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    /**
     * Returns true when remote/sidecar transcription has enough configuration to run:
     * either an API key is set, or the configured provider/baseUrl targets a zero-key local sidecar.
     */
    public static boolean isConfigured(OmiProperties.Asr asr) {
        if (asr == null) {
            return false;
        }
        String provider = asr.getProvider() == null ? "" : asr.getProvider().trim().toLowerCase(Locale.ROOT);
        if (provider.isEmpty() || LocalSherpaAsrProvider.PROVIDER_ID.equals(provider)) {
            return false;
        }
        if (hasApiKey(asr.getApiKey())) {
            return true;
        }
        return isLocalSidecar(asr);
    }

    public static boolean isLocalSidecar(OmiProperties.Asr asr) {
        if (asr == null) {
            return false;
        }
        String provider = asr.getProvider() == null ? "" : asr.getProvider().trim().toLowerCase(Locale.ROOT);
        if (LOCAL_PROVIDER_ALIASES.contains(provider)) {
            return true;
        }
        if ("openai-compatible".equals(provider)) {
            return isNonCloudBaseUrl(asr.getBaseUrl());
        }
        return false;
    }

    @Override
    public String transcribe(byte[] pcm16kMono, String language) {
        OmiProperties.Asr asr = properties.getAsr();
        String apiKey = asr.getApiKey();
        if (!hasApiKey(apiKey) && !isLocalSidecar(asr)) {
            log.warn("Cloud ASR provider '{}' selected without OMI_ASR_API_KEY configured", asr.getProvider());
            return "";
        }
        byte[] wav = WavEncoder.encodePcm16kMono(pcm16kMono);
        ByteArrayResource audioPart = new ByteArrayResource(wav) {
            @Override
            public String getFilename() {
                return "utterance.wav";
            }
        };

        MultipartBodyBuilder multipart = new MultipartBodyBuilder();
        multipart.part("file", audioPart).contentType(MediaType.parseMediaType("audio/wav"));
        multipart.part("model", asr.getModel() == null || asr.getModel().isBlank() ? "whisper-1" : asr.getModel());
        if (language != null && !language.isBlank()) {
            multipart.part("language", language);
        }

        String endpoint = trimTrailingSlash(asr.getBaseUrl()) + "/audio/transcriptions";
        RestClient.RequestBodySpec request = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.MULTIPART_FORM_DATA);
        if (hasApiKey(apiKey)) {
            request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey.trim());
        }
        JsonNode response = request
                .body(multipart.build())
                .retrieve()
                .body(JsonNode.class);
        return response == null ? "" : response.path("text").asText("").trim();
    }

    private static boolean hasApiKey(String key) {
        return key != null && !key.isBlank() && !"disabled".equalsIgnoreCase(key.trim());
    }

    private static boolean isNonCloudBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return false;
        }
        try {
            String host = URI.create(baseUrl.trim()).getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            String lower = host.toLowerCase(Locale.ROOT);
            return !lower.endsWith("openai.com")
                    && !lower.endsWith("aliyuncs.com")
                    && !lower.endsWith("volces.com");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "http://local-asr:8000/v1";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
