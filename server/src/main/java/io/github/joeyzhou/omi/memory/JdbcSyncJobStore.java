package io.github.joeyzhou.omi.memory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * MySQL-backed {@link SyncJobStore} enforcing {@code UNIQUE(device_id, sequence_id)} idempotency.
 */
@Repository
public class JdbcSyncJobStore implements SyncJobStore {

    private final JdbcTemplate jdbcTemplate;

    public JdbcSyncJobStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public SyncJobRecord upsertUploaded(
            long userId,
            String deviceId,
            String sequenceId,
            int codecId,
            int sampleRate,
            String language,
            String audioPath) {
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO omi_sync_job
                        (user_id, device_id, sequence_id, codec_id, sample_rate, language, audio_path, status, attempt_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'UPLOADED', 0)
                    """,
                    userId,
                    deviceId,
                    sequenceId,
                    codecId,
                    sampleRate,
                    language,
                    audioPath);
        } catch (DuplicateKeyException ignored) {
            // Concurrent duplicate upload returns the existing job keyed by (device_id, sequence_id).
        }
        return findByDeviceAndSequence(deviceId, sequenceId)
                .orElseThrow(() -> new IllegalStateException("Sync job missing immediately after upsert"));
    }

    @Override
    public Optional<SyncJobRecord> findById(long jobId) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, device_id, sequence_id, codec_id, sample_rate, language, audio_path,
                       status, attempt_count, conversation_id, lease_until, last_error
                FROM omi_sync_job
                WHERE id = ?
                """,
                this::mapRow,
                jobId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<SyncJobRecord> findByIdForUser(long jobId, long userId) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, device_id, sequence_id, codec_id, sample_rate, language, audio_path,
                       status, attempt_count, conversation_id, lease_until, last_error
                FROM omi_sync_job
                WHERE id = ? AND user_id = ?
                """,
                this::mapRow,
                jobId,
                userId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<SyncJobRecord> findByDeviceAndSequence(String deviceId, String sequenceId) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, device_id, sequence_id, codec_id, sample_rate, language, audio_path,
                       status, attempt_count, conversation_id, lease_until, last_error
                FROM omi_sync_job
                WHERE device_id = ? AND sequence_id = ?
                """,
                this::mapRow,
                deviceId,
                sequenceId)
                .stream()
                .findFirst();
    }

    @Override
    public void markTransition(long jobId, SyncJobStatus status, int attemptCount, Instant leaseUntil, String lastError) {
        jdbcTemplate.update(
                """
                UPDATE omi_sync_job
                SET status = ?, attempt_count = ?, lease_until = ?, last_error = ?
                WHERE id = ?
                """,
                status.name(),
                attemptCount,
                leaseUntil == null ? null : Timestamp.from(leaseUntil),
                truncateError(lastError),
                jobId);
    }

    @Override
    public void markCompleted(long jobId, long conversationId) {
        jdbcTemplate.update(
                """
                UPDATE omi_sync_job
                SET status = 'COMPLETED', conversation_id = ?, lease_until = NULL, last_error = NULL
                WHERE id = ?
                """,
                conversationId,
                jobId);
    }

    @Override
    public SyncJobRecord recordCompletedStreamJob(
            long userId,
            String deviceId,
            String sequenceId,
            int codecId,
            int sampleRate,
            String language,
            Long conversationId) {
        // Persist directly as COMPLETED so OfflineSyncService stale-job recovery never re-scans WebSocket stream jobs.
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO omi_sync_job
                        (user_id, device_id, sequence_id, codec_id, sample_rate, language, audio_path, status, attempt_count, conversation_id)
                    VALUES (?, ?, ?, ?, ?, ?, NULL, 'COMPLETED', 1, ?)
                    """,
                    ps -> {
                        ps.setLong(1, userId);
                        ps.setString(2, deviceId);
                        ps.setString(3, sequenceId);
                        ps.setInt(4, codecId);
                        ps.setInt(5, sampleRate);
                        ps.setString(6, language == null || language.isBlank() ? "zh" : language);
                        if (conversationId == null) {
                            ps.setNull(7, Types.BIGINT);
                        } else {
                            ps.setLong(7, conversationId);
                        }
                    });
        } catch (DuplicateKeyException ignored) {
            // Concurrent duplicate completion keeps the first committed record.
        }
        return findByDeviceAndSequence(deviceId, sequenceId)
                .orElseThrow(() -> new IllegalStateException("Completed stream sync job missing after insert"));
    }

    @Override
    public List<SyncJobRecord> findRecoverableStaleJobs(Instant now, int maxAttempts, int limit) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, device_id, sequence_id, codec_id, sample_rate, language, audio_path,
                       status, attempt_count, conversation_id, lease_until, last_error
                FROM omi_sync_job
                WHERE status IN ('UPLOADED', 'TRANSCRIBING', 'EXTRACTING')
                  AND (lease_until IS NULL OR lease_until <= ?)
                  AND attempt_count < ?
                ORDER BY id ASC
                LIMIT ?
                """,
                this::mapRow,
                Timestamp.from(now),
                maxAttempts,
                Math.max(1, limit));
    }

    private SyncJobRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long convVal = rs.getLong("conversation_id");
        Long conversationId = rs.wasNull() ? null : convVal;
        Timestamp lease = rs.getTimestamp("lease_until");
        return new SyncJobRecord(
                rs.getLong("id"),
                rs.getLong("user_id"),
                rs.getString("device_id"),
                rs.getString("sequence_id"),
                rs.getInt("codec_id"),
                rs.getInt("sample_rate"),
                rs.getString("language"),
                rs.getString("audio_path"),
                SyncJobStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"),
                conversationId,
                lease == null ? null : lease.toInstant(),
                rs.getString("last_error"));
    }

    private String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > 500 ? error.substring(0, 500) : error;
    }
}
