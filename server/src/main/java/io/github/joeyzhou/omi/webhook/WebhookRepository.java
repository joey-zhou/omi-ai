package io.github.joeyzhou.omi.webhook;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for enterprise action-item webhook subscriptions (WeCom, Feishu, DingTalk, Slack, Generic).
 */
@Repository
public class WebhookRepository {

    private final JdbcTemplate jdbcTemplate;

    public WebhookRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public WebhookRecord create(long userId, Long spaceId, String name, String platform, String endpointUrl, String secret) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_webhook_subscription (user_id, space_id, name, platform, endpoint_url, secret, enabled)
                    VALUES (?, ?, ?, ?, ?, ?, TRUE)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            if (spaceId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, spaceId);
            }
            ps.setString(3, name);
            ps.setString(4, platform);
            ps.setString(5, endpointUrl);
            ps.setString(6, secret == null ? "" : secret);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        return new WebhookRecord(id, userId, spaceId, name, platform, endpointUrl, secret == null ? "" : secret, true, Instant.now());
    }

    public List<WebhookRecord> listForUser(long userId, Long spaceId) {
        if (spaceId != null) {
            return jdbcTemplate.query(
                    """
                    SELECT id, user_id, space_id, name, platform, endpoint_url, secret, enabled, created_at
                    FROM omi_webhook_subscription
                    WHERE space_id = ?
                    ORDER BY id DESC
                    """,
                    this::mapRow,
                    spaceId);
        }
        return jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, name, platform, endpoint_url, secret, enabled, created_at
                FROM omi_webhook_subscription
                WHERE user_id = ?
                ORDER BY id DESC
                """,
                this::mapRow,
                userId);
    }

    public List<WebhookRecord> findEnabledTargets(long userId, Long spaceId) {
        if (spaceId != null) {
            return jdbcTemplate.query(
                    """
                    SELECT id, user_id, space_id, name, platform, endpoint_url, secret, enabled, created_at
                    FROM omi_webhook_subscription
                    WHERE enabled = TRUE AND (space_id = ? OR (user_id = ? AND space_id IS NULL))
                    ORDER BY id ASC
                    """,
                    this::mapRow,
                    spaceId,
                    userId);
        }
        return jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, name, platform, endpoint_url, secret, enabled, created_at
                FROM omi_webhook_subscription
                WHERE enabled = TRUE AND user_id = ? AND space_id IS NULL
                ORDER BY id ASC
                """,
                this::mapRow,
                userId);
    }

    public Optional<WebhookRecord> findById(long id) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, space_id, name, platform, endpoint_url, secret, enabled, created_at
                FROM omi_webhook_subscription
                WHERE id = ?
                """,
                this::mapRow,
                id)
                .stream()
                .findFirst();
    }

    public void deleteById(long id) {
        jdbcTemplate.update("DELETE FROM omi_webhook_subscription WHERE id = ?", id);
    }

    private WebhookRecord mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        long spVal = rs.getLong("space_id");
        Long spaceId = rs.wasNull() ? null : spVal;
        return new WebhookRecord(
                rs.getLong("id"),
                rs.getLong("user_id"),
                spaceId,
                rs.getString("name"),
                rs.getString("platform"),
                rs.getString("endpoint_url"),
                rs.getString("secret"),
                rs.getBoolean("enabled"),
                rs.getTimestamp("created_at").toInstant());
    }

    public record WebhookRecord(
            long id,
            long userId,
            Long spaceId,
            String name,
            String platform,
            String endpointUrl,
            String secret,
            boolean enabled,
            Instant createdAt) {
    }
}
