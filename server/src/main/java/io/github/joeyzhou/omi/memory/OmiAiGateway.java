package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Multi-provider LLM & embedding gateway backed by Spring AI 2.1 (OpenAI-compatible / DeepSeek /
 * Aliyun Bailian / Volcengine / local Ollama), with deterministic local fallback when no API key is set.
 */
@Service
public class OmiAiGateway {

    private static final Logger log = LoggerFactory.getLogger(OmiAiGateway.class);

    private final OmiProperties properties;
    private final ObjectProvider<ChatModel> chatModelProvider;
    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;
    private final LocalTextEmbedder localEmbedder;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public OmiAiGateway(
            OmiProperties properties,
            ObjectProvider<ChatModel> chatModelProvider,
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            LocalTextEmbedder localEmbedder,
            ObjectMapper objectMapper,
            RestClient.Builder restClientBuilder) {
        this.properties = properties;
        this.chatModelProvider = chatModelProvider;
        this.embeddingModelProvider = embeddingModelProvider;
        this.localEmbedder = localEmbedder;
        this.objectMapper = objectMapper;
        this.restClient = restClientBuilder.build();
    }

    public float[] embed(String text) {
        EmbeddingModel remote = resolveRemoteEmbeddingModel();
        if (remote != null) {
            try {
                float[] vector = remote.embed(text);
                if (vector != null && vector.length > 0) {
                    return vector;
                }
            } catch (RuntimeException ex) {
                log.warn("Remote embedding model call failed; falling back to local embedder", ex);
            }
        }
        return localEmbedder.embed(text, properties.getQdrant().getVectorSize());
    }

    public MemoryModels.ExtractionResult extractConversationInsights(String transcript, String language) {
        if (transcript == null || transcript.isBlank()) {
            return new MemoryModels.ExtractionResult("Untitled Recording", "", List.of());
        }
        String systemPrompt = """
                You summarize personal wearable audio conversations.
                Return ONLY compact JSON with keys:
                {"title": "short title <= 60 chars", "summary": "concise summary", "action_items": ["item 1", "item 2"]}
                Use the same language as the transcript.
                """;
        String content = invokeChatCompletion(systemPrompt, transcript);
        if (content != null && !content.isBlank()) {
            MemoryModels.ExtractionResult parsed = parseExtractionJson(content);
            if (parsed != null) {
                return parsed;
            }
        }
        return localExtract(transcript);
    }

    public MemoryModels.ChatAskResult answerWithMemories(String question, List<MemoryModels.MemoryMatch> matches) {
        if (matches == null || matches.isEmpty()) {
            return new MemoryModels.ChatAskResult(
                    "No matching memories were found in Qdrant for this account yet.",
                    "local-fallback",
                    List.of());
        }

        StringBuilder context = new StringBuilder();
        for (int i = 0; i < matches.size(); i++) {
            MemoryModels.MemoryMatch match = matches.get(i);
            context.append("[#")
                    .append(i + 1)
                    .append(" conv=")
                    .append(match.conversationId())
                    .append(" speaker=")
                    .append(match.speakerLabel())
                    .append("] ")
                    .append(match.text())
                    .append('\n');
        }
        String systemPrompt = "Answer the user's question strictly using the retrieved personal memory snippets. "
                + "Cite conversation IDs when relevant and stay concise.";
        String userPrompt = "Question: " + question + "\n\nRetrieved memories:\n" + context;
        String answer = invokeChatCompletion(systemPrompt, userPrompt);
        if (answer != null && !answer.isBlank()) {
            return new MemoryModels.ChatAskResult(answer.trim(), properties.getLlm().getProvider(), matches);
        }

        StringBuilder localAnswer = new StringBuilder();
        localAnswer.append("Found ")
                .append(matches.size())
                .append(" relevant memory snippet(s) in local Qdrant:\n");
        for (int i = 0; i < matches.size(); i++) {
            MemoryModels.MemoryMatch m = matches.get(i);
            localAnswer.append(i + 1)
                    .append(". [conv #")
                    .append(m.conversationId())
                    .append(", ")
                    .append(m.speakerLabel())
                    .append(", score=")
                    .append(String.format(Locale.ROOT, "%.2f", m.score()))
                    .append("] ")
                    .append(m.text())
                    .append('\n');
        }
        return new MemoryModels.ChatAskResult(localAnswer.toString().trim(), "local-fallback", matches);
    }

    /**
     * Generates a structured Markdown daily/weekly review using the active hot-configured LLM when available.
     */
    public String synthesizeDigest(String periodLabel, String aggregatedNotes) {
        String systemPrompt = "You are a personal chief-of-staff writing a concise Markdown digest ("
                + periodLabel
                + "). Group key takeaways and open follow-ups cleanly in the same language as the notes.";
        return invokeChatCompletion(systemPrompt, aggregatedNotes);
    }

