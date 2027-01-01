package io.github.joeyzhou.omi.workspace;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.AudioFileDecoder;
import io.github.joeyzhou.omi.audio.SpeechSeparationProcessor;
import io.github.joeyzhou.omi.audio.SpeechUtterance;
import io.github.joeyzhou.omi.audio.SpeechUtteranceBuffer;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.audio.model.CleanRoomModelRegistry;
import io.github.joeyzhou.omi.audio.speaker.SpeakerDiarizationService;
import io.github.joeyzhou.omi.audio.speaker.SpeakerProfileRepository;
import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.device.DeviceService;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.SummaryStreamEvent;
import io.github.joeyzhou.omi.memory.SummaryStreamHub;
import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Three-column workspace REST endpoints: filtered timeline, HTTP Range WAV streaming for WaveSurfer,
 * speaker voiceprint rename/retroactive relabeling, action-item toggling, and Apache PDFBox attachments.
 */
@RestController
@RequestMapping("/v1")
public class WorkspaceController {

    private final MemoryRepository memoryRepository;
    private final SpeakerDiarizationService diarizationService;
    private final SpeakerProfileRepository speakerProfileRepository;
    private final PdfAttachmentService pdfAttachmentService;
    private final TeamSpaceService teamSpaceService;
    private final CleanRoomModelRegistry cleanRoomModelRegistry;
    private final VoiceActivityDetector vadDetector;
    private final SpeechSeparationProcessor speechSeparator;
    private final AsrRouter asrRouter;
    private final ConversationLifecycleService lifecycleService;
    private final SummaryStreamHub summaryStreamHub;
    private final DeviceService deviceService;
    private final OmiProperties properties;

    public WorkspaceController(
            MemoryRepository memoryRepository,
            SpeakerDiarizationService diarizationService,
            SpeakerProfileRepository speakerProfileRepository,
            PdfAttachmentService pdfAttachmentService,
            TeamSpaceService teamSpaceService,
            CleanRoomModelRegistry cleanRoomModelRegistry,
            VoiceActivityDetector vadDetector,
            SpeechSeparationProcessor speechSeparator,
            AsrRouter asrRouter,
            ConversationLifecycleService lifecycleService,
            SummaryStreamHub summaryStreamHub,
            DeviceService deviceService,
            OmiProperties properties) {
        this.memoryRepository = memoryRepository;
        this.diarizationService = diarizationService;
        this.speakerProfileRepository = speakerProfileRepository;
        this.pdfAttachmentService = pdfAttachmentService;
        this.teamSpaceService = teamSpaceService;
        this.cleanRoomModelRegistry = cleanRoomModelRegistry;
        this.vadDetector = vadDetector;
        this.speechSeparator = speechSeparator;
        this.asrRouter = asrRouter;
        this.lifecycleService = lifecycleService;
        this.summaryStreamHub = summaryStreamHub;
        this.deviceService = deviceService;
        this.properties = properties;
    }

