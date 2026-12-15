package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Self-hosted Qdrant REST client providing user-isolated vector upsert and semantic search
 * (zero Pinecone dependency).
 */
@Component
public class QdrantVectorClient {

    private static final Logger log = LoggerFactory.getLogger(QdrantVectorClient.class);

    private final RestClient restClient;
    private final String collection;
    private final AtomicInteger ensuredDimension = new AtomicInteger(0);

    public QdrantVectorClient(OmiProperties properties, RestClient.Builder restClientBuilder) {
        String baseUrl = "http://" + properties.getQdrant().getHost() + ":" + properties.getQdrant().getPort();
        this.restClient = restClientBuilder.baseUrl(baseUrl).build();
        this.collection = properties.getQdrant().getCollection();
    }

    public void ensureCollection(int vectorSize) {
        if (ensuredDimension.get() == vectorSize) {
            return;
        }
        synchronized (this) {
            if (ensuredDimension.get() == vectorSize) {
                return;
            }
            try {
                restClient.get()
                        .uri("/collections/{name}", collection)
                        .retrieve()
                        .toBodilessEntity();
                ensuredDimension.set(vectorSize);
                return;
            } catch (HttpClientErrorException.NotFound ignored) {
                // Collection does not exist yet; create it below.
            }

            Map<String, Object> body = Map.of(
                    "vectors", Map.of(
                            "size", vectorSize,
                            "distance", "Cosine"));
            try {
                restClient.put()
                        .uri("/collections/{name}", collection)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .toBodilessEntity();
                ensuredDimension.set(vectorSize);
                log.info("Created Qdrant collection '{}' (dim={}, distance=Cosine)", collection, vectorSize);
            } catch (HttpClientErrorException.Conflict ignored) {
                ensuredDimension.set(vectorSize);
            }
        }
    }

    public void upsertPoints(List<VectorPoint> points) {
        if (points == null || points.isEmpty()) {
            return;
        }
        int dim = points.getFirst().vector().length;
        ensureCollection(dim);

        List<Map<String, Object>> serialized = new ArrayList<>(points.size());
        for (VectorPoint point : points) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", point.id());
            entry.put("vector", toFloatList(point.vector()));
            entry.put("payload", point.payload());
            serialized.add(entry);
        }

        restClient.put()
                .uri("/collections/{name}/points?wait=true", collection)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("points", serialized))
                .retrieve()
                .toBodilessEntity();
    }

    /**
     * Patches payload metadata (such as renamed speaker labels) on existing Qdrant points in place.
     */
    public void updatePayload(List<String> pointIds, Map<String, Object> payload) {
        if (pointIds == null || pointIds.isEmpty() || payload == null || payload.isEmpty()) {
            return;
        }
        Map<String, Object> body = Map.of(
                "payload", payload,
                "points", pointIds);
        restClient.post()
                .uri("/collections/{name}/points/payload?wait=true", collection)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
    }

    public List<MemoryModels.MemoryMatch> search(long userId, float[] queryVector, int limit) {
        return search(userId, null, queryVector, limit);
    }

    public List<MemoryModels.MemoryMatch> search(long userId, Long spaceId, float[] queryVector, int limit) {
        if (queryVector == null || queryVector.length == 0) {
            return List.of();
        }
        ensureCollection(queryVector.length);

        Map<String, Object> filter = spaceId != null
                ? Map.of("must", List.of(Map.of("key", "spaceId", "match", Map.of("value", spaceId))))
                : Map.of("must", List.of(Map.of("key", "userId", "match", Map.of("value", userId))));
        Map<String, Object> request = Map.of(
                "vector", toFloatList(queryVector),
                "limit", Math.max(1, limit),
                "with_payload", true,
                "filter", filter);

        JsonNode response = restClient.post()
                .uri("/collections/{name}/points/search", collection)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);

        List<MemoryModels.MemoryMatch> matches = new ArrayList<>();
        if (response == null || !response.has("result")) {
            return matches;
        }
        for (JsonNode item : response.path("result")) {
            JsonNode payload = item.path("payload");
            matches.add(new MemoryModels.MemoryMatch(
                    item.path("id").asText(""),
                    payload.path("conversationId").asLong(0L),
                    payload.path("speakerLabel").asText("Speaker 0"),
                    payload.path("text").asText(""),
                    item.path("score").asDouble(0.0),
                    payload.path("timestamp").asLong(0L)));
        }
        return matches;
    }

    public static String deterministicPointId(long userId, long conversationId, String key) {
        String raw = userId + ":" + conversationId + ":" + key;
        return UUID.nameUUIDFromBytes(raw.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private List<Float> toFloatList(float[] vector) {
        List<Float> list = new ArrayList<>(vector.length);
        for (float v : vector) {
            list.add(v);
        }
        return list;
    }

    public record VectorPoint(String id, float[] vector, Map<String, Object> payload) {
    }
}
