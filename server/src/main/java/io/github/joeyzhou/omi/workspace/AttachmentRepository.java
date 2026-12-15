package io.github.joeyzhou.omi.workspace;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for conversation PDF attachments ({@code omi_attachment}) scoped by {@code user_id}.
 */
@Repository
public class AttachmentRepository {

    private final JdbcTemplate jdbcTemplate;

    public AttachmentRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public AttachmentRecord insert(
            long conversationId,
            long userId,
            String fileName,
            String contentType,
            long fileSize,
            String storagePath,
            int pageCount,
            String extractedText) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_attachment
                        (conversation_id, user_id, file_name, content_type, file_size, storage_path, page_count, extracted_text)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, conversationId);
            ps.setLong(2, userId);
            ps.setString(3, fileName);
            ps.setString(4, contentType);
            ps.setLong(5, fileSize);
            ps.setString(6, storagePath);
            ps.setInt(7, pageCount);
            ps.setString(8, extractedText);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        return new AttachmentRecord(
                id, conversationId, userId, fileName, contentType, fileSize,
                storagePath, pageCount, extractedText, Instant.now());
    }

    public List<AttachmentRecord> listByConversation(long userId, long conversationId) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, user_id, file_name, content_type, file_size,
                       storage_path, page_count, extracted_text, created_at
                FROM omi_attachment
                WHERE user_id = ? AND conversation_id = ?
                ORDER BY id DESC
                """,
                this::mapRow,
                userId,
                conversationId);
    }

    public Optional<AttachmentRecord> findByIdForUser(long userId, long attachmentId) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, user_id, file_name, content_type, file_size,
                       storage_path, page_count, extracted_text, created_at
                FROM omi_attachment
                WHERE id = ? AND user_id = ?
                """,
                this::mapRow,
                attachmentId,
                userId)
                .stream()
                .findFirst();
    }

    private AttachmentRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        return new AttachmentRecord(
                rs.getLong("id"),
                rs.getLong("conversation_id"),
                rs.getLong("user_id"),
                rs.getString("file_name"),
                rs.getString("content_type"),
                rs.getLong("file_size"),
                rs.getString("storage_path"),
                rs.getInt("page_count"),
                rs.getString("extracted_text"),
                created == null ? Instant.now() : created.toInstant());
    }

    public record AttachmentRecord(
            long id,
            long conversationId,
            long userId,
            String fileName,
            String contentType,
            long fileSize,
            String storagePath,
            int pageCount,
            String extractedText,
            Instant createdAt) {
    }
}
