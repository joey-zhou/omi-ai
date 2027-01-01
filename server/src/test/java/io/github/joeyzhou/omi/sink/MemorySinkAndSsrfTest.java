package io.github.joeyzhou.omi.sink;

import com.sun.net.httpserver.HttpServer;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.obsidian.ObsidianMarkdownCodec;
import io.github.joeyzhou.omi.webhook.WebhookCardFormatter;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemorySinkAndSsrfTest {

    @Test
    void ssrfGuardBlocksInternalMetadataSchemesAndMappedIpv6() {
        SsrfGuard guard = new SsrfGuard(false, host -> switch (host) {
            case "pub.example.com" -> new InetAddress[]{InetAddress.getByName("93.184.216.34")};
            case "rebind.example.com" -> new InetAddress[]{
                    InetAddress.getByName("93.184.216.34"),
                    InetAddress.getByName("169.254.169.254")
            };
            case "lan.example.com" -> new InetAddress[]{InetAddress.getByName("192.168.1.50")};
            case "cgnat.example.com" -> new InetAddress[]{InetAddress.getByName("100.64.0.10")};
            case "v6local.example.com" -> new InetAddress[]{InetAddress.getByName("fc00::1")};
            case "v4mapped.example.com" -> new InetAddress[]{InetAddress.getByName("::ffff:127.0.0.1")};
            default -> new InetAddress[]{InetAddress.getByName("127.0.0.1")};
        });

        assertThat(guard.validate("https://pub.example.com/hook").getHost()).isEqualTo("pub.example.com");

        for (String blocked : List.of(
                "file:///etc/passwd",
                "gopher://pub.example.com:70/",
                "https://user:pass@pub.example.com/hook",
                "http://localhost:8080/internal",
                "http://metadata.google.internal/computeMetadata/v1/",
                "https://rebind.example.com/hook",
                "http://lan.example.com/hook",
                "http://cgnat.example.com/hook",
                "http://v6local.example.com/hook",
                "http://v4mapped.example.com/hook")) {
            assertThatThrownBy(() -> guard.validate(blocked))
                    .as("Expected SSRF block for %s", blocked)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        SsrfGuard lanOptIn = new SsrfGuard(true, host -> new InetAddress[]{InetAddress.getByName("192.168.1.50")});
        assertThat(lanOptIn.validate("http://lan.example.com/hook").getHost()).isEqualTo("lan.example.com");
        assertThatThrownBy(() -> lanOptIn.validate("file:///etc/passwd")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void webhookSinkMatchesRulesRetries5xxSignsBodyAndBlocksRedirects() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        AtomicInteger retryCalls = new AtomicInteger();
        AtomicReference<String> receivedSig = new AtomicReference<>();
        AtomicReference<byte[]> receivedBody = new AtomicReference<>();
        server.createContext("/flaky", ex -> {
            byte[] body = ex.getRequestBody().readAllBytes();
            receivedBody.set(body);
            receivedSig.set(ex.getRequestHeaders().getFirst("X-Omi-Signature"));
            int call = retryCalls.incrementAndGet();
            int code = call < 2 ? 503 : 200;
            ex.sendResponseHeaders(code, -1);
            ex.close();
        });

        AtomicInteger badReqCalls = new AtomicInteger();
        server.createContext("/bad", ex -> {
            badReqCalls.incrementAndGet();
            ex.sendResponseHeaders(400, -1);
            ex.close();
        });

        server.createContext("/redir", ex -> {
            ex.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data/");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.start();

        try {
            WebhookMemorySink sink = new WebhookMemorySink(
                    new SsrfGuard(true),
                    HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                    mapper,
                    5_000L,
                    1L);

            MemorySink.MemorySinkEvent event = new MemorySink.MemorySinkEvent(
                    12L, 1L, null, "omi-pendant-office", "办公吊坠", "omi_ble", "zh",
                    "Design Sync", "Confirmed v0.5.0 sink API.",
                    Instant.parse("2027-01-01T02:00:00Z"), Instant.parse("2027-01-01T02:05:00Z"), 300_000L,
                    List.of("办公吊坠", "随身录音"),
                    List.of(new MemoryModels.ActionItem(1L, 12L, "Test webhook retry", false, null)),
                    List.of(new MemoryModels.TranscriptSegment(1L, 12L, 0, 1L, "Joey", true, "Ship v0.5.0", 0L, 2_000L)));

            MemorySink.MemorySinkRecord flakyRule = new MemorySink.MemorySinkRecord(
                    1L, 1L, null, "Flaky", "webhook", "http://127.0.0.1:" + port + "/flaky", "top-secret",
                    "omi-pendant-office", "办公吊坠", 1, true, 3, true, null, null, null, Instant.now());
            MemorySink.MemorySinkRecord mismatchRule = new MemorySink.MemorySinkRecord(
                    2L, 1L, null, "Other", "webhook", "http://127.0.0.1:" + port + "/flaky", "",
                    "other-device", null, 1, false, 3, true, null, null, null, Instant.now());
            assertThat(sink.matches(flakyRule, event)).isTrue();
            assertThat(sink.matches(mismatchRule, event)).isFalse();

            MemorySink.SinkDeliveryResult ok = sink.deliver(flakyRule, event);
            assertThat(ok.delivered()).isTrue();
            assertThat(ok.attempts()).isEqualTo(2);
            assertThat(receivedSig.get())
                    .isEqualTo(WebhookCardFormatter.computeGenericSignature(receivedBody.get(), "top-secret"));
            JsonNode payload = mapper.readTree(receivedBody.get());
            assertThat(payload.path("device_name").asText()).isEqualTo("办公吊坠");
            assertThat(payload.path("segments")).hasSize(1);

            MemorySink.MemorySinkRecord badRule = new MemorySink.MemorySinkRecord(
                    3L, 1L, null, "Bad", "webhook", "http://127.0.0.1:" + port + "/bad", "",
                    null, null, 0, false, 3, true, null, null, null, Instant.now());
            MemorySink.SinkDeliveryResult badResult = sink.deliver(badRule, event);
            assertThat(badResult.delivered()).isFalse();
            assertThat(badResult.attempts()).isEqualTo(1);
            assertThat(badReqCalls.get()).isEqualTo(1);

            MemorySink.MemorySinkRecord redirRule = new MemorySink.MemorySinkRecord(
                    4L, 1L, null, "Redir", "webhook", "http://127.0.0.1:" + port + "/redir", "",
                    null, null, 0, false, 3, true, null, null, null, Instant.now());
            MemorySink.SinkDeliveryResult redirResult = sink.deliver(redirRule, event);
            assertThat(redirResult.delivered()).isFalse();
            assertThat(redirResult.status()).isEqualTo("BLOCKED_REDIRECT");
            assertThat(redirResult.attempts()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void obsidianMarkdownIncludesCustomDeviceNameAndTagsAndStillRoundTrips() {
        MemoryModels.ConversationDetail detail = new MemoryModels.ConversationDetail(
                new MemoryModels.ConversationSummary(
                        88L, 1L, null, "esp32-s3-01", "omi_ble", "zh",
                        "Morning Standup", "Aligned on release scope.", "COMPLETED",
                        null, 60_000L, Instant.parse("2027-01-01T01:00:00Z"), Instant.parse("2027-01-01T01:01:00Z")),
                List.of(new MemoryModels.TranscriptSegment(1L, 88L, 0, 1L, "Joey", true, "Let us verify v0.5.0.", 0L, 3_000L)),
                List.of(new MemoryModels.ActionItem(1L, 88L, "Export vault bundle", false, null)));

        String md = ObsidianMarkdownCodec.toMarkdown(detail, "办公吊坠", List.of("办公吊坠", "随身录音"));
        assertThat(md).contains(
                "device: \"esp32-s3-01\"",
                "device_name: \"办公吊坠\"",
                "tags: [\"omi-ai\", \"voice-memory\", \"办公吊坠\", \"随身录音\"]");
        ObsidianMarkdownCodec.ParsedMarkdownNote parsed = ObsidianMarkdownCodec.parseMarkdown(md);
        assertThat(parsed.conversationId()).isEqualTo(88L);
        assertThat(parsed.actionItems()).hasSize(1);
    }
}
