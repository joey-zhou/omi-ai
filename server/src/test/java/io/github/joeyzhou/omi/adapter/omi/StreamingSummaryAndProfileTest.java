package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AudioStorageService;
import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.device.DeviceService;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.OmiAiGateway;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import io.github.joeyzhou.omi.memory.StructuredSummaryStreamParser;
import io.github.joeyzhou.omi.memory.SummaryStreamEvent;
import io.github.joeyzhou.omi.memory.SummaryStreamHub;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.selfhosted.SelfHostedProfileService;
import io.github.joeyzhou.omi.settings.RuntimeSettingsService;
import io.github.joeyzhou.omi.sink.MemorySinkDispatcher;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import io.github.joeyzhou.omi.webhook.WebhookDeliveryService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StreamingSummaryAndProfileTest {

    @Test
    void structuredSummaryParserStreamsReadableDeltasAcrossArbitraryChunkSplits() {
        List<String> titles = new ArrayList<>();
        StringBuilder streamedSummary = new StringBuilder();
        List<String> actions = new ArrayList<>();

        StructuredSummaryStreamParser parser = new StructuredSummaryStreamParser(
                titles::add, streamedSummary::append, actions::add);

        String sample = "TITLE: 产品周会纪要\nSUMMARY: 讨论了 v0.5.0 自托管导出和流式摘要方案。\nACTION: 导出 Obsidian 笔记包\nACTION: 验证 SSRF 防护\n";
        for (int i = 0; i < sample.length(); i += 3) {
            parser.acceptChunk(sample.substring(i, Math.min(sample.length(), i + 3)));
        }
        MemoryModels.ExtractionResult result = parser.complete();

        assertThat(result.title()).isEqualTo("产品周会纪要");
        assertThat(titles).containsExactly("产品周会纪要");
        assertThat(result.summary()).isEqualTo("讨论了 v0.5.0 自托管导出和流式摘要方案。");
        assertThat(streamedSummary.toString()).isEqualTo(result.summary());
        assertThat(streamedSummary.toString()).doesNotContain("TITLE:", "SUMMARY:", "ACTION:");
        assertThat(actions).containsExactly("导出 Obsidian 笔记包", "验证 SSRF 防护");
    }

    @Test
    void finishFirstFinalizationStreamsSummaryBeforeDeferredPostProcessing() {
        MemoryRepository memoryRepo = mock(MemoryRepository.class);
        AudioStorageService audioStorage = mock(AudioStorageService.class);
        OmiAiGateway aiGateway = mock(OmiAiGateway.class);
        QdrantVectorClient qdrant = mock(QdrantVectorClient.class);
        TeamSpaceService spaceService = mock(TeamSpaceService.class);
        WebhookDeliveryService webhook = mock(WebhookDeliveryService.class);
        MemorySinkDispatcher sinkDispatcher = mock(MemorySinkDispatcher.class);
        SummaryStreamHub hub = new SummaryStreamHub();

        when(memoryRepo.createConversation(eq(1L), any(), anyString(), anyString(), anyString(), eq("SUMMARIZING"), any()))
                .thenReturn(701L);
        when(memoryRepo.insertSegments(eq(701L), eq(1L), any())).thenReturn(List.of(
                new MemoryModels.TranscriptSegment(1L, 701L, 0, null, "Owner", true, "Ship streaming summary.", 0L, 1_000L)));
        when(aiGateway.streamConversationInsights(eq(701L), anyString(), eq("zh"), any()))
                .thenAnswer(inv -> {
                    Consumer<SummaryStreamEvent> sink = inv.getArgument(3);
                    sink.accept(SummaryStreamEvent.title(701L, "Quick Recap"));
                    sink.accept(SummaryStreamEvent.delta(701L, "First chunk. "));
                    sink.accept(SummaryStreamEvent.delta(701L, "Second chunk."));
                    sink.accept(SummaryStreamEvent.actionItem(701L, "Follow up tomorrow"));
                    return new MemoryModels.ExtractionResult("Quick Recap", "First chunk. Second chunk.", List.of("Follow up tomorrow"));
                });

        AtomicBoolean postWorkExecuted = new AtomicBoolean(false);
        List<Runnable> deferredTasks = new ArrayList<>();
        ConversationLifecycleService service = new ConversationLifecycleService(
                memoryRepo, audioStorage, aiGateway, qdrant, spaceService, webhook, hub, sinkDispatcher,
                task -> deferredTasks.add(() -> {
                    postWorkExecuted.set(true);
                    task.run();
                }),
                false);

        List<String> eventOrder = new ArrayList<>();
        long convId = service.finalizeConversationStreaming(
                1L, null, "omi-1", "web_mic", "zh", Instant.now(), 1_000L, new byte[64],
                List.of(new MemoryModels.DraftSegment(0, null, "Owner", true, "Ship streaming summary.", 0L, 1_000L)),
                true,
                evt -> eventOrder.add(evt.type()));

        assertThat(convId).isEqualTo(701L);
        assertThat(eventOrder).containsExactly(
                "summary_started", "summary_title", "summary_delta", "summary_delta", "action_item", "summary_done");
        assertThat(postWorkExecuted.get()).isFalse();
        assertThat(deferredTasks).hasSize(1);
    }

    @Test
    void deviceNormalizationAndSelfHostedProfileSanitizeInputsAndHideSecrets() {
        assertThat(DeviceService.normalizeTags(List.of("办公吊坠，随身录音", "办公吊坠", "  Meeting  ")))
                .containsExactly("办公吊坠", "随身录音", "Meeting");
        assertThat(DeviceService.normalizeLanguage(" ZH-CN ", "zh")).isEqualTo("zh-cn");
        assertThatThrownBy(() -> DeviceService.normalizeDeviceUid("bad/id"))
                .isInstanceOf(ResponseStatusException.class);

        DeviceService deviceService = mock(DeviceService.class);
        when(deviceService.listDevices(7L)).thenReturn(List.of(
                new DeviceService.DeviceProfile("omi-cv1-1", "omi-cv1-1", "办公吊坠", "办公吊坠",
                        "omi_pendant", 20, "zh", List.of("随身录音"), 85, Instant.now(), true)));

        RuntimeSettingsService runtimeService = mock(RuntimeSettingsService.class);
        when(runtimeService.getMaskedView()).thenReturn(new RuntimeSettingsService.RuntimeSettingsView(
                "deepseek", "https://api.deepseek.com/v1", "deepseek-chat", "sk-1****9999", true,
                "local-sherpa", "http://local-asr:8000/v1", "tiny", "", false, true, "local-sherpa", "ready"));

        OmiProperties props = new OmiProperties();
        props.getWebhook().setSecret("super-secret-value-never-export");

        SelfHostedProfileService profileService = new SelfHostedProfileService(
                deviceService, runtimeService, props, new ObjectMapper());
        SelfHostedProfileService.SelfHostedProfile profile = profileService.exportProfile(
                new AuthUser(7L, "joey", "Joey"),
                "https",
                "omi.example.com\r\nEvil: 1, proxy.local",
                "en");

        assertThat(profile.serverVersion()).isEqualTo("0.5.0");
        assertThat(profile.endpoints().apiBaseUrl()).isEqualTo("https://omi.example.com");
        assertThat(profile.endpoints().customSttWsUrl()).startsWith("wss://omi.example.com/v1/custom-stt?language=en");
        assertThat(profile.auth().webhookSecretConfigured()).isTrue();
        assertThat(profile.auth().webhookAuthHint()).doesNotContain("super-secret-value-never-export");
        assertThat(profile.devices()).hasSize(1);
        assertThat(profile.devices().getFirst().customName()).isEqualTo("办公吊坠");
    }
}
