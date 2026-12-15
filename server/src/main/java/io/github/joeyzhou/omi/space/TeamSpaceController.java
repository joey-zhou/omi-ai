package io.github.joeyzhou.omi.space;

import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for shared team knowledge spaces and member permissions.
 */
@RestController
@RequestMapping("/v1")
public class TeamSpaceController {

    private final TeamSpaceService teamSpaceService;

    public TeamSpaceController(TeamSpaceService teamSpaceService) {
        this.teamSpaceService = teamSpaceService;
    }

    @GetMapping("/spaces")
    public List<TeamSpaceRepository.SpaceRecord> listSpaces() {
        AuthUser user = AuthContext.requireUser();
        return teamSpaceService.listMySpaces(user.userId());
    }

    @PostMapping("/spaces")
    public TeamSpaceRepository.SpaceRecord createSpace(@Valid @RequestBody CreateSpaceRequest request) {
        AuthUser user = AuthContext.requireUser();
        return teamSpaceService.createSpace(user.userId(), request.name(), request.description());
    }

    @GetMapping("/spaces/{spaceId}/members")
    public List<TeamSpaceRepository.SpaceMemberRecord> listMembers(@PathVariable long spaceId) {
        AuthUser user = AuthContext.requireUser();
        return teamSpaceService.listMembers(user.userId(), spaceId);
    }

    @PostMapping("/spaces/{spaceId}/members")
    public List<TeamSpaceRepository.SpaceMemberRecord> upsertMember(
            @PathVariable long spaceId,
            @Valid @RequestBody UpsertMemberRequest request) {
        AuthUser user = AuthContext.requireUser();
        return teamSpaceService.addOrUpdateMember(user.userId(), spaceId, request.username(), request.role());
    }

    @DeleteMapping("/spaces/{spaceId}/members/{memberUserId}")
    public void removeMember(@PathVariable long spaceId, @PathVariable long memberUserId) {
        AuthUser user = AuthContext.requireUser();
        teamSpaceService.removeMember(user.userId(), spaceId, memberUserId);
    }

    @PatchMapping("/conversations/{id}/space")
    public MemoryModels.ConversationSummary assignConversationSpace(
            @PathVariable long id,
            @RequestBody AssignSpaceRequest request) {
        AuthUser user = AuthContext.requireUser();
        return teamSpaceService.assignConversationSpace(user.userId(), id, request.spaceId());
    }

    public record CreateSpaceRequest(@NotBlank String name, String description) {
    }

    public record UpsertMemberRequest(@NotBlank String username, String role) {
    }

    public record AssignSpaceRequest(Long spaceId) {
    }
}
