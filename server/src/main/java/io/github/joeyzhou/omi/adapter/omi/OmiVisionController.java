package io.github.joeyzhou.omi.adapter.omi;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.server.ResponseStatusException;

/**
 * Omi Glass JPEG frame upload and retrieval endpoints isolated inside {@code adapter/omi}.
 */
@RestController
@RequestMapping("/v1")
public class OmiVisionController {

    private final VisionFrameService visionFrameService;

    public OmiVisionController(VisionFrameService visionFrameService) {
        this.visionFrameService = visionFrameService;
    }

    @PostMapping(value = "/vision/frames", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public VisionFrameDto uploadMultipart(
            @RequestPart("file") MultipartFile file,
            @RequestParam(name = "device_id", defaultValue = "omi-glass") String deviceId,
            @RequestParam(name = "conversation_id", required = false) Long conversationId,
            @RequestParam(name = "caption", required = false) String caption,
            @RequestParam(name = "captured_at_ms", required = false) Long capturedAtMs) throws IOException {
        AuthUser user = AuthContext.requireUser();
        Instant captured = capturedAtMs == null ? Instant.now() : Instant.ofEpochMilli(capturedAtMs);
        VisionFrameRepository.VisionFrameRecord saved = visionFrameService.saveFrame(
                user.userId(), conversationId, deviceId, file.getBytes(), caption, captured);
        return VisionFrameDto.from(saved);
    }

    @PostMapping(value = "/vision/frames", consumes = MediaType.APPLICATION_JSON_VALUE)
    public VisionFrameDto uploadJson(@Valid @RequestBody VisionFrameJsonRequest request) {
        AuthUser user = AuthContext.requireUser();
        byte[] jpeg;
        try {
            jpeg = Base64.getDecoder().decode(request.imageBase64());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid base64 JPEG payload");
        }
        Instant captured = request.capturedAtMs() == null
                ? Instant.now()
                : Instant.ofEpochMilli(request.capturedAtMs());
        VisionFrameRepository.VisionFrameRecord saved = visionFrameService.saveFrame(
                user.userId(), request.conversationId(), request.deviceId(), jpeg, request.caption(), captured);
        return VisionFrameDto.from(saved);
    }

    @GetMapping("/conversations/{id}/frames")
    public List<VisionFrameDto> listConversationFrames(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        return visionFrameService.listConversationFrames(user.userId(), id).stream()
                .map(VisionFrameDto::from)
                .toList();
    }

    @GetMapping("/vision/frames")
    public List<VisionFrameDto> listRecentFrames(@RequestParam(defaultValue = "20") int limit) {
        AuthUser user = AuthContext.requireUser();
        return visionFrameService.listRecentFrames(user.userId(), limit).stream()
                .map(VisionFrameDto::from)
                .toList();
    }

    @GetMapping("/vision/frames/{id}/image")
    public ResponseEntity<Resource> getFrameImage(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        VisionFrameRepository.VisionFrameRecord frame = visionFrameService.findFrame(user.userId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vision frame not found"));
        Path path = Path.of(frame.storagePath());
        if (!Files.isRegularFile(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vision image missing on disk");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .body(new FileSystemResource(path));
    }

    public record VisionFrameJsonRequest(
            @JsonProperty("device_id") String deviceId,
            @JsonProperty("conversation_id") Long conversationId,
            String caption,
            @JsonProperty("captured_at_ms") Long capturedAtMs,
            @JsonProperty("image_base64") @NotBlank String imageBase64) {
    }

    public record VisionFrameDto(
            long id,
            Long conversationId,
            String deviceId,
            int byteSize,
            String sceneCaption,
            Instant capturedAt,
            String imageUrl) {

        static VisionFrameDto from(VisionFrameRepository.VisionFrameRecord r) {
            return new VisionFrameDto(
                    r.id(),
                    r.conversationId(),
                    r.deviceId(),
                    r.byteSize(),
                    r.sceneCaption(),
                    r.capturedAt(),
                    "/v1/vision/frames/" + r.id() + "/image");
        }
    }
}
