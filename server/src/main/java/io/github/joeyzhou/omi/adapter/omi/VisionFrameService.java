package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.OmiAiGateway;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Persists reassembled Omi Glass JPEG frames to local storage and indexes visual context into Qdrant.
 */
@Service
public class VisionFrameService {

    private static final Logger log = LoggerFactory.getLogger(VisionFrameService.class);

    private final Path visionRoot;
    private final VisionFrameRepository frameRepository;
    private final OmiAiGateway aiGateway;
    private final QdrantVectorClient qdrantClient;

    public VisionFrameService(
            OmiProperties properties,
            VisionFrameRepository frameRepository,
            OmiAiGateway aiGateway,
            QdrantVectorClient qdrantClient) {
        this.visionRoot = Path.of(properties.getStorage().getVisionDir()).toAbsolutePath().normalize();
        this.frameRepository = frameRepository;
        this.aiGateway = aiGateway;
        this.qdrantClient = qdrantClient;
    }

    public VisionFrameRepository.VisionFrameRecord saveFrame(
            long userId,
            Long conversationId,
            String deviceId,
            byte[] jpegBytes,
            String sceneCaption,
            Instant capturedAt) {
        if (jpegBytes == null || jpegBytes.length < 4
                || (jpegBytes[0] & 0xFF) != 0xFF
                || (jpegBytes[1] & 0xFF) != 0xD8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payload is not a valid JPEG image");
        }
        Instant captured = capturedAt == null ? Instant.now() : capturedAt;
        String safeDevice = (deviceId == null || deviceId.isBlank())
                ? "omi-glass"
                : deviceId.replaceAll("[^a-zA-Z0-9._-]", "_");

        Path target = visionRoot
                .resolve(String.valueOf(userId))
                .resolve(safeDevice + "-" + captured.toEpochMilli() + "-" + UUID.randomUUID().toString().substring(0, 8) + ".jpg");
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, jpegBytes);
        } catch (IOException ex) {
            log.error("Failed to write Omi Glass JPEG frame at {}", target, ex);
            throw new IllegalStateException("Failed to persist vision frame", ex);
        }

        String resolvedCaption = (sceneCaption == null || sceneCaption.isBlank())
                ? "Omi Glass snapshot (" + (jpegBytes.length / 1024) + " KB) from " + safeDevice
                : sceneCaption.trim();

        VisionFrameRepository.VisionFrameRecord saved = frameRepository.insert(
                conversationId,
                userId,
                safeDevice,
                target.toString(),
                jpegBytes.length,
                resolvedCaption,
                captured);

        indexVisionContext(saved);
        return saved;
    }

    public List<VisionFrameRepository.VisionFrameRecord> listConversationFrames(long userId, long conversationId) {
        return frameRepository.listByConversation(userId, conversationId);
    }

    public List<VisionFrameRepository.VisionFrameRecord> listRecentFrames(long userId, int limit) {
        return frameRepository.listRecentByUser(userId, limit);
    }

    public Optional<VisionFrameRepository.VisionFrameRecord> findFrame(long userId, long frameId) {
        return frameRepository.findByIdForUser(userId, frameId);
    }

    private void indexVisionContext(VisionFrameRepository.VisionFrameRecord frame) {
        if (frame.sceneCaption() == null || frame.sceneCaption().isBlank()) {
            return;
        }
        try {
            float[] vec = aiGateway.embed(frame.sceneCaption());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("userId", frame.userId());
            payload.put("conversationId", frame.conversationId() == null ? 0L : frame.conversationId());
            payload.put("visionFrameId", frame.id());
            payload.put("speakerLabel", "Omi Glass");
            payload.put("text", frame.sceneCaption());
            payload.put("timestamp", frame.capturedAt().getEpochSecond());
            String pointId = QdrantVectorClient.deterministicPointId(
                    frame.userId(),
                    frame.conversationId() == null ? 0L : frame.conversationId(),
                    "vision-" + frame.id());
            qdrantClient.upsertPoints(List.of(new QdrantVectorClient.VectorPoint(pointId, vec, payload)));
        } catch (RuntimeException ex) {
            log.warn("Failed to index Omi Glass frame id={} into Qdrant", frame.id(), ex);
        }
    }
}
