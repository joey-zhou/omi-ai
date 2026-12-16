package io.github.joeyzhou.omi.digest;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for persisted daily and weekly cross-conversation memory digests.
 */
@Repository
public class MemoryDigestRepository {

    private final JdbcTemplate jdbcTemplate;

    public MemoryDigestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public DigestRecord insert(
            long userId,
            Long spaceId,
            String periodType,
            Instant periodStart,
            Instant periodEnd,
            String title,
            String contentMd,
            int conversationCount,
            int openActionCount) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_memory_digest
                        (user_id, space_id, period_type, period_start, period_end, title, content_md, conversation_count, open_action_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            if (spaceId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, spaceId);
            }
            ps.setString(3, periodType);
            ps.setTimestamp(4, Timestamp.from(periodStart));
            ps.setTimestamp(5, Timestamp.from(periodEnd));
            ps.setString(6, title);
            ps.setString(7, contentMd);
            ps.setInt(8, conversationCount);
            ps.setInt(9, openActionCount);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        return new DigestRecord(id, userId, spaceId, periodType, periodStart, periodEnd, title, contentMd,
                conversationCount, openActionCount, Instant.now());
    }

    public List<DigestRecord> listRecent(long userId, Long spaceId, int limit) {
        if (spaceId != null) {
            return jdbcTemplate.query(
                    """
                    SELECT id, user_id, space_id, period_type, period_start, period_end, title, content_md,
                           conversation_count, open_action_count, created_at
                    FROM omi_memory_digest
                    WHERE space_id = ?
                    ORDER BY id DESC
                    LIMIT ?
                    """,
                    this::mapRow,
                    spaceId,
                    Math.max(1, Math.min(limit, 50)));
        }
        return jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, period_type, period_start, period_end, title, content_md,
                       conversation_count, open_action_count, created_at
                FROM omi_memory_digest
                WHERE user_id = ? AND space_id IS NULL
                ORDER BY id DESC
                LIMIT ?
                """,
                this::mapRow,
                userId,
                Math.max(1, Math.min(limit, 50)));
    }

    private DigestRecord mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        long spVal = rs.getLong("space_id");
        Long spaceId = rs.wasNull() ? null : spVal;
        return new DigestRecord(
                rs.getLong("id"),
                rs.getLong("user_id"),
                spaceId,
                rs.getString("period_type"),
                rs.getTimestamp("period_start").toInstant(),
                rs.getTimestamp("period_end").toInstant(),
                rs.getString("title"),
                rs.getString("content_md"),
                rs.getInt("conversation_count"),
                rs.getInt("open_action_count"),
                rs.getTimestamp("created_at").toInstant());
    }

    public record DigestRecord(
            long id,
            long userId,
            Long spaceId,
            String periodType,
            Instant periodStart,
            Instant periodEnd,
            String title,
            String contentMd,
            int conversationCount,
            int openActionCount,
            Instant createdAt) {
    }
}
