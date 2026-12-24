package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.SyncJobRecord;
import io.github.joeyzhou.omi.memory.SyncJobStatus;
import io.github.joeyzhou.omi.memory.SyncJobStore;
import io.github.joeyzhou.omi.memory.SyncLeaseStore;
import io.github.joeyzhou.omi.obsidian.ObsidianSyncService;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.security.JwtTokenService;
import io.github.joeyzhou.omi.security.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Receives official BasedHardware/omi Developer Webhooks for real-time transcript segments
 * ({@code POST /v1/webhooks/omi/transcript}) and finalized memories ({@code POST /v1/webhooks/omi/memory})
 * with JWT or {@code uid + secret} authentication and idempotent persistence across retries.
 */
@Service
public class OmiWebhookService {

    private static final Logger log = LoggerFactory.getLogger(OmiWebhookService.class);
    private static final String LEASE_PREFIX = "omi:webhook:";
    private static final int MAX_KEY_LEN = 120;

    private final JwtTokenService jwtTokenService;
    private final UserRepository userRepository;
    private final MemoryRepository memoryRepository;
    private final ConversationLifecycleService lifecycleService;
    private final ObsidianSyncService obsidianSyncService;
    private final SyncJobStore syncJobStore;
    private final SyncLeaseStore syncLeaseStore;
    private final OmiProperties properties;

    public OmiWebhookService(
            JwtTokenService jwtTokenService,
            UserRepository userRepository,
            MemoryRepository memoryRepository,
            ConversationLifecycleService lifecycleService,
            ObsidianSyncService obsidianSyncService,
            SyncJobStore syncJobStore,
            SyncLeaseStore syncLeaseStore,
            OmiProperties properties) {
        this.jwtTokenService = jwtTokenService;
        this.userRepository = userRepository;
        this.memoryRepository = memoryRepository;
        this.lifecycleService = lifecycleService;
        this.obsidianSyncService = obsidianSyncService;
        this.syncJobStore = syncJobStore;
        this.syncLeaseStore = syncLeaseStore;
        this.properties = properties;
    }

    /**
     * Authenticates an incoming Omi App Developer Webhook via:
     * 1) JWT in {@code Authorization: Bearer|Token <jwt>}, {@code X-API-Key}, or query {@code token};
     * 2) Configured {@code OMI_WEBHOOK_SECRET} (constant-time check) paired with {@code uid} (userId or username).
     */
    public AuthUser authenticate(
            String authHeader,
            String apiKeyHeader,
            String queryToken,
            String secretHeader,
            String querySecret,
            String uid) {
        String bearerOrToken = extractHeaderToken(authHeader);
        if (!bearerOrToken.isBlank()) {
            Optional<AuthUser> jwtUser = jwtTokenService.verify(bearerOrToken);
            if (jwtUser.isPresent()) {
                return jwtUser.get();
            }
        }
        if (apiKeyHeader != null && !apiKeyHeader.isBlank()) {
            Optional<AuthUser> apiKeyUser = jwtTokenService.verify(apiKeyHeader.trim());
            if (apiKeyUser.isPresent()) {
                return apiKeyUser.get();
            }
        }
        if (queryToken != null && !queryToken.isBlank()) {
            Optional<AuthUser> queryUser = jwtTokenService.verify(queryToken.trim());
            if (queryUser.isPresent()) {
                return queryUser.get();
            }
        }

        String configuredSecret = properties.getWebhook().getSecret();
        if (configuredSecret != null && !configuredSecret.isBlank()) {
            String candidateSecret = firstNonBlank(secretHeader, querySecret, bearerOrToken);
            if (constantTimeEquals(configuredSecret.trim(), candidateSecret)) {
                return resolveUserByUid(uid);
            }
        }

        throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Unauthorized webhook: provide a valid JWT or configure OMI_WEBHOOK_SECRET with uid");
    }

