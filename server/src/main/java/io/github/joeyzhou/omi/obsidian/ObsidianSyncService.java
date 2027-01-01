package io.github.joeyzhou.omi.obsidian;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.device.DeviceService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.OmiAiGateway;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Bidirectional Obsidian / Markdown vault export and sync service.
 */
@Service
public class ObsidianSyncService {

    private static final Logger log = LoggerFactory.getLogger(ObsidianSyncService.class);

    private final MemoryRepository memoryRepository;
    private final TeamSpaceService teamSpaceService;
    private final OmiAiGateway aiGateway;
    private final QdrantVectorClient qdrantClient;
    private final DeviceService deviceService;
    private final OmiProperties properties;

    public ObsidianSyncService(
            MemoryRepository memoryRepository,
            TeamSpaceService teamSpaceService,
            OmiAiGateway aiGateway,
            QdrantVectorClient qdrantClient,
            DeviceService deviceService,
            OmiProperties properties) {
        this.memoryRepository = memoryRepository;
        this.teamSpaceService = teamSpaceService;
        this.aiGateway = aiGateway;
        this.qdrantClient = qdrantClient;
        this.deviceService = deviceService;
        this.properties = properties;
    }

    /**
     * Atomically writes a conversation's Markdown note into {@code <vaultDir>/u<userId>/} when vault sync is configured.
     */
    public Optional<String> syncConversationToVault(long userId, long conversationId) {
        String vaultDir = properties.getObsidian().getVaultDir();
        if (vaultDir == null || vaultDir.isBlank()) {
            return Optional.empty();
        }
        Optional<MemoryModels.ConversationDetail> detailOpt = memoryRepository.findConversationDetail(userId, conversationId);
        if (detailOpt.isEmpty()) {
            return Optional.empty();
        }
        MemoryModels.ConversationDetail detail = detailOpt.get();
        Optional<DeviceService.DeviceProfile> device =
                deviceService.findDevice(detail.conversation().userId(), detail.conversation().deviceId());
        String fileName = ObsidianMarkdownCodec.safeFilename(conversationId, detail.conversation().title());
        String markdown = ObsidianMarkdownCodec.toMarkdown(
                detail,
                device.map(DeviceService.DeviceProfile::displayName).orElse(null),
                device.map(DeviceService.DeviceProfile::tags).orElse(List.of()));
        try {
            Path userDir = Path.of(vaultDir).resolve("u" + userId).normalize();
            Files.createDirectories(userDir);
            Path target = userDir.resolve(fileName).normalize();
            Path tmp = Files.createTempFile(userDir, ".omi-sync-", ".tmp");
            Files.writeString(tmp, markdown, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return Optional.of("u" + userId + "/" + fileName);
        } catch (IOException ex) {
            log.warn("Failed to sync conversation {} into Obsidian vault {}", conversationId, vaultDir, ex);
            return Optional.empty();
        }
    }

    public ExportedMarkdown exportSingle(long userId, long conversationId) {
        MemoryModels.ConversationDetail detail = teamSpaceService.findReadableConversation(userId, conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
        Optional<DeviceService.DeviceProfile> device =
                deviceService.findDevice(detail.conversation().userId(), detail.conversation().deviceId());
        String md = ObsidianMarkdownCodec.toMarkdown(
                detail,
                device.map(DeviceService.DeviceProfile::displayName).orElse(null),
                device.map(DeviceService.DeviceProfile::tags).orElse(List.of()));
        String filename = ObsidianMarkdownCodec.safeFilename(conversationId, detail.conversation().title());
        return new ExportedMarkdown(filename, md);
    }

    public byte[] exportVaultZip(long userId, Long spaceId) throws IOException {
        return exportVaultZip(userId, spaceId, null);
    }

    public byte[] exportVaultZip(long userId, Long spaceId, String deviceId) throws IOException {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        List<MemoryModels.ConversationSummary> summaries =
                memoryRepository.listConversationsFiltered(userId, spaceId, null, deviceId, null, 100, 0);
        Map<String, DeviceService.DeviceProfile> devices = deviceService.indexByUid(userId);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            StringBuilder index = new StringBuilder("# Omi AI Obsidian Vault\n\n");
            for (MemoryModels.ConversationSummary summary : summaries) {
                MemoryModels.ConversationDetail detail =
                        memoryRepository.findConversationDetailById(summary.id()).orElse(null);
                if (detail == null) {
                    continue;
                }
                DeviceService.DeviceProfile profile =
                        summary.deviceId() == null ? null : devices.get(summary.deviceId());
                String fileName = ObsidianMarkdownCodec.safeFilename(summary.id(), summary.title());
                String content = ObsidianMarkdownCodec.toMarkdown(
                        detail,
                        profile == null ? null : profile.displayName(),
                        profile == null ? List.of() : profile.tags());
                zip.putNextEntry(new ZipEntry("Omi-Vault/" + fileName));
                zip.write(content.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                index.append("- [[").append(fileName.replace(".md", "")).append("]] — ")
                        .append(summary.title());
                if (profile != null && profile.customName() != null) {
                    index.append(" (`").append(profile.customName()).append("`)");
                }
                index.append('\n');
            }
            zip.putNextEntry(new ZipEntry("Omi-Vault/Index.md"));
            zip.write(index.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return baos.toByteArray();
    }

    /**
     * Imports an Obsidian Markdown note: updates existing conversation title/summary/action items if
     * {@code omi_conversation_id} is present and editable, or creates a new synced note otherwise.
     */
    public ImportResult importMarkdown(long userId, String markdown, Long overrideSpaceId) {
        ObsidianMarkdownCodec.ParsedMarkdownNote parsed = ObsidianMarkdownCodec.parseMarkdown(markdown);
        Long targetSpaceId = overrideSpaceId != null ? overrideSpaceId : parsed.spaceId();
        if (targetSpaceId != null) {
            teamSpaceService.requireEdit(userId, targetSpaceId);
        }

        if (parsed.conversationId() != null) {
            MemoryModels.ConversationDetail existing =
                    teamSpaceService.requireEditableConversation(userId, parsed.conversationId());
            long convId = existing.conversation().id();
            long ownerId = existing.conversation().userId();
            String nextTitle = parsed.title().isBlank() ? existing.conversation().title() : parsed.title();
            String nextSummary = parsed.summary().isBlank() ? existing.conversation().summary() : parsed.summary();

            memoryRepository.updateConversationTitleAndSummary(convId, nextTitle, nextSummary);
            if (!parsed.actionItems().isEmpty()) {
                memoryRepository.replaceActionItems(convId, ownerId, parsed.actionItems());
            }
            reindexSummary(ownerId, existing.conversation().spaceId(), convId, nextTitle, nextSummary);
            return new ImportResult(convId, "UPDATED", nextTitle, parsed.actionItems().size());
        }

        Instant now = Instant.now();
        long convId = memoryRepository.createConversation(
                userId, targetSpaceId, "obsidian-sync", "obsidian", parsed.language(), "COMPLETED", now);
        memoryRepository.updateConversationFinalized(
                convId, parsed.title(), parsed.summary(), "COMPLETED", null, 0L, now);

        List<MemoryModels.DraftSegment> drafts = new ArrayList<>();
        int seq = 0;
        for (ObsidianMarkdownCodec.ParsedTranscriptLine line : parsed.transcriptLines()) {
            drafts.add(new MemoryModels.DraftSegment(
                    seq++, null, line.speakerLabel(), false, line.text(), line.startMs(), line.startMs() + 1000L, null, line.doaAngleDeg()));
        }
        if (drafts.isEmpty() && !parsed.summary().isBlank()) {
            drafts.add(new MemoryModels.DraftSegment(0, null, "Obsidian", false, parsed.summary(), 0L, 1000L));
        }
        memoryRepository.insertSegments(convId, userId, drafts);
        if (!parsed.actionItems().isEmpty()) {
            memoryRepository.replaceActionItems(convId, userId, parsed.actionItems());
        }
        reindexSummary(userId, targetSpaceId, convId, parsed.title(), parsed.summary());
        return new ImportResult(convId, "CREATED", parsed.title(), parsed.actionItems().size());
    }

    private void reindexSummary(long ownerId, Long spaceId, long convId, String title, String summary) {
        String text = (title == null ? "" : title) + " - " + (summary == null ? "" : summary);
        if (text.trim().equals("-")) {
            return;
        }
        try {
            float[] vector = aiGateway.embed(text);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("userId", ownerId);
            payload.put("spaceId", spaceId == null ? 0L : spaceId);
            payload.put("conversationId", convId);
            payload.put("speakerLabel", "Obsidian Sync");
            payload.put("text", text);
            payload.put("timestamp", Instant.now().getEpochSecond());
            String pointId = QdrantVectorClient.deterministicPointId(ownerId, convId, "summary");
            qdrantClient.upsertPoints(List.of(new QdrantVectorClient.VectorPoint(pointId, vector, payload)));
        } catch (RuntimeException ex) {
            log.warn("Failed to reindex Obsidian synced note for conversation {}", convId, ex);
        }
    }

    public record ExportedMarkdown(String fileName, String content) {
    }

    public record ImportResult(long conversationId, String action, String title, int syncedActionItems) {
    }
}
