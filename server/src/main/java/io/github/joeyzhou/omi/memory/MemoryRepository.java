package io.github.joeyzhou.omi.memory;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository managing conversations, transcript segments, and action items with strict {@code user_id} scoping.
 */
@Repository
public class MemoryRepository {

    private final JdbcTemplate jdbcTemplate;

    public MemoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long createConversation(
            long userId,
            String deviceId,
            String source,
            String language,
            String status,
            Instant startedAt) {
        return createConversation(userId, null, deviceId, source, language, status, startedAt);
    }

    public long createConversation(
            long userId,
            Long spaceId,
            String deviceId,
            String source,
            String language,
            String status,
            Instant startedAt) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_conversation
                        (user_id, space_id, device_id, source, language, title, status, started_at)
                    VALUES (?, ?, ?, ?, ?, '', ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            if (spaceId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, spaceId);
            }
            ps.setString(3, deviceId);
            ps.setString(4, source == null ? "omi_ble" : source);
            ps.setString(5, language == null ? "zh" : language);
            ps.setString(6, status);
            ps.setTimestamp(7, Timestamp.from(startedAt == null ? Instant.now() : startedAt));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("Failed to obtain generated conversation id");
        }
        return key.longValue();
    }

    public void updateConversationFinalized(
            long conversationId,
            String title,
            String summary,
            String status,
            String audioPath,
            long durationMs,
            Instant endedAt) {
        jdbcTemplate.update(
                """
                UPDATE omi_conversation
                SET title = ?, summary = ?, status = ?, audio_path = ?, duration_ms = ?, ended_at = ?
                WHERE id = ?
                """,
                title,
                summary,
                status,
                audioPath,
                durationMs,
                Timestamp.from(endedAt == null ? Instant.now() : endedAt),
                conversationId);
    }

    public void updateConversationAudioPath(long conversationId, String audioPath) {
        jdbcTemplate.update(
                "UPDATE omi_conversation SET audio_path = ? WHERE id = ?",
                audioPath,
                conversationId);
    }

    public void updateConversationTiming(long conversationId, long durationMs, Instant endedAt) {
        jdbcTemplate.update(
                "UPDATE omi_conversation SET duration_ms = ?, ended_at = ? WHERE id = ?",
                Math.max(0L, durationMs),
                Timestamp.from(endedAt == null ? Instant.now() : endedAt),
                conversationId);
    }

    public List<MemoryModels.TranscriptSegment> insertSegments(
            long conversationId,
            long userId,
            List<MemoryModels.DraftSegment> drafts) {
        List<MemoryModels.TranscriptSegment> persisted = new ArrayList<>(drafts.size());
        for (MemoryModels.DraftSegment draft : drafts) {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(connection -> {
                PreparedStatement ps = connection.prepareStatement(
                        """
                        INSERT INTO omi_transcript_segment
                            (conversation_id, user_id, seq_no, speaker_id, speaker_label, is_user, text, start_ms, end_ms, doa_angle_deg, embedding_json)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, conversationId);
                ps.setLong(2, userId);
                ps.setInt(3, draft.seqNo());
                if (draft.speakerId() == null) {
                    ps.setNull(4, Types.BIGINT);
                } else {
                    ps.setLong(4, draft.speakerId());
                }
                ps.setString(5, draft.speakerLabel());
                ps.setBoolean(6, draft.isUser());
                ps.setString(7, draft.text());
                ps.setLong(8, draft.startMs());
                ps.setLong(9, draft.endMs());
                if (draft.doaAngleDeg() == null) {
                    ps.setNull(10, Types.INTEGER);
                } else {
                    ps.setInt(10, draft.doaAngleDeg());
                }
                ps.setString(11, draft.embeddingJson());
                return ps;
            }, keyHolder);
            long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
            persisted.add(new MemoryModels.TranscriptSegment(
                    id,
                    conversationId,
                    draft.seqNo(),
                    draft.speakerId(),
                    draft.speakerLabel(),
                    draft.isUser(),
                    draft.text(),
                    draft.startMs(),
                    draft.endMs(),
                    draft.doaAngleDeg()));
        }
        return persisted;
    }

    public void insertActionItems(long conversationId, long userId, List<String> descriptions) {
        for (String description : descriptions) {
            if (description == null || description.isBlank()) {
                continue;
            }
            jdbcTemplate.update(
                    "INSERT INTO omi_action_item (conversation_id, user_id, description) VALUES (?, ?, ?)",
                    conversationId,
                    userId,
                    description.trim());
        }
    }

    public List<MemoryModels.ConversationSummary> listConversations(long userId, int limit, int offset) {
        return listConversationsFiltered(userId, null, null, null, limit, offset);
    }

    public List<MemoryModels.ConversationSummary> listConversationsFiltered(
            long userId,
            String dateIso,
            String deviceId,
            String keyword,
            int limit,
            int offset) {
        return listConversationsFiltered(userId, null, dateIso, deviceId, keyword, limit, offset);
    }

    public List<MemoryModels.ConversationSummary> listConversationsFiltered(
            long userId,
            Long spaceId,
            String dateIso,
            String deviceId,
            String keyword,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder(
                """
                SELECT id, user_id, space_id, device_id, source, language, title, summary, status,
                       audio_path, duration_ms, started_at, ended_at
                FROM omi_conversation
                WHERE
                """);
        List<Object> params = new ArrayList<>();
        if (spaceId != null) {
            sql.append(" space_id = ?");
            params.add(spaceId);
        } else {
            sql.append(" user_id = ?");
            params.add(userId);
        }
        if (dateIso != null && !dateIso.isBlank()) {
            sql.append(" AND DATE(started_at) = ?");
            params.add(dateIso.trim());
        }
        if (deviceId != null && !deviceId.isBlank()) {
            sql.append(" AND device_id = ?");
            params.add(deviceId.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (title LIKE ? OR summary LIKE ?)");
            String pattern = "%" + keyword.trim() + "%";
            params.add(pattern);
            params.add(pattern);
        }
        sql.append(" ORDER BY started_at DESC, id DESC LIMIT ? OFFSET ?");
        params.add(Math.max(1, Math.min(limit, 100)));
        params.add(Math.max(0, offset));
        return jdbcTemplate.query(sql.toString(), this::mapConversation, params.toArray());
    }

    public List<String> listDistinctDevices(long userId, Long spaceId) {
        if (spaceId != null) {
            return jdbcTemplate.queryForList(
                    """
                    SELECT DISTINCT device_id
                    FROM omi_conversation
                    WHERE space_id = ? AND device_id IS NOT NULL AND device_id <> ''
                    ORDER BY device_id ASC
                    """,
                    String.class,
                    spaceId);
        }
        return listDistinctDevices(userId);
    }

    public List<String> listDistinctDevices(long userId) {
        return jdbcTemplate.queryForList(
                """
                SELECT DISTINCT device_id
                FROM omi_conversation
                WHERE user_id = ? AND device_id IS NOT NULL AND device_id <> ''
                ORDER BY device_id ASC
                """,
                String.class,
                userId);
    }

    public void updateConversationSpace(long conversationId, Long spaceId) {
        jdbcTemplate.update("UPDATE omi_conversation SET space_id = ? WHERE id = ?", spaceId, conversationId);
    }

    public void updateConversationTitleAndSummary(long conversationId, String title, String summary) {
        jdbcTemplate.update(
                "UPDATE omi_conversation SET title = ?, summary = ? WHERE id = ?",
                title,
                summary,
                conversationId);
    }

    public Optional<MemoryModels.ActionItem> updateActionItemCompletedById(long actionItemId, boolean completed) {
        int updated = jdbcTemplate.update(
                "UPDATE omi_action_item SET completed = ? WHERE id = ?",
                completed,
                actionItemId);
        if (updated == 0) {
            return Optional.empty();
        }
        return jdbcTemplate.query(
                "SELECT id, conversation_id, description, completed, due_at FROM omi_action_item WHERE id = ?",
                this::mapActionItem,
                actionItemId)
                .stream()
                .findFirst();
    }

    public Optional<MemoryModels.ActionItem> findActionItemById(long actionItemId) {
        return jdbcTemplate.query(
                "SELECT id, conversation_id, description, completed, due_at FROM omi_action_item WHERE id = ?",
                this::mapActionItem,
                actionItemId)
                .stream()
                .findFirst();
    }

    public void replaceActionItems(long conversationId, long userId, List<ActionItemSyncInput> items) {
        jdbcTemplate.update("DELETE FROM omi_action_item WHERE conversation_id = ?", conversationId);
        for (ActionItemSyncInput item : items) {
            if (item.description() == null || item.description().isBlank()) {
                continue;
            }
            jdbcTemplate.update(
                    "INSERT INTO omi_action_item (conversation_id, user_id, description, completed) VALUES (?, ?, ?, ?)",
                    conversationId,
                    userId,
                    item.description().trim(),
                    item.completed());
        }
    }

    public Optional<MemoryModels.ActionItem> updateActionItemCompleted(long userId, long actionItemId, boolean completed) {
        int updated = jdbcTemplate.update(
                "UPDATE omi_action_item SET completed = ? WHERE id = ? AND user_id = ?",
                completed,
                actionItemId,
                userId);
        if (updated == 0) {
            return Optional.empty();
        }
        return jdbcTemplate.query(
                "SELECT id, conversation_id, description, completed, due_at FROM omi_action_item WHERE id = ? AND user_id = ?",
                this::mapActionItem,
                actionItemId,
                userId)
                .stream()
                .findFirst();
    }

    public Optional<MemoryModels.ConversationDetail> findConversationDetail(long userId, long conversationId) {
        Optional<MemoryModels.ConversationSummary> header = jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, device_id, source, language, title, summary, status,
                       audio_path, duration_ms, started_at, ended_at
                FROM omi_conversation
                WHERE id = ? AND user_id = ?
                """,
                this::mapConversation,
                conversationId,
                userId)
                .stream()
                .findFirst();
        return header.map(this::loadConversationChildren);
    }

    /**
     * Loads a conversation by ID without user_id filter; callers MUST enforce owner or team-space RBAC first.
     */
    public Optional<MemoryModels.ConversationDetail> findConversationDetailById(long conversationId) {
        Optional<MemoryModels.ConversationSummary> header = jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, device_id, source, language, title, summary, status,
                       audio_path, duration_ms, started_at, ended_at
                FROM omi_conversation
                WHERE id = ?
                """,
                this::mapConversation,
                conversationId)
                .stream()
                .findFirst();
        return header.map(this::loadConversationChildren);
    }

    private MemoryModels.ConversationDetail loadConversationChildren(MemoryModels.ConversationSummary header) {
        List<MemoryModels.TranscriptSegment> segments = jdbcTemplate.query(
                """
                SELECT id, conversation_id, seq_no, speaker_id, speaker_label, is_user, text, start_ms, end_ms, doa_angle_deg
                FROM omi_transcript_segment
                WHERE conversation_id = ?
                ORDER BY seq_no ASC, id ASC
                """,
                this::mapSegment,
                header.id());
        List<MemoryModels.ActionItem> actionItems = jdbcTemplate.query(
                """
                SELECT id, conversation_id, description, completed, due_at
                FROM omi_action_item
                WHERE conversation_id = ?
                ORDER BY id ASC
                """,
                this::mapActionItem,
                header.id());
        return new MemoryModels.ConversationDetail(header, segments, actionItems);
    }

    public List<MemoryModels.ConversationSummary> listConversationsInRange(
            long userId,
            Long spaceId,
            Instant from,
            Instant to) {
        if (spaceId != null) {
            return jdbcTemplate.query(
                    """
                    SELECT id, user_id, space_id, device_id, source, language, title, summary, status,
                           audio_path, duration_ms, started_at, ended_at
                    FROM omi_conversation
                    WHERE space_id = ? AND started_at >= ? AND started_at <= ?
                    ORDER BY started_at DESC, id DESC
                    LIMIT 100
                    """,
                    this::mapConversation,
                    spaceId,
                    Timestamp.from(from),
                    Timestamp.from(to));
        }
        return jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, device_id, source, language, title, summary, status,
                       audio_path, duration_ms, started_at, ended_at
                FROM omi_conversation
                WHERE user_id = ? AND started_at >= ? AND started_at <= ?
                ORDER BY started_at DESC, id DESC
                LIMIT 100
                """,
                this::mapConversation,
                userId,
                Timestamp.from(from),
                Timestamp.from(to));
    }

    public List<MemoryModels.ActionItem> listActionItemsForScope(
            long userId,
            Long spaceId,
            boolean onlyOpen,
            int limit) {
        StringBuilder sql = new StringBuilder(
                """
                SELECT a.id, a.conversation_id, a.description, a.completed, a.due_at
                FROM omi_action_item a
                JOIN omi_conversation c ON c.id = a.conversation_id
                WHERE
                """);
        List<Object> params = new ArrayList<>();
        if (spaceId != null) {
            sql.append(" c.space_id = ?");
            params.add(spaceId);
        } else {
            sql.append(" c.user_id = ?");
            params.add(userId);
        }
        if (onlyOpen) {
            sql.append(" AND a.completed = FALSE");
        }
        sql.append(" ORDER BY a.id DESC LIMIT ?");
        params.add(Math.max(1, Math.min(limit, 100)));
        return jdbcTemplate.query(sql.toString(), this::mapActionItem, params.toArray());
    }

    public List<MemoryModels.MemoryMatch> listRecentSegmentsAsMemories(long userId, int limit) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, speaker_label, text, created_at
                FROM omi_transcript_segment
                WHERE user_id = ?
                ORDER BY id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new MemoryModels.MemoryMatch(
                        "seg-" + rs.getLong("id"),
                        rs.getLong("conversation_id"),
                        rs.getString("speaker_label"),
                        rs.getString("text"),
                        1.0,
                        rs.getTimestamp("created_at").toInstant().getEpochSecond()),
                userId,
                Math.max(1, Math.min(limit, 50)));
    }

    private MemoryModels.ConversationSummary mapConversation(ResultSet rs, int rowNum) throws SQLException {
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp ended = rs.getTimestamp("ended_at");
        long spaceVal = rs.getLong("space_id");
        Long spaceId = rs.wasNull() ? null : spaceVal;
        return new MemoryModels.ConversationSummary(
                rs.getLong("id"),
                rs.getLong("user_id"),
                spaceId,
                rs.getString("device_id"),
                rs.getString("source"),
                rs.getString("language"),
                rs.getString("title"),
                rs.getString("summary"),
                rs.getString("status"),
                rs.getString("audio_path"),
                rs.getLong("duration_ms"),
                started == null ? null : started.toInstant(),
                ended == null ? null : ended.toInstant());
    }

    private MemoryModels.TranscriptSegment mapSegment(ResultSet rs, int rowNum) throws SQLException {
        long speakerIdVal = rs.getLong("speaker_id");
        Long speakerId = rs.wasNull() ? null : speakerIdVal;
        int doaVal = rs.getInt("doa_angle_deg");
        Integer doaAngle = rs.wasNull() ? null : doaVal;
        return new MemoryModels.TranscriptSegment(
                rs.getLong("id"),
                rs.getLong("conversation_id"),
                rs.getInt("seq_no"),
                speakerId,
                rs.getString("speaker_label"),
                rs.getBoolean("is_user"),
                rs.getString("text"),
                rs.getLong("start_ms"),
                rs.getLong("end_ms"),
                doaAngle);
    }

    public record ActionItemSyncInput(String description, boolean completed) {
    }

    private MemoryModels.ActionItem mapActionItem(ResultSet rs, int rowNum) throws SQLException {
        Timestamp due = rs.getTimestamp("due_at");
        return new MemoryModels.ActionItem(
                rs.getLong("id"),
                rs.getLong("conversation_id"),
                rs.getString("description"),
                rs.getBoolean("completed"),
                due == null ? null : due.toInstant());
    }
}