    private String invokeChatCompletion(String systemPrompt, String userPrompt) {
        OmiProperties.Llm llm = properties.getLlm();
        String provider = llm.getProvider();
        String apiKey = llm.getApiKey();
        boolean remoteConfigured = "ollama".equalsIgnoreCase(provider)
                || (apiKey != null && !apiKey.isBlank() && !"disabled".equalsIgnoreCase(apiKey));
        if (!remoteConfigured) {
            return null;
        }
        // Prefer hot-configured OpenAI-compatible HTTP call so runtime UI updates take effect without restart.
        String baseUrl = llm.getBaseUrl();
        if (baseUrl != null && !baseUrl.isBlank()) {
            try {
                String endpoint = baseUrl.replaceAll("/+$", "") + "/chat/completions";
                Map<String, Object> body = Map.of(
                        "model", llm.getModel() == null || llm.getModel().isBlank() ? "gpt-4o-mini" : llm.getModel(),
                        "messages", List.of(
                                Map.of("role", "system", "content", systemPrompt),
                                Map.of("role", "user", "content", userPrompt)));
                RestClient.RequestBodySpec req = restClient.post()
                        .uri(endpoint)
                        .contentType(MediaType.APPLICATION_JSON);
                if (apiKey != null && !apiKey.isBlank() && !"disabled".equalsIgnoreCase(apiKey)) {
                    req = req.header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
                }
                JsonNode resp = req.body(body).retrieve().body(JsonNode.class);
                String text = resp == null ? "" : resp.path("choices").path(0).path("message").path("content").asText("");
                if (!text.isBlank()) {
                    return text.trim();
                }
            } catch (RuntimeException ex) {
                log.warn("Hot-configured LLM call failed ({}); trying Spring AI ChatModel fallback", ex.getMessage());
            }
        }
        ChatModel chatModel = resolveRemoteChatModel();
        if (chatModel != null) {
            try {
                ChatResponse response = chatModel.call(new Prompt(List.of(
                        new SystemMessage(systemPrompt),
                        new UserMessage(userPrompt))));
                return response.getResult().getOutput().getText();
            } catch (RuntimeException ex) {
                log.warn("Spring AI ChatModel call failed; falling back to local heuristic", ex);
            }
        }
        return null;
    }

    private ChatModel resolveRemoteChatModel() {
        String provider = properties.getLlm().getProvider();
        String apiKey = properties.getLlm().getApiKey();
        boolean remoteConfigured = "ollama".equalsIgnoreCase(provider)
                || (apiKey != null && !apiKey.isBlank() && !"disabled".equalsIgnoreCase(apiKey));
        return remoteConfigured ? chatModelProvider.getIfAvailable() : null;
    }

    private EmbeddingModel resolveRemoteEmbeddingModel() {
        String embeddingKey = properties.getEmbedding().getApiKey();
        boolean remoteConfigured = embeddingKey != null
                && !embeddingKey.isBlank()
                && !"disabled".equalsIgnoreCase(embeddingKey);
        return remoteConfigured ? embeddingModelProvider.getIfAvailable() : null;
    }

    private MemoryModels.ExtractionResult parseExtractionJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(trimmed.substring(start, end + 1));
            String title = node.path("title").asText("").trim();
            String summary = node.path("summary").asText("").trim();
            List<String> actions = new ArrayList<>();
            if (node.has("action_items") && node.path("action_items").isArray()) {
                for (JsonNode item : node.path("action_items")) {
                    String text = item.asText("").trim();
                    if (!text.isBlank()) {
                        actions.add(text);
                    }
                }
            }
            if (title.isBlank() && summary.isBlank()) {
                return null;
            }
            return new MemoryModels.ExtractionResult(
                    title.isBlank() ? "Recorded Conversation" : title,
                    summary,
                    actions);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private MemoryModels.ExtractionResult localExtract(String transcript) {
        String[] lines = transcript.split("[\\r\\n]+");
        String firstLine = "";
        Set<String> actions = new LinkedHashSet<>();
        StringBuilder summaryBuilder = new StringBuilder();

        for (String line : lines) {
            String cleaned = line.trim();
            if (cleaned.isEmpty()) {
                continue;
            }
            if (firstLine.isEmpty()) {
                firstLine = cleaned;
            }
            if (summaryBuilder.length() < 360) {
                if (!summaryBuilder.isEmpty()) {
                    summaryBuilder.append(' ');
                }
                summaryBuilder.append(cleaned);
            }
            String lower = cleaned.toLowerCase(Locale.ROOT);
            if (lower.contains("todo")
                    || lower.contains("action")
                    || lower.contains("follow up")
                    || lower.contains("remember to")
                    || cleaned.contains("需要")
                    || cleaned.contains("记得")
                    || cleaned.contains("待办")
                    || cleaned.contains("安排")) {
                actions.add(cleaned.length() > 200 ? cleaned.substring(0, 200) : cleaned);
            }
        }

        String title = firstLine.length() > 60 ? firstLine.substring(0, 57) + "..." : firstLine;
        if (title.isBlank()) {
            title = "Recorded Conversation";
        }
        return new MemoryModels.ExtractionResult(title, summaryBuilder.toString(), new ArrayList<>(actions));
    }
}
