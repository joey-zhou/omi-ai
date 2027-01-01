package io.github.joeyzhou.omi.sink;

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
 * JDBC repository storing pluggable Memory Sink forwarding rules and last delivery status.
 */
@Repository
public class MemorySinkRepository {

    private final JdbcTemplate jdbcTemplate;

    public MemorySinkRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public MemorySink.MemorySinkRecord create(
            long userId,
            Long spaceId,
            String name,
            String sinkType,
            String endpointUrl,
            String secret,
            String matchDeviceUid,
            String matchTag,
            int minSegments,
            boolean includeTranscript,
            int maxRetries) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_memory_sink
                        (user_id, space_id, name, sink_type, endpoint_url, secret,
                         match_device_uid, match_tag, min_segments, include_transcript, max_retries, enabled)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            if (spaceId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, spaceId);
            }
            ps.setString(3, name);
            ps.setString(4, sinkType);
            ps.setString(5, endpointUrl);
            ps.setString(6, secret == null ? "" : secret);
            ps.setString(7, emptyToNull(matchDeviceUid));
            ps.setString(8, emptyToNull(matchTag));
            ps.setInt(9, Math.max(0, minSegments));
            ps.setBoolean(10, includeTranscript);
            ps.setInt(11, Math.max(1, Math.min(maxRetries, 5)));
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        return new MemorySink.MemorySinkRecord(
                id,
                userId,
                spaceId,
                name,
                sinkType,
                endpointUrl,
                secret == null ? "" : secret,
                emptyToNull(matchDeviceUid),
                emptyToNull(matchTag),
                Math.max(0, minSegments),
                includeTranscript,
                Math.max(1, Math.min(maxRetries, 5)),
                true,
                null,
                null,
                null,
                Instant.now());
    }

    public List<MemorySink.MemorySinkRecord> listForScope(long userId, Long spaceId) {
        if (spaceId != null) {
            return jdbcTemplate.query(
                    """
                    SELECT * FROM omi_memory_sink
                    WHERE space_id = ?
                    ORDER BY id DESC
                    """,
                    this::mapRow,
                    spaceId);
        }
        return jdbcTemplate.query(
                """
                SELECT * FROM omi_memory_sink
                WHERE user_id = ?
                ORDER BY id DESC
                """,
                this::mapRow,
                userId);
    }

    public List<MemorySink.MemorySinkRecord> findEnabledForDispatch(long userId, Long spaceId) {
        if (spaceId != null) {
            return jdbcTemplate.query(
                    """
                    SELECT * FROM omi_memory_sink
                    WHERE enabled = TRUE AND (space_id = ? OR (user_id = ? AND space_id IS NULL))
                    ORDER BY id ASC
                    """,
                    this::mapRow,
                    spaceId,
                    userId);
        }
        return jdbcTemplate.query(
                """
                SELECT * FROM omi_memory_sink
                WHERE enabled = TRUE AND user_id = ? AND space_id IS NULL
                ORDER BY id ASC
                """,
                this::mapRow,
                userId);
    }

    public Optional<MemorySink.MemorySinkRecord> findById(long id) {
        return jdbcTemplate.query("SELECT * FROM omi_memory_sink WHERE id = ?", this::mapRow, id)
                .stream()
                .findFirst();
    }

    public void updateEnabled(long id, boolean enabled) {
        jdbcTemplate.update("UPDATE omi_memory_sink SET enabled = ? WHERE id = ?", enabled, id);
    }

    public void recordDeliveryStatus(long id, String status, String lastError) {
        String truncatedError = lastError == null ? null : (lastError.length() > 500 ? lastError.substring(0, 500) : lastError);
        jdbcTemplate.update(
                "UPDATE omi_memory_sink SET last_status = ?, last_attempt_at = ?, last_error = ? WHERE id = ?",
                status,
                Timestamp.from(Instant.now()),
                truncatedError,
                id);
    }

    public void deleteById(long id) {
        jdbcTemplate.update("DELETE FROM omi_memory_sink WHERE id = ?", id);
    }

    private MemorySink.MemorySinkRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long spVal = rs.getLong("space_id");
        Long spaceId = rs.wasNull() ? null : spVal;
        Timestamp lastAttempt = rs.getTimestamp("last_attempt_at");
        Timestamp created = rs.getTimestamp("created_at");
        return new MemorySink.MemorySinkRecord(
                rs.getLong("id"),
                rs.getLong("user_id"),
                spaceId,
                rs.getString("name"),
                rs.getString("sink_type"),
                rs.getString("endpoint_url"),
                rs.getString("secret"),
                rs.getString("match_device_uid"),
                rs.getString("match_tag"),
                rs.getInt("min_segments"),
                rs.getBoolean("include_transcript"),
                rs.getInt("max_retries"),
                rs.getBoolean("enabled"),
                rs.getString("last_status"),
                lastAttempt == null ? null : lastAttempt.toInstant(),
                rs.getString("last_error"),
                created == null ? null : created.toInstant());
    }

    private static String emptyToNull(String raw) {
        return (raw == null || raw.isBlank()) ? null : raw.trim();
    }
}
