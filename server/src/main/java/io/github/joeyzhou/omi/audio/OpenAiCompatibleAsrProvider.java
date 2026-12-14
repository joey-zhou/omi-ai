package io.github.joeyzhou.omi.audio;

import io.github.joeyzhou.omi.config.OmiProperties;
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
 * supporting OpenAI Whisper, Aliyun Bailian, Volcengine, and local faster-whisper servers.
 */
@Component
public class OpenAiCompatibleAsrProvider implements AsrProvider {

    public static final String PROVIDER_ID = "openai";

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleAsrProvider.class);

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

    @Override
    public String transcribe(byte[] pcm16kMono, String language) {
        String apiKey = properties.getAsr().getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("Cloud ASR provider selected without OMI_ASR_API_KEY configured");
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
        multipart.part("model", properties.getAsr().getModel());
        if (language != null && !language.isBlank()) {
            multipart.part("language", language);
        }

        String endpoint = trimTrailingSlash(properties.getAsr().getBaseUrl()) + "/audio/transcriptions";
        JsonNode response = restClient.post()
                .uri(endpoint)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipart.build())
                .retrieve()
                .body(JsonNode.class);
        return response == null ? "" : response.path("text").asText("").trim();
    }

    private String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://api.openai.com/v1";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
