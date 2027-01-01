package io.github.joeyzhou.omi.device;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository storing per-user paired Omi device metadata (local nickname, default language, tags).
 */
@Repository
public class DeviceRepository {

    private final JdbcTemplate jdbcTemplate;

    public DeviceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<DeviceRow> listByUser(long userId) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, device_uid, name, custom_name, hardware_type, codec_id,
                       default_language, tags_json, battery_level, last_seen_at, updated_at
                FROM omi_device
                WHERE user_id = ?
                ORDER BY COALESCE(last_seen_at, updated_at) DESC, device_uid ASC
                """,
                this::mapRow,
                userId);
    }

    public Optional<DeviceRow> findByUserAndUid(long userId, String deviceUid) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, device_uid, name, custom_name, hardware_type, codec_id,
                       default_language, tags_json, battery_level, last_seen_at, updated_at
                FROM omi_device
                WHERE user_id = ? AND device_uid = ?
                """,
                this::mapRow,
                userId,
                deviceUid)
                .stream()
                .findFirst();
    }

    public void upsertMetadata(
            long userId,
            String deviceUid,
            String defaultName,
            String customName,
            String hardwareType,
            int codecId,
            String defaultLanguage,
            String tagsJson,
            Instant lastSeenAt) {
        Timestamp seenTs = lastSeenAt == null ? null : Timestamp.from(lastSeenAt);
        jdbcTemplate.update(
                """
                INSERT INTO omi_device
                    (user_id, device_uid, name, custom_name, hardware_type, codec_id, default_language, tags_json, last_seen_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    name = COALESCE(NULLIF(VALUES(name), ''), name),
                    custom_name = VALUES(custom_name),
                    hardware_type = COALESCE(NULLIF(VALUES(hardware_type), ''), hardware_type),
                    codec_id = VALUES(codec_id),
                    default_language = VALUES(default_language),
                    tags_json = VALUES(tags_json),
                    last_seen_at = COALESCE(VALUES(last_seen_at), last_seen_at)
                """,
                userId,
                deviceUid,
                defaultName,
                customName,
                hardwareType,
                codecId,
                defaultLanguage,
                tagsJson,
                seenTs);
    }

    public void deleteByUserAndUid(long userId, String deviceUid) {
        jdbcTemplate.update("DELETE FROM omi_device WHERE user_id = ? AND device_uid = ?", userId, deviceUid);
    }

    private DeviceRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        int batteryVal = rs.getInt("battery_level");
        Integer battery = rs.wasNull() ? null : batteryVal;
        Timestamp seen = rs.getTimestamp("last_seen_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new DeviceRow(
                rs.getLong("id"),
                rs.getLong("user_id"),
                rs.getString("device_uid"),
                rs.getString("name"),
                rs.getString("custom_name"),
                rs.getString("hardware_type"),
                rs.getInt("codec_id"),
                rs.getString("default_language"),
                rs.getString("tags_json"),
                battery,
                seen == null ? null : seen.toInstant(),
                updated == null ? null : updated.toInstant());
    }

    public record DeviceRow(
            long id,
            long userId,
            String deviceUid,
            String name,
            String customName,
            String hardwareType,
            int codecId,
            String defaultLanguage,
            String tagsJson,
            Integer batteryLevel,
            Instant lastSeenAt,
            Instant updatedAt) {
    }
}
