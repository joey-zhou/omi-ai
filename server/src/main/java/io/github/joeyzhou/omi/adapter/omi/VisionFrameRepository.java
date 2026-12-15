package io.github.joeyzhou.omi.adapter.omi;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for Omi Glass JPEG snapshots ({@code omi_vision_frame}).
 */
@Repository
public class VisionFrameRepository {

    private final JdbcTemplate jdbcTemplate;

    public VisionFrameRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public VisionFrameRecord insert(
            Long conversationId,
            long userId,
            String deviceId,
            String storagePath,
            int byteSize,
            String sceneCaption,
            Instant capturedAt) {
        Instant captured = capturedAt == null ? Instant.now() : capturedAt;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_vision_frame
                        (conversation_id, user_id, device_id, storage_path, byte_size, scene_caption, captured_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            if (conversationId == null) {
                ps.setNull(1, Types.BIGINT);
            } else {
                ps.setLong(1, conversationId);
            }
            ps.setLong(2, userId);
            ps.setString(3, deviceId);
            ps.setString(4, storagePath);
            ps.setInt(5, byteSize);
            ps.setString(6, sceneCaption);
            ps.setTimestamp(7, Timestamp.from(captured));
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        return new VisionFrameRecord(id, conversationId, userId, deviceId, storagePath, byteSize, sceneCaption, captured);
    }

    public List<VisionFrameRecord> listByConversation(long userId, long conversationId) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, user_id, device_id, storage_path, byte_size, scene_caption, captured_at
                FROM omi_vision_frame
                WHERE user_id = ? AND conversation_id = ?
                ORDER BY captured_at ASC, id ASC
                """,
                this::mapRow,
                userId,
                conversationId);
    }

    public List<VisionFrameRecord> listRecentByUser(long userId, int limit) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, user_id, device_id, storage_path, byte_size, scene_caption, captured_at
                FROM omi_vision_frame
                WHERE user_id = ?
                ORDER BY captured_at DESC, id DESC
                LIMIT ?
                """,
                this::mapRow,
                userId,
                Math.max(1, Math.min(limit, 50)));
    }

    public Optional<VisionFrameRecord> findByIdForUser(long userId, long frameId) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, user_id, device_id, storage_path, byte_size, scene_caption, captured_at
                FROM omi_vision_frame
                WHERE id = ? AND user_id = ?
                """,
                this::mapRow,
                frameId,
                userId)
                .stream()
                .findFirst();
    }

    private VisionFrameRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long convVal = rs.getLong("conversation_id");
        Long convId = rs.wasNull() ? null : convVal;
        Timestamp ts = rs.getTimestamp("captured_at");
        return new VisionFrameRecord(
                rs.getLong("id"),
                convId,
                rs.getLong("user_id"),
                rs.getString("device_id"),
                rs.getString("storage_path"),
                rs.getInt("byte_size"),
                rs.getString("scene_caption"),
                ts == null ? Instant.now() : ts.toInstant());
    }

    public record VisionFrameRecord(
            long id,
            Long conversationId,
            long userId,
            String deviceId,
            String storagePath,
            int byteSize,
            String sceneCaption,
            Instant capturedAt) {
    }
}
