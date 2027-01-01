package io.github.joeyzhou.omi.obsidian;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST endpoints for Obsidian / Markdown export (single .md & full vault .zip) and bidirectional import.
 */
@RestController
@RequestMapping("/v1")
public class ObsidianSyncController {

    private final ObsidianSyncService obsidianSyncService;

    public ObsidianSyncController(ObsidianSyncService obsidianSyncService) {
        this.obsidianSyncService = obsidianSyncService;
    }

    @GetMapping("/conversations/{id}/markdown")
    public ResponseEntity<byte[]> exportSingleMarkdown(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        ObsidianSyncService.ExportedMarkdown exported = obsidianSyncService.exportSingle(user.userId(), id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(exported.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(exported.content().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/export/obsidian")
    public ResponseEntity<byte[]> exportVaultZip(
            @RequestParam(name = "space_id", required = false) Long spaceId,
            @RequestParam(name = "device_id", required = false) String deviceId)
            throws IOException {
        AuthUser user = AuthContext.requireUser();
        byte[] zipBytes = obsidianSyncService.exportVaultZip(user.userId(), spaceId, deviceId);
        String name = spaceId == null ? "omi-obsidian-vault.zip" : "omi-space-" + spaceId + "-vault.zip";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(zipBytes);
    }

    @PostMapping(value = "/import/markdown", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ObsidianSyncService.ImportResult importJson(@Valid @RequestBody MarkdownImportRequest request) {
        AuthUser user = AuthContext.requireUser();
        return obsidianSyncService.importMarkdown(user.userId(), request.markdown(), request.spaceId());
    }

    @PostMapping(value = "/import/markdown", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ObsidianSyncService.ImportResult importMultipart(
            @RequestPart("file") MultipartFile file,
            @RequestParam(name = "space_id", required = false) Long spaceId) throws IOException {
        AuthUser user = AuthContext.requireUser();
        String md = new String(file.getBytes(), StandardCharsets.UTF_8);
        return obsidianSyncService.importMarkdown(user.userId(), md, spaceId);
    }

    public record MarkdownImportRequest(@NotBlank String markdown, Long spaceId) {
    }
}
