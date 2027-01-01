package io.github.joeyzhou.omi.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Incrementally parses line-oriented streaming LLM summary output:
 * <pre>
 * TITLE: Short title
 * SUMMARY: Concise readable summary
 * ACTION: Follow-up item
 * </pre>
 * Emits summary deltas immediately without exposing raw JSON syntax, and exposes the final parsed record.
 */
public class StructuredSummaryStreamParser {

    private final Consumer<String> titleSink;
    private final Consumer<String> summaryDeltaSink;
    private final Consumer<String> actionSink;

    private final StringBuilder rawBuffer = new StringBuilder();
    private final StringBuilder pendingLine = new StringBuilder();
    private final StringBuilder summaryBuilder = new StringBuilder();
    private final List<String> actionItems = new ArrayList<>();

    private String title = "";
    private boolean inSummarySection = false;
    private boolean summaryLinePrefixStripped = false;
    private boolean titleEmitted = false;

    public StructuredSummaryStreamParser(
            Consumer<String> titleSink,
            Consumer<String> summaryDeltaSink,
            Consumer<String> actionSink) {
        this.titleSink = titleSink;
        this.summaryDeltaSink = summaryDeltaSink;
        this.actionSink = actionSink;
    }

    public void acceptChunk(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        rawBuffer.append(chunk);
        for (int i = 0; i < chunk.length(); i++) {
            char ch = chunk.charAt(i);
            if (ch == '\r') {
                continue;
            }
            if (ch == '\n') {
                finishLine();
            } else {
                pendingLine.append(ch);
                if (inSummarySection && summaryLinePrefixStripped && pendingLine.length() >= 8) {
                    flushSummaryTail(false);
                }
            }
        }
    }

    public MemoryModels.ExtractionResult complete() {
        if (!pendingLine.isEmpty()) {
            finishLine();
        }
        String finalSummary = summaryBuilder.toString().trim();
        if (finalSummary.isEmpty() && title.isBlank() && actionItems.isEmpty()) {
            String fallback = rawBuffer.toString().trim();
            if (!fallback.isEmpty()) {
                finalSummary = fallback;
            }
        }
        String finalTitle = title.isBlank() ? deriveTitle(finalSummary) : title.trim();
        if (!titleEmitted && !finalTitle.isBlank()) {
            titleEmitted = true;
            titleSink.accept(finalTitle);
        }
        return new MemoryModels.ExtractionResult(finalTitle, finalSummary, List.copyOf(actionItems));
    }

    public String rawText() {
        return rawBuffer.toString();
    }

    private void finishLine() {
        String line = pendingLine.toString();
        pendingLine.setLength(0);
        String trimmed = line.trim();

        if (startsWithPrefix(trimmed, "TITLE:")) {
            inSummarySection = false;
            summaryLinePrefixStripped = false;
            String parsed = trimmed.substring("TITLE:".length()).trim();
            if (!parsed.isEmpty()) {
                title = parsed;
                titleEmitted = true;
                titleSink.accept(title);
            }
            return;
        }
        if (startsWithPrefix(trimmed, "ACTION:")) {
            inSummarySection = false;
            summaryLinePrefixStripped = false;
            String item = trimmed.substring("ACTION:".length()).trim();
            if (!item.isEmpty()) {
                actionItems.add(item);
                actionSink.accept(item);
            }
            return;
        }
        if (startsWithPrefix(trimmed, "SUMMARY:")) {
            inSummarySection = true;
            summaryLinePrefixStripped = true;
            String rest = trimmed.substring("SUMMARY:".length()).trim();
            if (!rest.isEmpty()) {
                appendAndEmitSummary(rest);
            }
            return;
        }
        if (inSummarySection) {
            if (summaryLinePrefixStripped) {
                flushSummaryChunk(line);
            } else if (!trimmed.isEmpty()) {
                appendAndEmitSummary(trimmed);
            }
        }
    }

    private void flushSummaryTail(boolean includeNewline) {
        String text = pendingLine.toString();
        pendingLine.setLength(0);
        if (text.isEmpty()) {
            return;
        }
        // Guard against swallowing an upcoming TITLE:/ACTION: prefix mid-stream.
        String trimmed = text.trim();
        if (startsWithPrefix(trimmed, "ACTION:") || startsWithPrefix(trimmed, "TITLE:")) {
            pendingLine.append(text);
            inSummarySection = false;
            summaryLinePrefixStripped = false;
            return;
        }
        flushSummaryChunk(includeNewline ? text + "\n" : text);
    }

    private void appendAndEmitSummary(String text) {
        String delta = summaryBuilder.isEmpty() ? text : "\n" + text;
        flushSummaryChunk(delta);
    }

    private void flushSummaryChunk(String delta) {
        if (delta.isEmpty()) {
            return;
        }
        summaryBuilder.append(delta);
        summaryDeltaSink.accept(delta);
    }

    private static boolean startsWithPrefix(String text, String prefix) {
        return text.length() >= prefix.length() && text.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static String deriveTitle(String summary) {
        if (summary == null || summary.isBlank()) {
            return "Recorded Conversation";
        }
        String first = summary.split("[\\r\\n。.!?]")[0].trim();
        return first.length() > 60 ? first.substring(0, 57) + "..." : first;
    }
}
