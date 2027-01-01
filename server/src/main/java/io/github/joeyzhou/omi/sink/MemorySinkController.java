package io.github.joeyzhou.omi.sink;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing pluggable Memory Sink forwarding rules (Obsidian Vault & SSRF-guarded webhooks).
 */
@RestController
@RequestMapping("/v1/memory-sinks")
public class MemorySinkController {

    private final MemorySinkDispatcher dispatcher;
    private final TeamSpaceService teamSpaceService;

    public MemorySinkController(MemorySinkDispatcher dispatcher, TeamSpaceService teamSpaceService) {
        this.dispatcher = dispatcher;
        this.teamSpaceService = teamSpaceService;
    }

    @GetMapping
    public List<SinkDto> list(@RequestParam(name = "space_id", required = false) Long spaceId) {
        AuthUser user = AuthContext.requireUser();
        if (spaceId != null) {
            teamSpaceService.requireRead(user.userId(), spaceId);
        }
        return dispatcher.list(user.userId(), spaceId).stream().map(SinkDto::from).toList();
    }

    @PostMapping
    public SinkDto create(@Valid @RequestBody CreateRequest request) {
        AuthUser user = AuthContext.requireUser();
        if (request.spaceId() != null) {
            teamSpaceService.requireEdit(user.userId(), request.spaceId());
        }
        MemorySink.MemorySinkRecord saved = dispatcher.create(
                user.userId(),
                new MemorySinkDispatcher.CreateSinkRequest(
                        request.spaceId(),
                        request.name(),
                        request.sinkType(),
                        request.endpointUrl(),
                        request.secret(),
                        request.matchDeviceUid(),
                        request.matchTag(),
                        request.minSegments(),
                        request.includeTranscript(),
                        request.maxRetries()));
        return SinkDto.from(saved);
    }

    @PatchMapping("/{id}")
    public SinkDto toggle(@PathVariable long id, @RequestBody ToggleRequest request) {
        AuthUser user = AuthContext.requireUser();
        return SinkDto.from(dispatcher.setEnabled(user.userId(), id, request.enabled()));
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        dispatcher.delete(user.userId(), id);
    }

    @PostMapping("/{id}/test")
    public MemorySink.SinkDeliveryResult test(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        return dispatcher.sendTest(user.userId(), id);
    }

    @PostMapping("/{id}/dispatch/{conversationId}")
    public MemorySink.SinkDeliveryResult dispatch(@PathVariable long id, @PathVariable long conversationId) {
        AuthUser user = AuthContext.requireUser();
        teamSpaceService.findReadableConversation(user.userId(), conversationId)
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Conversation not found"));
        return dispatcher.dispatchConversationToSink(user.userId(), id, conversationId);
    }

    public record CreateRequest(
            Long spaceId,
            @NotBlank String name,
            @NotBlank String sinkType,
            String endpointUrl,
            String secret,
            String matchDeviceUid,
            String matchTag,
            Integer minSegments,
            Boolean includeTranscript,
            Integer maxRetries) {
    }

    public record ToggleRequest(boolean enabled) {
    }

    public record SinkDto(
            long id,
            Long spaceId,
            String name,
            String sinkType,
            String endpointUrl,
            boolean hasSecret,
            String matchDeviceUid,
            String matchTag,
            int minSegments,
            boolean includeTranscript,
            int maxRetries,
            boolean enabled,
            String lastStatus,
            Instant lastAttemptAt,
            String lastError) {

        static SinkDto from(MemorySink.MemorySinkRecord r) {
            return new SinkDto(
                    r.id(),
                    r.spaceId(),
                    r.name(),
                    r.sinkType(),
                    r.endpointUrl(),
                    r.secret() != null && !r.secret().isBlank(),
                    r.matchDeviceUid(),
                    r.matchTag(),
                    r.minSegments(),
                    r.includeTranscript(),
                    r.maxRetries(),
                    r.enabled(),
                    r.lastStatus(),
                    r.lastAttemptAt(),
                    r.lastError());
        }
    }
}
