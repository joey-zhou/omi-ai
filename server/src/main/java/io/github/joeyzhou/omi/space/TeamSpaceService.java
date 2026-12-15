package io.github.joeyzhou.omi.space;

import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import io.github.joeyzhou.omi.security.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Shared team knowledge space RBAC coordinator enforcing {@code OWNER} / {@code EDITOR} / {@code VIEWER}
 * boundaries across MySQL conversations and Qdrant vector payloads.
 */
@Service
public class TeamSpaceService {

    private static final Logger log = LoggerFactory.getLogger(TeamSpaceService.class);
    private static final Set<String> VALID_ROLES = Set.of("OWNER", "EDITOR", "VIEWER");

    private final TeamSpaceRepository spaceRepository;
    private final UserRepository userRepository;
    private final MemoryRepository memoryRepository;
    private final QdrantVectorClient qdrantClient;

    public TeamSpaceService(
            TeamSpaceRepository spaceRepository,
            UserRepository userRepository,
            MemoryRepository memoryRepository,
            QdrantVectorClient qdrantClient) {
        this.spaceRepository = spaceRepository;
        this.userRepository = userRepository;
        this.memoryRepository = memoryRepository;
        this.qdrantClient = qdrantClient;
    }

    public List<TeamSpaceRepository.SpaceRecord> listMySpaces(long userId) {
        return spaceRepository.listSpacesForUser(userId);
    }

    public TeamSpaceRepository.SpaceRecord createSpace(long userId, String rawName, String description) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Space name must not be blank");
        }
        return spaceRepository.createSpace(userId, name, description);
    }

    public List<TeamSpaceRepository.SpaceMemberRecord> listMembers(long requesterId, long spaceId) {
        requireRead(requesterId, spaceId);
        return spaceRepository.listMembers(spaceId);
    }

    public List<TeamSpaceRepository.SpaceMemberRecord> addOrUpdateMember(
            long requesterId,
            long spaceId,
            String username,
            String rawRole) {
        requireOwner(requesterId, spaceId);
        String role = rawRole == null ? "VIEWER" : rawRole.trim().toUpperCase(Locale.ROOT);
        if (!VALID_ROLES.contains(role)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role must be OWNER, EDITOR, or VIEWER");
        }
        UserRepository.UserRecord target = userRepository.findByUsername(username == null ? "" : username.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + username));
        spaceRepository.upsertMember(spaceId, target.id(), role);
        return spaceRepository.listMembers(spaceId);
    }

    public void removeMember(long requesterId, long spaceId, long targetUserId) {
        requireOwner(requesterId, spaceId);
        if (requesterId == targetUserId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Space owner cannot remove themselves");
        }
        spaceRepository.removeMember(spaceId, targetUserId);
    }

    public void requireRead(long userId, long spaceId) {
        if (spaceRepository.findRole(spaceId, userId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No read permission for space " + spaceId);
        }
    }

    public void requireEdit(long userId, long spaceId) {
        String role = spaceRepository.findRole(spaceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "No access to space " + spaceId));
        if (!"OWNER".equals(role) && !"EDITOR".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Editor or Owner role required for space " + spaceId);
        }
    }

    public void requireOwner(long userId, long spaceId) {
        String role = spaceRepository.findRole(spaceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "No access to space " + spaceId));
        if (!"OWNER".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner role required for space " + spaceId);
        }
    }

    /**
     * Resolves a conversation visible to {@code userId} either by ownership or shared space membership.
     */
    public Optional<MemoryModels.ConversationDetail> findReadableConversation(long userId, long conversationId) {
        Optional<MemoryModels.ConversationDetail> detailOpt = memoryRepository.findConversationDetailById(conversationId);
        if (detailOpt.isEmpty()) {
            return Optional.empty();
        }
        MemoryModels.ConversationSummary conv = detailOpt.get().conversation();
        if (conv.userId() == userId) {
            return detailOpt;
        }
        if (conv.spaceId() != null && spaceRepository.findRole(conv.spaceId(), userId).isPresent()) {
            return detailOpt;
        }
        return Optional.empty();
    }

    public MemoryModels.ConversationDetail requireEditableConversation(long userId, long conversationId) {
        MemoryModels.ConversationDetail detail = memoryRepository.findConversationDetailById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
        MemoryModels.ConversationSummary conv = detail.conversation();
        if (conv.userId() == userId) {
            return detail;
        }
        if (conv.spaceId() != null) {
            requireEdit(userId, conv.spaceId());
            return detail;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No write permission for conversation");
    }

    /**
     * Assigns or unassigns a conversation to a shared space and syncs {@code spaceId} to Qdrant payloads.
     */
    public MemoryModels.ConversationSummary assignConversationSpace(long userId, long conversationId, Long targetSpaceId) {
        MemoryModels.ConversationDetail detail = requireEditableConversation(userId, conversationId);
        if (targetSpaceId != null) {
            requireEdit(userId, targetSpaceId);
        }
        memoryRepository.updateConversationSpace(conversationId, targetSpaceId);
        syncSpaceIdToQdrant(detail, targetSpaceId);
        return memoryRepository.findConversationDetailById(conversationId)
                .map(MemoryModels.ConversationDetail::conversation)
                .orElse(detail.conversation());
    }

    private void syncSpaceIdToQdrant(MemoryModels.ConversationDetail detail, Long spaceId) {
        long ownerId = detail.conversation().userId();
        long convId = detail.conversation().id();
        List<String> pointIds = new ArrayList<>();
        pointIds.add(QdrantVectorClient.deterministicPointId(ownerId, convId, "summary"));
        for (MemoryModels.TranscriptSegment seg : detail.segments()) {
            pointIds.add(QdrantVectorClient.deterministicPointId(ownerId, convId, "seg-" + seg.seqNo()));
        }
        try {
            qdrantClient.updatePayload(pointIds, Map.of("spaceId", spaceId == null ? 0L : spaceId));
        } catch (RuntimeException ex) {
            log.warn("Failed to sync spaceId={} to Qdrant for conversation {}", spaceId, convId, ex);
        }
    }
}
