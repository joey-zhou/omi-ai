package io.github.joeyzhou.omi.adapter.omi;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;

/**
 * Wire DTOs aligned with upstream BasedHardware/omi {@code /v4/listen} events and minimal REST parity endpoints.
 */
public final class OmiProtocolDtos {

    private OmiProtocolDtos() {
    }

    /**
     * Real-time transcript segment pushed inside a JSON array on {@code WS /v4/listen}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TranscriptSegmentDto(
            String id,
            String text,
            String speaker,
            @JsonProperty("speaker_id") int speakerId,
            @JsonProperty("is_user") boolean isUser,
            double start,
            double end,
            @JsonProperty("start_ms") long startMs,
            @JsonProperty("end_ms") long endMs,
            @JsonProperty("doa_angle_deg") Integer doaAngleDeg,
            Map<String, String> translations) {

        public TranscriptSegmentDto(
                String id,
                String text,
                String speaker,
                int speakerId,
                boolean isUser,
                double start,
                double end,
                long startMs,
                long endMs,
                Map<String, String> translations) {
            this(id, text, speaker, speakerId, isUser, start, end, startMs, endMs, null, translations);
        }
    }

    /**
     * Lifecycle/control event object pushed on {@code WS /v4/listen}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ListenEventDto(
            String type,
            @JsonProperty("conversation_id") Long conversationId,
            String message,
            String title,
            String delta,
            @JsonProperty("action_item") String actionItem) {

        public ListenEventDto(String type, Long conversationId, String message) {
            this(type, conversationId, message, null, null, null);
        }
    }

    /**
     * Transcript envelope required by the official Omi App Custom STT WebSocket contract
     * ({@code {"type":"Results","segments":[...]}} — bare JSON arrays are rejected upstream).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CustomSttResultsDto(
            String type,
            List<TranscriptSegmentDto> segments) {
    }

    /**
     * Offline saved-recording completion acknowledgement expected by upstream Omi App Custom STT
     * backlog sync after {@code {"type":"CloseStream"}}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CustomSttDoneDto(
            String type,
            @JsonProperty("recording_id") String recordingId,
            int segments,
            @JsonProperty("audio_seconds") double audioSeconds,
            boolean duplicate) {
    }

    public record ChatAskRequest(
            @NotBlank String question,
            Integer limit,
            @JsonProperty("space_id") Long spaceId) {
    }

    public record OfflineSyncJsonRequest(
            @JsonProperty("device_id") @NotBlank String deviceId,
            @JsonProperty("sequence_id") @NotBlank String sequenceId,
            @JsonProperty("codec_id") Integer codecId,
            String codec,
            @JsonProperty("sample_rate") Integer sampleRate,
            String language,
            @JsonProperty("audio_base64") @NotBlank String audioBase64) {
    }
}
