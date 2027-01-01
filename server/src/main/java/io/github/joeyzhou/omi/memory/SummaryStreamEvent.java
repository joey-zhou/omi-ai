package io.github.joeyzhou.omi.memory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Incremental lifecycle event emitted during finish-first conversation summarization over SSE and WebSocket.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SummaryStreamEvent(
        String type,
        @JsonProperty("conversation_id") Long conversationId,
        String title,
        String delta,
        @JsonProperty("action_item") String actionItem,
        @JsonProperty("timestamp_ms") long timestampMs) {

    public static SummaryStreamEvent started(long conversationId) {
        return new SummaryStreamEvent("summary_started", conversationId, null, null, null, System.currentTimeMillis());
    }

    public static SummaryStreamEvent title(long conversationId, String title) {
        return new SummaryStreamEvent("summary_title", conversationId, title, null, null, System.currentTimeMillis());
    }

    public static SummaryStreamEvent delta(long conversationId, String delta) {
        return new SummaryStreamEvent("summary_delta", conversationId, null, delta, null, System.currentTimeMillis());
    }

    public static SummaryStreamEvent actionItem(long conversationId, String item) {
        return new SummaryStreamEvent("action_item", conversationId, null, null, item, System.currentTimeMillis());
    }

    public static SummaryStreamEvent done(long conversationId, String title) {
        return new SummaryStreamEvent("summary_done", conversationId, title, null, null, System.currentTimeMillis());
    }
}
