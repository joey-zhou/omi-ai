package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.OfflineSyncService;
import io.github.joeyzhou.omi.memory.SyncJobRecord;
import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Minimal upstream-aligned REST endpoints for conversations, memories, Qdrant RAG Q&A,
 * and idempotent offline audio sync uploads.
 */
@RestController
@RequestMapping("/v1")
public class OmiRestController {

    private final ConversationLifecycleService lifecycleService;
    private final OfflineSyncService offlineSyncService;

    public OmiRestController(
            ConversationLifecycleService lifecycleService,
            OfflineSyncService offlineSyncService) {
        this.lifecycleService = lifecycleService;
        this.offlineSyncService = offlineSyncService;
    }

    @GetMapping("/conversations")
    public List<MemoryModels.ConversationSummary> listConversations(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        AuthUser user = AuthContext.requireUser();
        return lifecycleService.listConversations(user.userId(), limit, offset);
    }

    @GetMapping("/conversations/{id}")
    public MemoryModels.ConversationDetail getConversation(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        return lifecycleService.getConversationDetail(user.userId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
    }

    @GetMapping("/memories")
    public List<MemoryModels.MemoryMatch> listMemories(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "space_id", required = false) Long spaceId,
            @RequestParam(defaultValue = "10") int limit) {
        AuthUser user = AuthContext.requireUser();
        return lifecycleService.listOrSearchMemories(user.userId(), spaceId, query, limit);
    }

    @PostMapping("/chat/ask")
    public MemoryModels.ChatAskResult askMemories(@Valid @RequestBody OmiProtocolDtos.ChatAskRequest request) {
        AuthUser user = AuthContext.requireUser();
        int topK = request.limit() == null ? 5 : Math.max(1, Math.min(request.limit(), 20));
        return lifecycleService.askMemories(user.userId(), request.spaceId(), request.question(), topK);
    }

    @PostMapping(value = "/sync/audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SyncJobRecord uploadOfflineAudioMultipart(
            @RequestPart("file") MultipartFile file,
            @RequestParam("device_id") String deviceId,
            @RequestParam("sequence_id") String sequenceId,
            @RequestParam(name = "codec", required = false) String codecParam,
            @RequestParam(name = "codec_id", required = false) Integer codecIdParam,
            @RequestParam(name = "sample_rate", defaultValue = "16000") int sampleRate,
            @RequestParam(name = "language", defaultValue = "zh") String language) throws IOException {
        AuthUser user = AuthContext.requireUser();
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Audio file must not be empty");
        }
        OmiCodec codec = resolveCodec(codecIdParam, codecParam, sampleRate);
        return offlineSyncService.submitOfflineBatch(
                user.userId(),
                deviceId,
                sequenceId,
                codec.codecId(),
                codec.sampleRate(),
                language,
                file.getBytes(),
                true);
    }

    @PostMapping(value = "/sync/audio", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SyncJobRecord uploadOfflineAudioJson(@Valid @RequestBody OmiProtocolDtos.OfflineSyncJsonRequest request) {
        AuthUser user = AuthContext.requireUser();
        byte[] rawBytes;
        try {
            rawBytes = Base64.getDecoder().decode(request.audioBase64());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid base64 audio payload");
        }
        if (rawBytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Audio payload must not be empty");
        }
        int sampleRate = request.sampleRate() == null ? 16_000 : request.sampleRate();
        OmiCodec codec = resolveCodec(request.codecId(), request.codec(), sampleRate);
        String language = (request.language() == null || request.language().isBlank()) ? "zh" : request.language();
        return offlineSyncService.submitOfflineBatch(
                user.userId(),
                request.deviceId(),
                request.sequenceId(),
                codec.codecId(),
                codec.sampleRate(),
                language,
                rawBytes,
                true);
    }

    @GetMapping("/sync/jobs/{jobId}")
    public SyncJobRecord getSyncJob(@PathVariable long jobId) {
        AuthUser user = AuthContext.requireUser();
        return offlineSyncService.getJobForUser(jobId, user.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sync job not found"));
    }

    private OmiCodec resolveCodec(Integer codecId, String codecParam, int sampleRate) {
        try {
            if (codecId != null) {
                return OmiCodec.fromCodecId(codecId);
            }
            return OmiCodec.fromQuery(codecParam, sampleRate);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }
}
