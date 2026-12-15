package io.github.joeyzhou.omi.audio.speaker;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC persistence for enrolled {@code omi_speaker_profile} voiceprints and retroactive segment relabeling.
 */
@Repository
public class SpeakerProfileRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public SpeakerProfileRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public List<SpeakerProfile> findKnownByUser(long userId) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, name, embedding_json, sample_count, is_anonymous
                FROM omi_speaker_profile
                WHERE user_id = ? AND is_anonymous = FALSE
                ORDER BY id ASC
                """,
                this::mapProfile,
                userId);
    }

    public Optional<SpeakerProfile> findByUserAndName(long userId, String name) {
        return jdbcTemplate.query(
                """
                SELECT id, user_id, name, embedding_json, sample_count, is_anonymous
                FROM omi_speaker_profile
                WHERE user_id = ? AND name = ?
                """,
                this::mapProfile,
                userId,
                name)
                .stream()
                .findFirst();
    }

    public SpeakerProfile createProfile(long userId, String name, float[] embedding, int sampleCount) {
        String json = serializeEmbedding(embedding);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO omi_speaker_profile (user_id, name, embedding_json, sample_count, is_anonymous)
                    VALUES (?, ?, ?, ?, FALSE)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, name);
            ps.setString(3, json);
            ps.setInt(4, Math.max(1, sampleCount));
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0L : keyHolder.getKey().longValue();
        return new SpeakerProfile(id, userId, name, embedding == null ? new float[0] : embedding, sampleCount, false);
    }

    public void updateProfileCentroid(long profileId, float[] embedding, int sampleCount) {
        jdbcTemplate.update(
                "UPDATE omi_speaker_profile SET embedding_json = ?, sample_count = ? WHERE id = ?",
                serializeEmbedding(embedding),
                sampleCount,
                profileId);
    }

    public List<SegmentEmbeddingRow> findConversationSegmentsByLabel(long userId, long conversationId, String label) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, seq_no, speaker_label, embedding_json
                FROM omi_transcript_segment
                WHERE user_id = ? AND conversation_id = ? AND speaker_label = ?
                """,
                this::mapSegmentEmbedding,
                userId,
                conversationId,
                label);
    }

    public List<SegmentEmbeddingRow> findUnboundHistoricalSegments(long userId, long excludeConversationId) {
        return jdbcTemplate.query(
                """
                SELECT id, conversation_id, seq_no, speaker_label, embedding_json
                FROM omi_transcript_segment
                WHERE user_id = ?
                  AND conversation_id <> ?
                  AND (speaker_id IS NULL OR speaker_id = 0)
                  AND embedding_json IS NOT NULL
                """,
                this::mapSegmentEmbedding,
                userId,
                excludeConversationId);
    }

    public int updateSegmentsSpeaker(long userId, List<Long> segmentIds, long speakerId, String speakerLabel) {
        if (segmentIds == null || segmentIds.isEmpty()) {
            return 0;
        }
        int updated = 0;
        for (Long segId : segmentIds) {
            updated += jdbcTemplate.update(
                    """
                    UPDATE omi_transcript_segment
                    SET speaker_id = ?, speaker_label = ?
                    WHERE id = ? AND user_id = ?
                    """,
                    speakerId,
                    speakerLabel,
                    segId,
                    userId);
        }
        return updated;
    }

    public String serializeEmbedding(float[] embedding) {
        if (embedding == null || embedding.length == 0) {
            return null;
        }
        return objectMapper.writeValueAsString(embedding);
    }

    public float[] deserializeEmbedding(String json) {
        if (json == null || json.isBlank()) {
            return new float[0];
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isArray() || node.isEmpty()) {
                return new float[0];
            }
            float[] out = new float[node.size()];
            for (int i = 0; i < node.size(); i++) {
                out[i] = (float) node.get(i).asDouble(0.0);
            }
            return out;
        } catch (RuntimeException ex) {
            return new float[0];
        }
    }

    private SpeakerProfile mapProfile(ResultSet rs, int rowNum) throws SQLException {
        return new SpeakerProfile(
                rs.getLong("id"),
                rs.getLong("user_id"),
                rs.getString("name"),
                deserializeEmbedding(rs.getString("embedding_json")),
                rs.getInt("sample_count"),
                rs.getBoolean("is_anonymous"));
    }

    private SegmentEmbeddingRow mapSegmentEmbedding(ResultSet rs, int rowNum) throws SQLException {
        return new SegmentEmbeddingRow(
                rs.getLong("id"),
                rs.getLong("conversation_id"),
                rs.getInt("seq_no"),
                rs.getString("speaker_label"),
                deserializeEmbedding(rs.getString("embedding_json")));
    }

    public record SpeakerProfile(
            long id,
            long userId,
            String name,
            float[] embedding,
            int sampleCount,
            boolean anonymous) {
    }

    public record SegmentEmbeddingRow(
            long segmentId,
            long conversationId,
            int seqNo,
            String speakerLabel,
            float[] embedding) {
    }

    public static List<float[]> extractVectors(List<SpeakerProfile> profiles) {
        List<float[]> list = new ArrayList<>(profiles.size());
        for (SpeakerProfile profile : profiles) {
            if (profile.embedding() != null && profile.embedding().length > 0) {
                list.add(profile.embedding());
            }
        }
        return list;
    }
}