    public TranscriptWebhookResponse ingestTranscript(AuthUser user, String querySessionId, JsonNode payload) {
        if (payload == null || payload.isNull()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Empty transcript webhook payload");
        }
        JsonNode segmentsNode = extractTranscriptArray(payload);
        if (segmentsNode == null || !segmentsNode.isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Transcript payload must be a JSON array or contain segments");
        }

        String rawSessionId = firstNonBlank(
                querySessionId,
                payload.isObject() ? payload.path("session_id").asText("") : "",
                "default-" + user.userId());
        String scopeKey = "omi-wh-tx-u" + user.userId();
        String seqKey = safeId(rawSessionId);
        String leaseKey = LEASE_PREFIX + scopeKey + ":" + seqKey;
        String ownerToken = UUID.randomUUID().toString();
        long leaseMs = Math.max(15_000L, properties.getSync().getLeaseMs());

        if (!syncLeaseStore.tryAcquire(leaseKey, ownerToken, leaseMs)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Concurrent update for session_id in progress");
        }

        try {
            List<MemoryModels.DraftSegment> incoming = parseSegments(segmentsNode);
            Optional<SyncJobRecord> existingJob = syncJobStore.findByDeviceAndSequence(scopeKey, seqKey);
            long conversationId;
            List<MemoryModels.TranscriptSegment> existingSegments;

            if (existingJob.isPresent() && existingJob.get().conversationId() != null) {
                conversationId = existingJob.get().conversationId();
                existingSegments = memoryRepository.findConversationDetail(user.userId(), conversationId)
                        .map(MemoryModels.ConversationDetail::segments)
                        .orElse(List.of());
            } else {
                String language = payload.isObject() ? firstNonBlank(payload.path("language").asText(""), "zh") : "zh";
                conversationId = memoryRepository.createConversation(
                        user.userId(), null, truncate(rawSessionId, 128), "omi_webhook_tx",
                        truncate(language, 16), "ACTIVE", Instant.now());
                syncJobStore.recordCompletedStreamJob(
                        user.userId(), scopeKey, seqKey, 0, 16_000, truncate(language, 16), conversationId);
                existingSegments = List.of();
            }

            Set<String> seen = new HashSet<>();
            long maxEndMs = 0L;
            for (MemoryModels.TranscriptSegment seg : existingSegments) {
                seen.add(segmentFingerprint(seg.startMs(), seg.endMs(), seg.speakerLabel(), seg.text()));
                if (seg.endMs() > maxEndMs) {
                    maxEndMs = seg.endMs();
                }
            }

            List<MemoryModels.DraftSegment> toInsert = new ArrayList<>();
            int nextSeq = existingSegments.size();
            for (MemoryModels.DraftSegment seg : incoming) {
                String fp = segmentFingerprint(seg.startMs(), seg.endMs(), seg.speakerLabel(), seg.text());
                if (!seen.add(fp)) {
                    continue;
                }
                toInsert.add(new MemoryModels.DraftSegment(
                        nextSeq++, seg.speakerId(), seg.speakerLabel(), seg.isUser(),
                        seg.text(), seg.startMs(), seg.endMs(), seg.embeddingJson(), seg.doaAngleDeg()));
                if (seg.endMs() > maxEndMs) {
                    maxEndMs = seg.endMs();
                }
            }

            if (!toInsert.isEmpty()) {
                memoryRepository.insertSegments(conversationId, user.userId(), toInsert);
                memoryRepository.updateConversationTiming(conversationId, maxEndMs, Instant.now());
            }

            int duplicates = Math.max(0, incoming.size() - toInsert.size());
            log.info("Omi transcript webhook user={} session={} convId={} inserted={} duplicates={}",
                    user.userId(), rawSessionId, conversationId, toInsert.size(), duplicates);
            return new TranscriptWebhookResponse("ok", conversationId, rawSessionId, toInsert.size(), duplicates);
        } finally {
            syncLeaseStore.release(leaseKey, ownerToken);
        }
    }

    public MemoryWebhookResponse ingestMemory(AuthUser user, String querySessionId, JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Memory webhook payload must be a JSON object");
        }
        if (payload.path("discarded").asBoolean(false)) {
            return new MemoryWebhookResponse("ignored", null, null, false, 0, 0, 0, false, null);
        }

        String rawMemoryId = firstNonBlank(
                payload.path("id").asText(""),
                payload.path("session_id").asText(""),
                querySessionId,
                sha256Hex(payload.toString()).substring(0, 32));
        String scopeKey = "omi-wh-mem-u" + user.userId();
        String seqKey = safeId(rawMemoryId);
        String leaseKey = LEASE_PREFIX + scopeKey + ":" + seqKey;
        String ownerToken = UUID.randomUUID().toString();
        long leaseMs = Math.max(30_000L, properties.getSync().getLeaseMs());

        if (!syncLeaseStore.tryAcquire(leaseKey, ownerToken, leaseMs)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Concurrent ingestion for memory id in progress");
        }

