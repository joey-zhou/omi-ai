package io.github.joeyzhou.omi.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Formats meeting summary and action-item cards for WeCom (企业微信), Feishu (飞书), DingTalk (钉钉),
 * Slack (Block Kit), and generic JSON webhooks with optional HMAC-SHA256 signing.
 */
public final class WebhookCardFormatter {

    private WebhookCardFormatter() {
    }

    public static Map<String, Object> formatPayload(
            String rawPlatform,
            CardPayload card,
            String secret,
            long epochSeconds) {
        String platform = rawPlatform == null ? "generic" : rawPlatform.trim().toLowerCase(Locale.ROOT);
        return switch (platform) {
            case "wecom" -> formatWeCom(card);
            case "feishu" -> formatFeishu(card, secret, epochSeconds);
            case "dingtalk" -> formatDingTalk(card);
            case "slack" -> formatSlack(card);
            default -> formatGeneric(card);
        };
    }

    private static Map<String, Object> formatWeCom(CardPayload card) {
        StringBuilder md = new StringBuilder();
        md.append("### Omi AI 会议纪要：").append(card.title()).append("\n");
        md.append("> 设备：").append(card.deviceLabel()).append(" | 记录 #").append(card.conversationId()).append("\n\n");
        md.append("**核心摘要**\n").append(card.summary()).append("\n");
        if (!card.actionItems().isEmpty()) {
            md.append("\n**待办清单**\n");
            for (String item : card.actionItems()) {
                md.append("- [ ] ").append(item).append("\n");
            }
        }
        return Map.of(
                "msgtype", "markdown",
                "markdown", Map.of("content", md.toString().trim()));
    }

    private static Map<String, Object> formatFeishu(CardPayload card, String secret, long epochSeconds) {
        StringBuilder body = new StringBuilder();
        body.append("**核心摘要**\n").append(card.summary());
        if (!card.actionItems().isEmpty()) {
            body.append("\n\n**待办事项**\n");
            for (String item : card.actionItems()) {
                body.append("• ").append(item).append("\n");
            }
        }
        body.append("\n<font color='grey'>设备：").append(card.deviceLabel())
                .append(" · 记录 #").append(card.conversationId()).append("</font>");

        Map<String, Object> cardObj = Map.of(
                "header", Map.of(
                        "template", "blue",
                        "title", Map.of("tag", "plain_text", "content", "Omi AI 会议纪要 · " + card.title())),
                "elements", List.of(Map.of(
                        "tag", "markdown",
                        "content", body.toString().trim())));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("msg_type", "interactive");
        payload.put("card", cardObj);
        if (secret != null && !secret.isBlank()) {
            String ts = String.valueOf(epochSeconds);
            payload.put("timestamp", ts);
            payload.put("sign", computeFeishuSign(ts, secret));
        }
        return payload;
    }

    private static Map<String, Object> formatDingTalk(CardPayload card) {
        StringBuilder md = new StringBuilder();
        md.append("### ").append(card.title()).append("\n\n");
        md.append(card.summary()).append("\n\n");
        if (!card.actionItems().isEmpty()) {
            md.append("#### 待办事项\n");
            for (String item : card.actionItems()) {
                md.append("- ").append(item).append("\n");
            }
        }
        return Map.of(
                "msgtype", "markdown",
                "markdown", Map.of(
                        "title", "Omi AI 纪要: " + card.title(),
                        "text", md.toString().trim()));
    }

    private static Map<String, Object> formatSlack(CardPayload card) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(Map.of(
                "type", "header",
                "text", Map.of("type", "plain_text", "text", "Omi AI: " + card.title())));
        blocks.add(Map.of(
                "type", "section",
                "text", Map.of("type", "mrkdwn", "text", "*Summary*\n" + card.summary())));
        if (!card.actionItems().isEmpty()) {
            StringBuilder items = new StringBuilder("*Action Items*\n");
            for (String item : card.actionItems()) {
                items.append("• ").append(item).append("\n");
            }
            blocks.add(Map.of(
                    "type", "section",
                    "text", Map.of("type", "mrkdwn", "text", items.toString().trim())));
        }
        return Map.of(
                "text", "Omi AI Meeting Summary: " + card.title(),
                "blocks", blocks);
    }

    private static Map<String, Object> formatGeneric(CardPayload card) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", "omi.conversation.completed");
        payload.put("conversationId", card.conversationId());
        payload.put("title", card.title());
        payload.put("summary", card.summary());
        payload.put("device", card.deviceLabel());
        payload.put("actionItems", card.actionItems());
        return payload;
    }

    /**
     * Feishu custom bot webhook signing: Base64(HmacSHA256(key = timestamp + "\n" + secret, data = "")).
     */
    public static String computeFeishuSign(String timestampSec, String secret) {
        String keyStr = timestampSec + "\n" + secret;
        return Base64.getEncoder().encodeToString(hmacSha256(keyStr.getBytes(StandardCharsets.UTF_8), new byte[0]));
    }

    /**
     * Generic webhook signature header value ({@code sha256=<hex>}) over raw JSON body.
     */
    public static String computeGenericSignature(byte[] body, String secret) {
        byte[] digest = hmacSha256(secret.getBytes(StandardCharsets.UTF_8), body);
        return "sha256=" + HexFormat.of().formatHex(digest);
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    public record CardPayload(
            long conversationId,
            String title,
            String summary,
            String deviceLabel,
            List<String> actionItems) {
    }
}
