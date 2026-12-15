package io.github.joeyzhou.omi.space;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for shared team knowledge spaces and member RBAC roles ({@code OWNER}, {@code EDITOR}, {@code VIEWER}).
 */
@Repository
public class TeamSpaceRepository {

    private final JdbcTemplate jdbcTemplate;

    public TeamSpaceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public SpaceRecord createSpace(long ownerUserId, String name, String description) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO omi_space (name, description, owner_user_id) VALUES (?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setString(2, description == null ? "" : description);
            ps.setLong(3, ownerUserId);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        upsertMember(id, ownerUserId, "OWNER");
        return new SpaceRecord(id, name, description == null ? "" : description, ownerUserId, "OWNER", 1, 0, Instant.now());
    }

    public List<SpaceRecord> listSpacesForUser(long userId) {
        return jdbcTemplate.query(
                """
                SELECT s.id, s.name, s.description, s.owner_user_id, m.role, s.created_at,
                       (SELECT COUNT(*) FROM omi_space_member sm WHERE sm.space_id = s.id) AS member_count,
                       (SELECT COUNT(*) FROM omi_conversation c WHERE c.space_id = s.id) AS conv_count
                FROM omi_space s
                JOIN omi_space_member m ON m.space_id = s.id
                WHERE m.user_id = ?
                ORDER BY s.id ASC
                """,
                (rs, rowNum) -> new SpaceRecord(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("description"),
                        rs.getLong("owner_user_id"),
                        rs.getString("role"),
                        rs.getInt("member_count"),
                        rs.getInt("conv_count"),
                        rs.getTimestamp("created_at").toInstant()),
                userId);
    }

    public Optional<String> findRole(long spaceId, long userId) {
        return jdbcTemplate.query(
                "SELECT role FROM omi_space_member WHERE space_id = ? AND user_id = ?",
                (rs, rowNum) -> rs.getString("role"),
                spaceId,
                userId)
                .stream()
                .findFirst();
    }

    public void upsertMember(long spaceId, long userId, String role) {
        jdbcTemplate.update(
                """
                INSERT INTO omi_space_member (space_id, user_id, role)
                VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE role = VALUES(role)
                """,
                spaceId,
                userId,
                role);
    }

    public void removeMember(long spaceId, long userId) {
        jdbcTemplate.update(
                "DELETE FROM omi_space_member WHERE space_id = ? AND user_id = ?",
                spaceId,
                userId);
    }

    public List<SpaceMemberRecord> listMembers(long spaceId) {
        return jdbcTemplate.query(
                """
                SELECT m.space_id, m.user_id, u.username, u.display_name, m.role, m.created_at
                FROM omi_space_member m
                JOIN omi_user u ON u.id = m.user_id
                WHERE m.space_id = ?
                ORDER BY FIELD(m.role, 'OWNER', 'EDITOR', 'VIEWER'), m.id ASC
                """,
                (rs, rowNum) -> new SpaceMemberRecord(
                        rs.getLong("space_id"),
                        rs.getLong("user_id"),
                        rs.getString("username"),
                        rs.getString("display_name"),
                        rs.getString("role"),
                        rs.getTimestamp("created_at").toInstant()),
                spaceId);
    }

    public record SpaceRecord(
            long id,
            String name,
            String description,
            long ownerUserId,
            String myRole,
            int memberCount,
            int conversationCount,
            Instant createdAt) {
    }

    public record SpaceMemberRecord(
            long spaceId,
            long userId,
            String username,
            String displayName,
            String role,
            Instant joinedAt) {
    }
}