        try {
            Optional<SyncJobRecord> existing = syncJobStore.findByDeviceAndSequence(scopeKey, seqKey);
            if (existing.isPresent()
                    && existing.get().status() == SyncJobStatus.COMPLETED
                    && existing.get().conversationId() != null) {
                return new MemoryWebhookResponse(
                        "ok", existing.get().conversationId(), rawMemoryId, true, 0, 0, 0, false, null);
            }

            JsonNode structured = payload.path("structured");
            String title = firstNonBlank(
                    structured.path("title").asText(""),
                    payload.path("title").asText(""));
            String summary = firstNonBlank(
                    structured.path("overview").asText(""),
                    structured.path("summary").asText(""),
                    payload.path("overview").asText(""));
            String language = truncate(firstNonBlank(payload.path("language").asText(""), "zh"), 16);
            Instant startedAt = firstInstant(
                    payload.path("started_at").asText(""),
                    payload.path("created_at").asText(""));
            Instant endedAt = firstInstant(
                    payload.path("finished_at").asText(""),
                    payload.path("ended_at").asText(""));

            JsonNode segmentsNode = payload.has("transcript_segments")
                    ? payload.path("transcript_segments")
                    : payload.path("segments");
            List<MemoryModels.DraftSegment> segments = segmentsNode.isArray() ? parseSegments(segmentsNode) : List.of();
            List<String> actionItems = parseActionItems(structured.path("action_items"));

            ConversationLifecycleService.ExternalMemoryResult saved = lifecycleService.finalizeExternalMemory(
                    user.userId(),
                    truncate(rawMemoryId, 128),
                    "omi_webhook_mem",
                    language,
                    title,
                    summary,
                    startedAt,
                    endedAt,
                    segments,
                    actionItems);

            syncJobStore.recordCompletedStreamJob(
                    user.userId(), scopeKey, seqKey, 0, 16_000, language, saved.conversationId());

            Optional<String> obsidianFile = obsidianSyncService.syncConversationToVault(
                    user.userId(), saved.conversationId());

            return new MemoryWebhookResponse(
                    "ok",
                    saved.conversationId(),
                    rawMemoryId,
                    false,
                    saved.segmentCount(),
                    saved.actionItemCount(),
                    saved.qdrantIndexedCount(),
                    obsidianFile.isPresent(),
                    obsidianFile.orElse(null));
        } finally {
            syncLeaseStore.release(leaseKey, ownerToken);
        }
    }

    private AuthUser resolveUserByUid(String uid) {
        if (uid == null || uid.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Webhook uid is required when using secret auth");
        }
        String trimmed = uid.trim();
        Optional<UserRepository.UserRecord> byId = Optional.empty();
        try {
            byId = userRepository.findById(Long.parseLong(trimmed));
        } catch (NumberFormatException ignored) {
            // Fall through to username lookup.
        }
        UserRepository.UserRecord record = byId
                .or(() -> userRepository.findByUsername(trimmed))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown webhook uid: " + trimmed));
        return record.toAuthUser();
    }

    private static JsonNode extractTranscriptArray(JsonNode payload) {
        if (payload.isArray()) {
            return payload;
        }
        if (payload.has("segments")) {
            return payload.path("segments");
        }
        if (payload.has("transcript_segments")) {
            return payload.path("transcript_segments");
        }
        return null;
    }

    private static List<MemoryModels.DraftSegment> parseSegments(JsonNode arrayNode) {
        List<MemoryModels.DraftSegment> segments = new ArrayList<>();
        int seq = 0;
        for (JsonNode node : arrayNode) {
            String text = node.path("text").asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            String speaker = truncate(firstNonBlank(node.path("speaker").asText(""), "SPEAKER_00"), 64);
            boolean isUser = node.path("is_user").asBoolean(false);
            long startMs = Math.max(0L, Math.round(node.path("start").asDouble(0.0) * 1000.0));
            long endMs = Math.max(startMs, Math.round(node.path("end").asDouble(startMs / 1000.0) * 1000.0));
            segments.add(new MemoryModels.DraftSegment(seq++, null, speaker, isUser, text, startMs, endMs));
        }
        return segments;
    }

    private static List<String> parseActionItems(JsonNode actionNode) {
        List<String> items = new ArrayList<>();
        if (!actionNode.isArray()) {
            return items;
        }
        for (JsonNode node : actionNode) {
            String text = node.isTextual()
                    ? node.asText("").trim()
                    : node.path("description").asText("").trim();
            if (!text.isEmpty()) {
                items.add(text);
            }
        }
        return items;
    }

    private static String segmentFingerprint(long startMs, long endMs, String speaker, String text) {
        return startMs + "|" + endMs + "|" + (speaker == null ? "" : speaker.trim()) + "|" + (text == null ? "" : text.trim());
    }

    private static String extractHeaderToken(String authHeader) {
        if (authHeader == null || authHeader.isBlank()) {
            return "";
        }
        if (authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authHeader.substring(7).trim();
        }
        if (authHeader.regionMatches(true, 0, "Token ", 0, 6)) {
            return authHeader.substring(6).trim();
        }
        return "";
    }

    private static boolean constantTimeEquals(String expected, String candidate) {
        if (expected == null || candidate == null || candidate.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                candidate.trim().getBytes(StandardCharsets.UTF_8));
    }

    private static Instant firstInstant(String... values) {
        for (String val : values) {
            if (val != null && !val.isBlank()) {
                try {
                    return Instant.parse(val.trim());
                } catch (DateTimeParseException ignored) {
                    // Try next candidate timestamp.
                }
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String val : values) {
            if (val != null && !val.isBlank()) {
                return val.trim();
            }
        }
        return "";
    }

    private static String safeId(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        return trimmed.length() <= MAX_KEY_LEN ? trimmed : sha256Hex(trimmed).substring(0, 48);
    }

    private static String truncate(String val, int maxLen) {
        if (val == null) {
            return "";
        }
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record TranscriptWebhookResponse(
            String status,
            long conversationId,
            String sessionId,
            int insertedSegments,
            int skippedDuplicates) {
    }

    public record MemoryWebhookResponse(
            String status,
            Long conversationId,
            String memoryId,
            boolean duplicate,
            int segmentCount,
            int actionItemCount,
            int qdrantIndexedCount,
            boolean obsidianSynced,
            String obsidianFile) {
    }
}
