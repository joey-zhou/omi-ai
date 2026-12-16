package io.github.joeyzhou.omi.mcp;

import io.github.joeyzhou.omi.audio.AudioFileDecoder;
import io.github.joeyzhou.omi.digest.MemoryDigestService;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

class McpAndDigestTest {

    @Test
    void decodesAndResamplesStereo48kWavTo16kMonoPcm() throws Exception {
        // Build a valid 0.5s stereo 48kHz 16-bit WAV -> should downsample to 8000 samples (16000 bytes) @ 16kHz mono
        int sr = 48_000;
        int frames = sr / 2;
        byte[] raw = new byte[frames * 4];
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            short val = (short) (Math.sin(2.0 * Math.PI * 440.0 * i / sr) * 16000);
            bb.putShort(val);
            bb.putShort(val);
        }
        byte[] wav = wrapWav(raw, sr, 2, 16);
        byte[] pcm16k = AudioFileDecoder.decodeToPcm16kMono("meeting.wav", wav);
        assertThat(pcm16k.length).isEqualTo(16_000);
    }

    @Test
    void mcpServerHandlesInitializeToolsListAndSearchToolCall() throws Exception {
        ConversationLifecycleService lifecycle = Mockito.mock(ConversationLifecycleService.class);
        MemoryRepository repo = Mockito.mock(MemoryRepository.class);
        TeamSpaceService spaceService = Mockito.mock(TeamSpaceService.class);
        ObjectMapper mapper = new ObjectMapper();
        McpToolExecutor executor = new McpToolExecutor(lifecycle, repo, spaceService, mapper);
        AuthUser user = new AuthUser(1L, "admin", "Owner");

        JsonNode initReq = mapper.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}");
        Map<String, Object> initResp = executor.handleRpc(user, initReq);
        assertThat(initResp.get("jsonrpc")).isEqualTo("2.0");
        assertThat(initResp.get("result").toString()).contains(McpToolExecutor.PROTOCOL_VERSION);

        JsonNode listReq = mapper.readTree("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
        Map<String, Object> listResp = executor.handleRpc(user, listReq);
        assertThat(listResp.get("result").toString()).contains("search_memories", "ask_memories", "list_action_items");

        when(lifecycle.listOrSearchMemories(eq(1L), eq(null), eq("roadmap"), eq(5))).thenReturn(List.of(
                new MemoryModels.MemoryMatch("p1", 19L, "Joey", "Q4 roadmap confirmed", 0.92, 1700000000L)));
        JsonNode callReq = mapper.readTree("""
                {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"search_memories","arguments":{"query":"roadmap","limit":5}}}
                """);
        Map<String, Object> callResp = executor.handleRpc(user, callReq);
        assertThat(callResp.get("result").toString()).contains("Q4 roadmap confirmed");
    }

    @Test
    void buildsDeterministicWeeklyMemoryDigestMarkdown() {
        List<MemoryModels.ConversationSummary> convs = List.of(new MemoryModels.ConversationSummary(
                10L, 1L, null, "web-mic", "web_mic", "zh",
                "Product Sync", "Decided to ship MCP Server.", "COMPLETED", null, 5000L, Instant.now(), Instant.now()));
        List<MemoryModels.ActionItem> open = List.of(
                new MemoryModels.ActionItem(1L, 10L, "Verify GHCR image publish", false, null));

        String md = MemoryDigestService.buildDeterministicDigest("本周记忆周报 · 2026-12-16", "weekly", convs, open);
        assertThat(md).contains("纳入录音/纪要：1 条", "待跟进事项：1 项", "Product Sync", "- [ ] Verify GHCR image publish");
    }

    private static byte[] wrapWav(byte[] pcm, int sampleRate, int channels, int bits) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("RIFF".getBytes());
        hdr.putInt(36 + pcm.length);
        hdr.put("WAVE".getBytes());
        hdr.put("fmt ".getBytes());
        hdr.putInt(16);
        hdr.putShort((short) 1);
        hdr.putShort((short) channels);
        hdr.putInt(sampleRate);
        hdr.putInt(sampleRate * channels * (bits / 8));
        hdr.putShort((short) (channels * (bits / 8)));
        hdr.putShort((short) bits);
        hdr.put("data".getBytes());
        hdr.putInt(pcm.length);
        out.write(hdr.array());
        out.write(pcm);
        return out.toByteArray();
    }
}
