package io.github.joeyzhou.omi.security;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for local {@code omi_user} accounts.
 */
@Repository
public class UserRepository {

    private final JdbcTemplate jdbcTemplate;

    public UserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<UserRecord> findByUsername(String username) {
        return jdbcTemplate.query(
                "SELECT id, username, password_hash, display_name FROM omi_user WHERE username = ?",
                (rs, rowNum) -> new UserRecord(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("password_hash"),
                        rs.getString("display_name")),
                username)
                .stream()
                .findFirst();
    }

    public Optional<UserRecord> findById(long id) {
        return jdbcTemplate.query(
                "SELECT id, username, password_hash, display_name FROM omi_user WHERE id = ?",
                (rs, rowNum) -> new UserRecord(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("password_hash"),
                        rs.getString("display_name")),
                id)
                .stream()
                .findFirst();
    }

    public long create(String username, String passwordHash, String displayName) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO omi_user (username, password_hash, display_name) VALUES (?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.setString(3, displayName);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("Failed to obtain generated user id");
        }
        return key.longValue();
    }

    public record UserRecord(long id, String username, String passwordHash, String displayName) {
        public AuthUser toAuthUser() {
            return new AuthUser(id, username, displayName);
        }
    }
}
