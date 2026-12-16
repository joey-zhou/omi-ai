package io.github.joeyzhou.omi.digest;

import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.OmiAiGateway;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import io.github.joeyzhou.omi.webhook.WebhookCardFormatter;
import io.github.joeyzhou.omi.webhook.WebhookDeliveryService;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Generates daily or weekly cross-conversation memory digests and optionally pushes them to configured webhooks.
 */
@Service
public class MemoryDigestService {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final MemoryRepository memoryRepository;
    private final MemoryDigestRepository digestRepository;
    private final TeamSpaceService teamSpaceService;
    private final OmiAiGateway aiGateway;
    private final WebhookDeliveryService webhookDeliveryService;

    public MemoryDigestService(
            MemoryRepository memoryRepository,
            MemoryDigestRepository digestRepository,
            TeamSpaceService teamSpaceService,
            OmiAiGateway aiGateway,
            WebhookDeliveryService webhookDeliveryService) {
        this.memoryRepository = memoryRepository;
        this.digestRepository = digestRepository;
        this.teamSpaceService = teamSpaceService;
        this.aiGateway = aiGateway;
        this.webhookDeliveryService = webhookDeliveryService;
    }

    public List<MemoryDigestRepository.DigestRecord> listRecent(long userId, Long spaceId, int limit) {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        return digestRepository.listRecent(userId, spaceId, limit);
    }

    public MemoryDigestRepository.DigestRecord generate(
            long userId,
            Long spaceId,
            String rawPeriod,
            boolean pushWebhook) {
        if (spaceId != null) {
            teamSpaceService.requireRead(userId, spaceId);
        }
        String period = "daily".equalsIgnoreCase(rawPeriod) ? "daily" : "weekly";
        Instant now = Instant.now();
        Instant start = "daily".equals(period) ? now.minus(Duration.ofHours(24)) : now.minus(Duration.ofDays(7));

        List<MemoryModels.ConversationSummary> conversations =
                memoryRepository.listConversationsInRange(userId, spaceId, start, now);
        List<MemoryModels.ActionItem> openActions =
                memoryRepository.listActionItemsForScope(userId, spaceId, true, 50);

        String title = ("daily".equals(period) ? "今日记忆复盘 · " : "本周记忆周报 · ") + DAY_FMT.format(now);
        String fallbackMd = buildDeterministicDigest(title, period, conversations, openActions);
        String aiMd = conversations.isEmpty() ? null : aiGateway.synthesizeDigest(period, fallbackMd);
        String finalMd = (aiMd != null && !aiMd.isBlank()) ? aiMd : fallbackMd;

        MemoryDigestRepository.DigestRecord saved = digestRepository.insert(
                userId, spaceId, period, start, now, title, finalMd, conversations.size(), openActions.size());

        if (pushWebhook) {
            List<String> actionStrings = openActions.stream()
                    .limit(8)
                    .map(MemoryModels.ActionItem::description)
                    .toList();
            webhookDeliveryService.dispatchConversationAsync(
                    userId,
                    spaceId,
                    new WebhookCardFormatter.CardPayload(
                            saved.id(),
                            title,
                            truncate(finalMd, 600),
                            "omi-ai-digest (" + period.toUpperCase(Locale.ROOT) + ")",
                            actionStrings));
        }
        return saved;
    }

    public static String buildDeterministicDigest(
            String title,
            String period,
            List<MemoryModels.ConversationSummary> conversations,
            List<MemoryModels.ActionItem> openActions) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(title).append("\n\n");
        md.append("- 统计周期：").append("daily".equals(period) ? "最近 24 小时" : "最近 7 天").append('\n');
        md.append("- 纳入录音/纪要：").append(conversations.size()).append(" 条\n");
        md.append("- 待跟进事项：").append(openActions.size()).append(" 项\n\n");

        md.append("## 核心录音回顾\n\n");
        if (conversations.isEmpty()) {
            md.append("该时间范围内暂无新增录音或笔记。\n\n");
        } else {
            for (MemoryModels.ConversationSummary conv : conversations) {
                md.append("- **#").append(conv.id()).append(" ")
                        .append(conv.title() == null || conv.title().isBlank() ? "未命名记录" : conv.title())
                        .append("**（").append(conv.deviceId() == null ? conv.source() : conv.deviceId()).append("）：")
                        .append(truncate(conv.summary() == null ? "" : conv.summary(), 140))
                        .append('\n');
            }
            md.append('\n');
        }

        md.append("## 未完成待办清单\n\n");
        if (openActions.isEmpty()) {
            md.append("当前无未完成待办事项。\n");
        } else {
            for (MemoryModels.ActionItem item : openActions) {
                md.append("- [ ] ").append(item.description())
                        .append("（记录 #").append(item.conversationId()).append("）\n");
            }
        }
        return md.toString().trim();
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String clean = text.replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 3) + "...";
    }
}
