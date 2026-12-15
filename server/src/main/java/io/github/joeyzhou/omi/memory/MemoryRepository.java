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
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_conversation
                        (user_id, device_id, source, language, title, status, started_at)
                    VALUES (?, ?, ?, ?, '', ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, deviceId);
            ps.setString(3, source == null ? "omi_ble" : source);
            ps.setString(4, language == null ? "zh" : language);
            ps.setString(5, status);
            ps.setTimestamp(6, Timestamp.from(startedAt == null ? Instant.now() : startedAt));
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
                            (conversation_id, user_id, seq_no, speaker_id, speaker_label, is_user, text, start_ms, end_ms, embedding_json)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
                ps.setString(10, draft.embeddingJson());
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
                    draft.endMs()));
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
        StringBuilder sql = new StringBuilder(
                """
                SELECT id, user_id, device_id, source, language, title, summary, status,
                       audio_path, duration_ms, started_at, ended_at
                FROM omi_conversation
                WHERE user_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(userId);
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
                SELECT id, user_id, device_id, source, language, title, summary, status,
                       audio_path, duration_ms, started_at, ended_at
                FROM omi_conversation
                WHERE id = ? AND user_id = ?
                """,
                this::mapConversation,
                conversationId,
                userId)
                .stream()
                .findFirst();
        if (header.isEmpty()) {
            return Optional.empty();
        }
        List<MemoryModels.TranscriptSegment> segments = jdbcTemplate.query(
                """
                SELECT id, conversation_id, seq_no, speaker_id, speaker_label, is_user, text, start_ms, end_ms
                FROM omi_transcript_segment
                WHERE conversation_id = ? AND user_id = ?
                ORDER BY seq_no ASC, id ASC
                """,
                this::mapSegment,
                conversationId,
                userId);
        List<MemoryModels.ActionItem> actionItems = jdbcTemplate.query(
                """
                SELECT id, conversation_id, description, completed, due_at
                FROM omi_action_item
                WHERE conversation_id = ? AND user_id = ?
                ORDER BY id ASC
                """,
                this::mapActionItem,
                conversationId,
                userId);
        return Optional.of(new MemoryModels.ConversationDetail(header.get(), segments, actionItems));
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
        return new MemoryModels.ConversationSummary(
                rs.getLong("id"),
                rs.getLong("user_id"),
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
        return new MemoryModels.TranscriptSegment(
                rs.getLong("id"),
                rs.getLong("conversation_id"),
                rs.getInt("seq_no"),
                speakerId,
                rs.getString("speaker_label"),
                rs.getBoolean("is_user"),
                rs.getString("text"),
                rs.getLong("start_ms"),
                rs.getLong("end_ms"));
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
