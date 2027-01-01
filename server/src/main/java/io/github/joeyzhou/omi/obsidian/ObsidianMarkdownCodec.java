package io.github.joeyzhou.omi.obsidian;

import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure bidirectional Obsidian Markdown + YAML frontmatter serializer and parser.
 * Exports structured notes (frontmatter, summary, checklist action items, speaker/DOA transcript)
 * and parses edited Markdown back into domain updates without external dependencies.
 */
public final class ObsidianMarkdownCodec {

    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);
    private static final Pattern ACTION_LINE = Pattern.compile("^\\s*[-*]\\s+\\[([ xX])]\\s+(.+?)\\s*$");
    private static final Pattern TRANSCRIPT_LINE = Pattern.compile(
            "^\\s*-\\s+\\[(\\d{2}:\\d{2})]\\s+\\*\\*(.+?)\\*\\*(?:\\s*\\((\\d+)°\\))?:\\s*(.+)$");

    private ObsidianMarkdownCodec() {
    }

    public static String toMarkdown(MemoryModels.ConversationDetail detail) {
        return toMarkdown(detail, null, List.of());
    }

    public static String toMarkdown(
            MemoryModels.ConversationDetail detail,
            String deviceDisplayName,
            List<String> extraTags) {
        MemoryModels.ConversationSummary conv = detail.conversation();
        Set<String> speakers = new LinkedHashSet<>();
        for (MemoryModels.TranscriptSegment seg : detail.segments()) {
            if (seg.speakerLabel() != null && !seg.speakerLabel().isBlank()) {
                speakers.add(seg.speakerLabel());
            }
        }
        Set<String> tags = new LinkedHashSet<>();
        tags.add("omi-ai");
        tags.add("voice-memory");
        if (extraTags != null) {
            for (String tag : extraTags) {
                if (tag != null && !tag.isBlank()) {
                    tags.add(tag.trim());
                }
            }
        }

        String rawDevice = conv.deviceId() == null ? conv.source() : conv.deviceId();
        StringBuilder md = new StringBuilder();
        md.append("---\n");
        md.append("omi_conversation_id: ").append(conv.id()).append('\n');
        md.append("title: \"").append(escapeYaml(conv.title() == null ? "Untitled" : conv.title())).append("\"\n");
        if (conv.startedAt() != null) {
            md.append("date: ").append(ISO_DATE.format(conv.startedAt())).append('\n');
        }
        md.append("device: \"").append(escapeYaml(rawDevice)).append("\"\n");
        if (deviceDisplayName != null && !deviceDisplayName.isBlank() && !deviceDisplayName.equals(rawDevice)) {
            md.append("device_name: \"").append(escapeYaml(deviceDisplayName)).append("\"\n");
        }
        md.append("language: ").append(conv.language() == null ? "zh" : conv.language()).append('\n');
        if (conv.spaceId() != null) {
            md.append("space_id: ").append(conv.spaceId()).append('\n');
        }
        md.append("speakers: [");
        int sIdx = 0;
        for (String sp : speakers) {
            if (sIdx++ > 0) {
                md.append(", ");
            }
            md.append('"').append(escapeYaml(sp)).append('"');
        }
        md.append("]\n");
        md.append("tags: [");
        int tIdx = 0;
        for (String tag : tags) {
            if (tIdx++ > 0) {
                md.append(", ");
            }
            md.append('"').append(escapeYaml(tag)).append('"');
        }
        md.append("]\n");
        md.append("---\n\n");

        md.append("# ").append(conv.title() == null || conv.title().isBlank() ? "Recording #" + conv.id() : conv.title()).append("\n\n");

        md.append("## Summary\n\n");
        md.append(conv.summary() == null || conv.summary().isBlank() ? "_No summary generated yet._" : conv.summary().trim());
        md.append("\n\n");

        md.append("## Action Items\n\n");
        if (detail.actionItems().isEmpty()) {
            md.append("- [ ] _(No action items)_\n");
        } else {
            for (MemoryModels.ActionItem item : detail.actionItems()) {
                md.append(item.completed() ? "- [x] " : "- [ ] ").append(item.description()).append('\n');
            }
        }
        md.append('\n');

        md.append("## Transcript\n\n");
        for (MemoryModels.TranscriptSegment seg : detail.segments()) {
            md.append("- [").append(formatClock(seg.startMs())).append("] **").append(seg.speakerLabel()).append("**");
            if (seg.doaAngleDeg() != null) {
                md.append(" (").append(seg.doaAngleDeg()).append("°)");
            }
            md.append(": ").append(seg.text()).append('\n');
        }
        return md.toString();
    }

    public static ParsedMarkdownNote parseMarkdown(String rawMarkdown) {
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            throw new IllegalArgumentException("Markdown content must not be blank");
        }
        String normalized = rawMarkdown.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n");

        Long conversationId = null;
        Long spaceId = null;
        String title = "";
        String language = "zh";
        int idx = 0;

        if (lines.length > 0 && lines[0].trim().equals("---")) {
            idx = 1;
            while (idx < lines.length && !lines[idx].trim().equals("---")) {
                String line = lines[idx].trim();
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String key = line.substring(0, colon).trim();
                    String val = stripQuotes(line.substring(colon + 1).trim());
                    switch (key) {
                        case "omi_conversation_id" -> conversationId = parseLongOrNull(val);
                        case "space_id" -> spaceId = parseLongOrNull(val);
                        case "title" -> title = val;
                        case "language" -> language = val.isBlank() ? "zh" : val;
                        default -> {
                            // Ignore additional user-managed Obsidian frontmatter keys.
                        }
                    }
                }
                idx++;
            }
            if (idx < lines.length && lines[idx].trim().equals("---")) {
                idx++;
            }
        }

        String section = "body";
        StringBuilder summaryBuf = new StringBuilder();
        StringBuilder freeBodyBuf = new StringBuilder();
        List<MemoryRepository.ActionItemSyncInput> actions = new ArrayList<>();
        List<ParsedTranscriptLine> transcriptLines = new ArrayList<>();

        for (; idx < lines.length; idx++) {
            String line = lines[idx];
            String trimmed = line.trim();
            if (trimmed.startsWith("# ") && title.isBlank()) {
                title = trimmed.substring(2).trim();
                continue;
            }
            if (trimmed.startsWith("## ")) {
                String heading = trimmed.substring(3).trim().toLowerCase();
                if (heading.contains("summary") || heading.contains("摘要")) {
                    section = "summary";
                } else if (heading.contains("action") || heading.contains("todo") || heading.contains("待办")) {
                    section = "actions";
                } else if (heading.contains("transcript") || heading.contains("转写")) {
                    section = "transcript";
                } else {
                    section = "body";
                }
                continue;
            }

            Matcher actionMatcher = ACTION_LINE.matcher(line);
            if (actionMatcher.matches()) {
                String desc = actionMatcher.group(2).trim();
                if (!desc.startsWith("_(") && !desc.equalsIgnoreCase("(No action items)")) {
                    boolean done = actionMatcher.group(1).equalsIgnoreCase("x");
                    actions.add(new MemoryRepository.ActionItemSyncInput(desc, done));
                }
                continue;
            }

            if ("summary".equals(section)) {
                if (!trimmed.isEmpty() && !trimmed.equals("_No summary generated yet._")) {
                    if (!summaryBuf.isEmpty()) {
                        summaryBuf.append('\n');
                    }
                    summaryBuf.append(trimmed);
                }
            } else if ("transcript".equals(section)) {
                Matcher tm = TRANSCRIPT_LINE.matcher(line);
                if (tm.matches()) {
                    long startMs = parseClockMs(tm.group(1));
                    String speaker = tm.group(2).trim();
                    Integer doa = tm.group(3) == null ? null : Integer.parseInt(tm.group(3));
                    String text = tm.group(4).trim();
                    transcriptLines.add(new ParsedTranscriptLine(speaker, text, startMs, doa));
                } else if (!trimmed.isEmpty()) {
                    transcriptLines.add(new ParsedTranscriptLine("Note", trimmed, 0L, null));
                }
            } else if (!trimmed.isEmpty()) {
                if (!freeBodyBuf.isEmpty()) {
                    freeBodyBuf.append('\n');
                }
                freeBodyBuf.append(trimmed);
            }
        }

        if (title.isBlank()) {
            title = "Imported Obsidian Note";
        }
        String summary = !summaryBuf.isEmpty() ? summaryBuf.toString() : freeBodyBuf.toString();
        return new ParsedMarkdownNote(conversationId, spaceId, title, language, summary, actions, transcriptLines);
    }

    public static String safeFilename(long conversationId, String title) {
        String base = (title == null ? "" : title).replaceAll("[\\\\/:*?\"<>|\\s]+", "-");
        base = base.replaceAll("^-+|-+$", "");
        if (base.length() > 48) {
            base = base.substring(0, 48);
        }
        return "omi-" + conversationId + (base.isBlank() ? "" : "-" + base) + ".md";
    }

    private static String formatClock(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return String.format("%02d:%02d", sec / 60L, sec % 60L);
    }

    private static long parseClockMs(String mmss) {
        String[] parts = mmss.split(":");
        if (parts.length != 2) {
            return 0L;
        }
        return (Long.parseLong(parts[0]) * 60L + Long.parseLong(parts[1])) * 1000L;
    }

    private static String escapeYaml(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }

    private static String stripQuotes(String val) {
        if (val.length() >= 2 && ((val.startsWith("\"") && val.endsWith("\""))
                || (val.startsWith("'") && val.endsWith("'")))) {
            return val.substring(1, val.length() - 1).replace("\\\"", "\"");
        }
        return val;
    }

    private static Long parseLongOrNull(String val) {
        try {
            return val == null || val.isBlank() ? null : Long.parseLong(val.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public record ParsedTranscriptLine(String speakerLabel, String text, long startMs, Integer doaAngleDeg) {
    }

    public record ParsedMarkdownNote(
            Long conversationId,
            Long spaceId,
            String title,
            String language,
            String summary,
            List<MemoryRepository.ActionItemSyncInput> actionItems,
            List<ParsedTranscriptLine> transcriptLines) {
    }
}
