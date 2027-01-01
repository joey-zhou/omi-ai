package io.github.joeyzhou.omi.sink;

import io.github.joeyzhou.omi.obsidian.ObsidianSyncService;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Built-in Memory Sink that writes completed conversations as Obsidian-compatible Markdown files.
 */
@Component
public class ObsidianVaultMemorySink implements MemorySink {

    public static final String TYPE = "obsidian_vault";

    private final ObsidianSyncService obsidianSyncService;

    public ObsidianVaultMemorySink(ObsidianSyncService obsidianSyncService) {
        this.obsidianSyncService = obsidianSyncService;
    }

    @Override
    public String sinkType() {
        return TYPE;
    }

    @Override
    public boolean matches(MemorySinkRecord rule, MemorySinkEvent event) {
        return matchesRule(rule, event);
    }

    @Override
    public SinkDeliveryResult deliver(MemorySinkRecord rule, MemorySinkEvent event) {
        if (event.conversationId() <= 0L) {
            return new SinkDeliveryResult(true, 1, 200, "OK", "Obsidian vault sink test passed");
        }
        Optional<String> written = obsidianSyncService.syncConversationToVault(event.userId(), event.conversationId());
        if (written.isPresent()) {
            return new SinkDeliveryResult(true, 1, 200, "DELIVERED", written.get());
        }
        return new SinkDeliveryResult(false, 1, 0, "SKIPPED", "Obsidian vault directory unavailable or write failed");
    }

    static boolean matchesRule(MemorySinkRecord rule, MemorySinkEvent event) {
        if (rule.minSegments() > 0 && event.segments().size() < rule.minSegments()) {
            return false;
        }
        if (rule.matchDeviceUid() != null && !rule.matchDeviceUid().isBlank()) {
            String target = rule.matchDeviceUid().trim();
            if (!target.equalsIgnoreCase(event.deviceUid() == null ? "" : event.deviceUid())) {
                return false;
            }
        }
        if (rule.matchTag() != null && !rule.matchTag().isBlank()) {
            String expected = rule.matchTag().trim();
            boolean tagFound = event.tags() != null
                    && event.tags().stream().anyMatch(t -> t.equalsIgnoreCase(expected));
            if (!tagFound) {
                return false;
            }
        }
        return true;
    }
}