    /**
     * Uploads an offline recording (.wav/.pcm natively, or .mp3/.m4a/.webm when ffmpeg is available),
     * runs VAD + speech separation + ASR + local CPU speaker diarization, and persists a full conversation.
     */
    @PostMapping(value = "/conversations/upload-audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MemoryModels.ConversationDetail uploadAudioRecording(
            @RequestPart("file") MultipartFile file,
            @RequestParam(name = "language", defaultValue = "zh") String language,
            @RequestParam(name = "space_id", required = false) Long spaceId,
            @RequestParam(name = "device_id", defaultValue = "web-upload") String deviceId) throws IOException {
        AuthUser user = AuthContext.requireUser();
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Audio file must not be empty");
        }
        if (spaceId != null) {
            teamSpaceService.requireEdit(user.userId(), spaceId);
        }
        if (!asrRouter.inspectStatus().ready()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "未挂载本地 ASR 权重且未配置服务 Key，请先拉取洁净模型或前往「设置 / MCP」配置 ASR");
        }
        byte[] pcm16k;
        try {
            pcm16k = AudioFileDecoder.decodeToPcm16kMono(file.getOriginalFilename(), file.getBytes());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }

        SpeechUtteranceBuffer buffer = new SpeechUtteranceBuffer(
                vadDetector.newSession(), properties.getAudio().getUtteranceSilenceMs());
        List<SpeechUtterance> utterances = new ArrayList<>(buffer.accept(pcm16k));
        SpeechUtterance tail = buffer.flush();
        if (tail != null) {
            utterances.add(tail);
        }
        long durationMs = pcm16k.length / AudioCodecNormalizer.BYTES_PER_MS;
        if (utterances.isEmpty()) {
            utterances.add(new SpeechUtterance(pcm16k, 0L, Math.max(1_000L, durationMs)));
        }

        SpeakerDiarizationService.DiarizationSession speakerSession = diarizationService.newSession(user.userId());
        List<MemoryModels.DraftSegment> drafts = new ArrayList<>(utterances.size());
        int seq = 0;
        for (SpeechUtterance utt : utterances) {
            byte[] enhanced = speechSeparator.enhanceUtterance(utt.pcm16kMono());
            String text = asrRouter.transcribe(enhanced, language);
            if (text == null || text.isBlank()) {
                continue;
            }
            SpeakerDiarizationService.SpeakerAssignment sp = speakerSession.assignFromAudio(enhanced, null);
            String embJson = sp.embedding().length == 0 ? null : speakerProfileRepository.serializeEmbedding(sp.embedding());
            drafts.add(new MemoryModels.DraftSegment(
                    seq++, sp.speakerId(), sp.speakerLabel(), false, text.trim(), utt.startMs(), utt.endMs(), embJson, null));
        }
        if (drafts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "未检测到可识别语音，请确认音频包含清晰人声");
        }

        long convId = lifecycleService.finalizeConversation(
                user.userId(), spaceId, deviceId, "web_upload", language, Instant.now(), durationMs, pcm16k, drafts);
        return teamSpaceService.findReadableConversation(user.userId(), convId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to load uploaded conversation"));
    }

    @GetMapping("/models/status")
    public List<CleanRoomModelRegistry.ModelPackStatus> listCleanRoomModels() {
        AuthContext.requireUser();
        return cleanRoomModelRegistry.inspectModels();
    }

    @GetMapping("/workspace/conversations")
    public WorkspaceTimelineResponse listFilteredConversations(
            @RequestParam(name = "space_id", required = false) Long spaceId,
            @RequestParam(required = false) String date,
            @RequestParam(name = "device_id", required = false) String deviceId,
            @RequestParam(name = "q", required = false) String keyword,
            @RequestParam(defaultValue = "40") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        AuthUser user = AuthContext.requireUser();
        if (spaceId != null) {
            teamSpaceService.requireRead(user.userId(), spaceId);
        }
        List<MemoryModels.ConversationSummary> items = memoryRepository.listConversationsFiltered(
                user.userId(), spaceId, date, deviceId, keyword, limit, offset);
        List<String> devices = memoryRepository.listDistinctDevices(user.userId(), spaceId);
        List<DeviceService.DeviceProfile> deviceProfiles = deviceService.listDevices(user.userId());
        return new WorkspaceTimelineResponse(items, devices, deviceProfiles);
    }

    /**
     * Streams incremental summary title, delta chunks, and action items over SSE for live or finished conversations.
     */
    @GetMapping(value = "/conversations/{id}/summary/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamConversationSummary(@PathVariable long id) throws IOException {
        AuthUser user = AuthContext.requireUser();
        MemoryModels.ConversationDetail detail = teamSpaceService.findReadableConversation(user.userId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));

        SseEmitter active = summaryStreamHub.subscribeIfPresent(id);
        if (active != null) {
            return active;
        }
        SseEmitter emitter = new SseEmitter(15_000L);
        emitter.send(SseEmitter.event().name("summary_started").data(SummaryStreamEvent.started(id)));
        String title = detail.conversation().title();
        if (title != null && !title.isBlank()) {
            emitter.send(SseEmitter.event().name("summary_title").data(SummaryStreamEvent.title(id, title)));
        }
        String summary = detail.conversation().summary();
        if (summary != null && !summary.isBlank()) {
            emitter.send(SseEmitter.event().name("summary_delta").data(SummaryStreamEvent.delta(id, summary)));
        }
        for (MemoryModels.ActionItem item : detail.actionItems()) {
            emitter.send(SseEmitter.event().name("action_item").data(SummaryStreamEvent.actionItem(id, item.description())));
        }
        emitter.send(SseEmitter.event().name("summary_done").data(SummaryStreamEvent.done(id, title)));
        emitter.complete();
        return emitter;
    }

    @GetMapping("/conversations/{id}/audio")
    public ResponseEntity<Resource> streamConversationAudio(
            @PathVariable long id,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) throws IOException {
        AuthUser user = AuthContext.requireUser();
        MemoryModels.ConversationDetail detail = teamSpaceService.findReadableConversation(user.userId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
        String audioPath = detail.conversation().audioPath();
        if (audioPath == null || audioPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Audio recording unavailable");
        }
        Path filePath = Path.of(audioPath);
        if (!Files.isRegularFile(filePath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Audio file missing on disk");
        }

        long fileLength = Files.size(filePath);
        MediaType wavMediaType = MediaType.parseMediaType("audio/wav");
        if (rangeHeader == null || rangeHeader.isBlank()) {
            return ResponseEntity.ok()
                    .contentType(wavMediaType)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .contentLength(fileLength)
                    .body(new FileSystemResource(filePath));
        }

        List<HttpRange> ranges = HttpRange.parseRanges(rangeHeader);
        if (ranges.isEmpty()) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + fileLength)
                    .build();
        }
        HttpRange range = ranges.getFirst();
        long start = range.getRangeStart(fileLength);
        long end = range.getRangeEnd(fileLength);
        int sliceLength = (int) (end - start + 1);
        byte[] slice = new byte[sliceLength];
        try (RandomAccessFile raf = new RandomAccessFile(filePath.toFile(), "r")) {
            raf.seek(start);
            raf.readFully(slice);
        }
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                .contentType(wavMediaType)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + fileLength)
                .contentLength(sliceLength)
                .body(new ByteArrayResource(slice));
    }

    @PatchMapping("/action-items/{id}")
    public MemoryModels.ActionItem updateActionItem(
            @PathVariable long id,
            @RequestBody ActionItemUpdateRequest request) {
        AuthUser user = AuthContext.requireUser();
        MemoryModels.ActionItem existing = memoryRepository.findActionItemById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Action item not found"));
        teamSpaceService.requireEditableConversation(user.userId(), existing.conversationId());
        return memoryRepository.updateActionItemCompletedById(id, request.completed())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Action item not found"));
    }

    @GetMapping("/speakers")
    public List<SpeakerDiarizationService.SpeakerSummary> listSpeakers() {
        AuthUser user = AuthContext.requireUser();
        return diarizationService.listKnownSpeakers(user.userId());
    }

    @PostMapping("/conversations/{id}/speakers/rename")
    public SpeakerDiarizationService.RenameResult renameSpeaker(
            @PathVariable long id,
            @Valid @RequestBody SpeakerRenameRequest request) {
        AuthUser user = AuthContext.requireUser();
        boolean retroactive = request.applyRetroactively() == null || request.applyRetroactively();
        return diarizationService.renameSpeaker(
                user.userId(), id, request.oldLabel(), request.newName(), retroactive);
    }

    @PostMapping(value = "/conversations/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AttachmentSummaryDto uploadAttachment(
            @PathVariable long id,
            @RequestPart("file") MultipartFile file) throws IOException {
        AuthUser user = AuthContext.requireUser();
        AttachmentRepository.AttachmentRecord saved = pdfAttachmentService.uploadPdf(
                user.userId(), id, file.getOriginalFilename(), file.getBytes());
        return AttachmentSummaryDto.from(saved);
    }

    @GetMapping("/conversations/{id}/attachments")
    public List<AttachmentSummaryDto> listAttachments(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        return pdfAttachmentService.listAttachments(user.userId(), id).stream()
                .map(AttachmentSummaryDto::from)
                .toList();
    }

    @GetMapping("/attachments/{id}/file")
    public ResponseEntity<Resource> downloadAttachment(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        AttachmentRepository.AttachmentRecord record = pdfAttachmentService.findAttachment(user.userId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found"));
        Path filePath = Path.of(record.storagePath());
        if (!Files.isRegularFile(filePath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment file missing");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(record.fileName()).build().toString())
                .body(new FileSystemResource(filePath));
    }

    public record WorkspaceTimelineResponse(
            List<MemoryModels.ConversationSummary> conversations,
            List<String> devices,
            List<DeviceService.DeviceProfile> deviceProfiles) {
    }

    public record ActionItemUpdateRequest(boolean completed) {
    }

    public record SpeakerRenameRequest(
            @NotBlank String oldLabel,
            @NotBlank String newName,
            Boolean applyRetroactively) {
    }

    public record AttachmentSummaryDto(
            long id,
            long conversationId,
            String fileName,
            long fileSize,
            int pageCount,
            String previewText,
            String fileUrl) {

        static AttachmentSummaryDto from(AttachmentRepository.AttachmentRecord r) {
            String text = r.extractedText() == null ? "" : r.extractedText();
            String preview = text.length() > 300 ? text.substring(0, 300) + "..." : text;
            return new AttachmentSummaryDto(
                    r.id(),
                    r.conversationId(),
                    r.fileName(),
                    r.fileSize(),
                    r.pageCount(),
                    preview,
                    "/v1/attachments/" + r.id() + "/file");
        }
    }
}
