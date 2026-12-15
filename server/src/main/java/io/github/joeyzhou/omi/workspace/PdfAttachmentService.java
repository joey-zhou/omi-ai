package io.github.joeyzhou.omi.workspace;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.OmiAiGateway;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pure Apache-2.0 meeting PDF attachment storage and text indexing using Apache PDFBox
 * (zero AGPL layout/table model dependencies).
 */
@Service
public class PdfAttachmentService {

    private static final Logger log = LoggerFactory.getLogger(PdfAttachmentService.class);
    private static final int MAX_EXTRACTED_CHARS = 60_000;
    private static final int QDRANT_CHUNK_CHARS = 600;

    private final Path attachmentRoot;
    private final AttachmentRepository attachmentRepository;
    private final MemoryRepository memoryRepository;
    private final OmiAiGateway aiGateway;
    private final QdrantVectorClient qdrantClient;

    public PdfAttachmentService(
            OmiProperties properties,
            AttachmentRepository attachmentRepository,
            MemoryRepository memoryRepository,
            OmiAiGateway aiGateway,
            QdrantVectorClient qdrantClient) {
        this.attachmentRoot = Path.of(properties.getStorage().getAttachmentDir()).toAbsolutePath().normalize();
        this.attachmentRepository = attachmentRepository;
        this.memoryRepository = memoryRepository;
        this.aiGateway = aiGateway;
        this.qdrantClient = qdrantClient;
    }

    public AttachmentRepository.AttachmentRecord uploadPdf(
            long userId,
            long conversationId,
            String originalFileName,
            byte[] pdfBytes) {
        if (memoryRepository.findConversationDetail(userId, conversationId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
        if (pdfBytes == null || pdfBytes.length < 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF file is empty");
        }
        String safeName = sanitizeFileName(originalFileName);
        int pageCount;
        String extractedText;
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            pageCount = doc.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            String rawText = stripper.getText(doc);
            extractedText = rawText == null ? "" : rawText.trim();
            if (extractedText.length() > MAX_EXTRACTED_CHARS) {
                extractedText = extractedText.substring(0, MAX_EXTRACTED_CHARS);
            }
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid PDF document");
        }

        Path target = attachmentRoot
                .resolve(String.valueOf(userId))
                .resolve("conv-" + conversationId)
                .resolve(UUID.randomUUID() + "-" + safeName);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, pdfBytes);
        } catch (IOException ex) {
            log.error("Failed to store PDF attachment at {}", target, ex);
            throw new IllegalStateException("Failed to persist PDF attachment", ex);
        }

        AttachmentRepository.AttachmentRecord saved = attachmentRepository.insert(
                conversationId,
                userId,
                safeName,
                "application/pdf",
                pdfBytes.length,
                target.toString(),
                pageCount,
                extractedText);
        indexExtractedTextInQdrant(saved);
        return saved;
    }

    public List<AttachmentRepository.AttachmentRecord> listAttachments(long userId, long conversationId) {
        return attachmentRepository.listByConversation(userId, conversationId);
    }

    public Optional<AttachmentRepository.AttachmentRecord> findAttachment(long userId, long attachmentId) {
        return attachmentRepository.findByIdForUser(userId, attachmentId);
    }

    private void indexExtractedTextInQdrant(AttachmentRepository.AttachmentRecord attachment) {
        String text = attachment.extractedText();
        if (text == null || text.isBlank()) {
            return;
        }
        List<QdrantVectorClient.VectorPoint> points = new ArrayList<>();
        long nowSec = Instant.now().getEpochSecond();
        int chunkIndex = 0;
        for (int offset = 0; offset < text.length() && chunkIndex < 20; offset += QDRANT_CHUNK_CHARS) {
            int end = Math.min(text.length(), offset + QDRANT_CHUNK_CHARS);
            String chunk = text.substring(offset, end).trim();
            if (chunk.isEmpty()) {
                continue;
            }
            float[] vector = aiGateway.embed(chunk);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("userId", attachment.userId());
            payload.put("conversationId", attachment.conversationId());
            payload.put("attachmentId", attachment.id());
            payload.put("speakerLabel", "PDF: " + attachment.fileName());
            payload.put("text", chunk);
            payload.put("timestamp", nowSec);
            String pointId = QdrantVectorClient.deterministicPointId(
                    attachment.userId(),
                    attachment.conversationId(),
                    "att-" + attachment.id() + "-" + chunkIndex);
            points.add(new QdrantVectorClient.VectorPoint(pointId, vector, payload));
            chunkIndex++;
        }
        if (!points.isEmpty()) {
            try {
                qdrantClient.upsertPoints(points);
            } catch (RuntimeException ex) {
                log.warn("Failed to index PDF attachment id={} into Qdrant", attachment.id(), ex);
            }
        }
    }

    private String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "document.pdf";
        }
        String base = Path.of(raw).getFileName().toString().replaceAll("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]", "_");
        return base.toLowerCase().endsWith(".pdf") ? base : base + ".pdf";
    }
}
