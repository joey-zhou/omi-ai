package io.github.joeyzhou.omi.webhook;

import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.obsidian.ObsidianMarkdownCodec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookAndExportTest {

    @Test
    void formatsAllEnterpriseWebhookCardsAndSignatures() {
        WebhookCardFormatter.CardPayload card = new WebhookCardFormatter.CardPayload(
                42L,
                "Weekly Architecture Review",
                "Confirmed 360-deg DOA fusion and Obsidian sync.",
                "respeaker-xvf3800",
                List.of("Publish v0.2.0 release", "Test Feishu webhook card"));

        Map<String, Object> wecom = WebhookCardFormatter.formatPayload("wecom", card, "", 1700000000L);
        assertThat(wecom.get("msgtype")).isEqualTo("markdown");

        Map<String, Object> feishu = WebhookCardFormatter.formatPayload("feishu", card, "my-secret", 1700000000L);
        assertThat(feishu.get("msg_type")).isEqualTo("interactive");
        assertThat(feishu.get("sign")).isEqualTo(WebhookCardFormatter.computeFeishuSign("1700000000", "my-secret"));

        Map<String, Object> dingtalk = WebhookCardFormatter.formatPayload("dingtalk", card, "", 1700000000L);
        assertThat(dingtalk.get("msgtype")).isEqualTo("markdown");

        Map<String, Object> slack = WebhookCardFormatter.formatPayload("slack", card, "", 1700000000L);
        assertThat(slack.get("blocks")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).hasSize(3);

        String sig = WebhookCardFormatter.computeGenericSignature("{\"ok\":true}".getBytes(StandardCharsets.UTF_8), "secret");
        assertThat(sig).startsWith("sha256=").hasSize(71);
    }

    @Test
    void obsidianMarkdownRoundTripsFrontmatterActionCheckboxesAndDoa() {
        MemoryModels.ConversationSummary summary = new MemoryModels.ConversationSummary(
                99L, 1L, 7L, "respeaker-xvf3800", "conference", "zh",
                "Conference Room Sync", "Discussed Q1 roadmap.", "COMPLETED",
                null, 12_000L, Instant.parse("2026-12-15T10:00:00Z"), Instant.parse("2026-12-15T10:00:12Z"));
        List<MemoryModels.TranscriptSegment> segs = List.of(
                new MemoryModels.TranscriptSegment(1L, 99L, 0, 1L, "Joey", false, "Let us enable DOA mode.", 0L, 4000L, 120),
                new MemoryModels.TranscriptSegment(2L, 99L, 1, 2L, "Alice", false, "Agreed, pushing to Obsidian.", 4500L, 9000L, 240));
        List<MemoryModels.ActionItem> actions = List.of(
                new MemoryModels.ActionItem(1L, 99L, "Ship conference mode", false, null),
                new MemoryModels.ActionItem(2L, 99L, "Verify Obsidian import", true, null));

        String md = ObsidianMarkdownCodec.toMarkdown(new MemoryModels.ConversationDetail(summary, segs, actions));
        assertThat(md).contains("omi_conversation_id: 99", "space_id: 7", "**Joey** (120°):", "- [ ] Ship conference mode", "- [x] Verify Obsidian import");

        // Simulate user toggling the first action item in Obsidian and editing summary
        String edited = md
                .replace("- [ ] Ship conference mode", "- [x] Ship conference mode")
                .replace("Discussed Q1 roadmap.", "Discussed Q1 roadmap and finalized launch.");
        ObsidianMarkdownCodec.ParsedMarkdownNote parsed = ObsidianMarkdownCodec.parseMarkdown(edited);
        assertThat(parsed.conversationId()).isEqualTo(99L);
        assertThat(parsed.spaceId()).isEqualTo(7L);
        assertThat(parsed.summary()).contains("finalized launch");
        assertThat(parsed.actionItems()).hasSize(2);
        assertThat(parsed.actionItems().get(0).completed()).isTrue();
        assertThat(parsed.transcriptLines()).hasSize(2);
        assertThat(parsed.transcriptLines().get(0).doaAngleDeg()).isEqualTo(120);
    }
}
