package io.github.joeyzhou.omi.obsidian;

import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.OmiAiGateway;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    public ObsidianSyncService(
            MemoryRepository memoryRepository,
            TeamSpaceService teamSpaceService,
            OmiAiGateway aiGateway,
            QdrantVectorClient qdrantClient) {
        this.memoryRepository = memoryRepository;
        this.teamSpaceService = teamSpaceService;
        this.aiGateway = aiGateway;
        this.qdrantClient = qdrantClient;
    }

    public ExportedMarkdown exportSingle(long userId, long conversationId) {
        MemoryModels.ConversationDetail detail = teamSpaceService.findReadableConversation(userId, conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
        String md = ObsidianMarkdownCodec.toMarkdown(detail);
        String filename = ObsidianMarkdownCodec.safeFilename(conversationId, detail.conversation().title());
        return new ExportedMarkdown(filename, md);
    }

    public byte[] exportVaultZip(long userId, Long spaceId) throws IOException {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        List<MemoryModels.ConversationSummary> summaries =
                memoryRepository.listConversationsFiltered(userId, spaceId, null, null, null, 100, 0);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            StringBuilder index = new StringBuilder("# Omi AI Obsidian Vault\n\n");
            for (MemoryModels.ConversationSummary summary : summaries) {
                MemoryModels.ConversationDetail detail =
                        memoryRepository.findConversationDetailById(summary.id()).orElse(null);
                if (detail == null) {
                    continue;
                }
                String fileName = ObsidianMarkdownCodec.safeFilename(summary.id(), summary.title());
                String content = ObsidianMarkdownCodec.toMarkdown(detail);
                zip.putNextEntry(new ZipEntry("Omi-Vault/" + fileName));
                zip.write(content.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                index.append("- [[").append(fileName.replace(".md", "")).append("]] — ")
                        .append(summary.title()).append('\n');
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
