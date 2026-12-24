package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AsrRouter;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.audio.SileroVadDetector;
import io.github.joeyzhou.omi.audio.SpeechSeparationProcessor;
import io.github.joeyzhou.omi.audio.VoiceActivityDetector;
import io.github.joeyzhou.omi.audio.speaker.SpeakerDiarizationService;
import io.github.joeyzhou.omi.audio.speaker.SpeakerProfileRepository;
import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.ConversationLifecycleService;
import io.github.joeyzhou.omi.memory.MemoryModels;
import io.github.joeyzhou.omi.memory.MemoryRepository;
import io.github.joeyzhou.omi.memory.SyncJobRecord;
import io.github.joeyzhou.omi.memory.SyncJobStatus;
import io.github.joeyzhou.omi.memory.SyncJobStore;
import io.github.joeyzhou.omi.memory.SyncLeaseStore;
import io.github.joeyzhou.omi.obsidian.ObsidianSyncService;
import io.github.joeyzhou.omi.security.AuthUser;
import io.github.joeyzhou.omi.security.JwtTokenService;
import io.github.joeyzhou.omi.security.UserRepository;
import io.github.joeyzhou.omi.space.TeamSpaceService;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OmiListenSessionTest {

    private final OmiAudioCodecNormalizer normalizer = new OmiAudioCodecNormalizer(new AudioCodecNormalizer());

    @Test
    void streamsSegmentsInRealTimeAndFinalizesAfterSilenceTimeout() {
        List<OmiProtocolDtos.TranscriptSegmentDto> pushedSegments = new ArrayList<>();
        List<OmiProtocolDtos.ListenEventDto> pushedEvents = new ArrayList<>();
        List<OmiListenSession.FinalizationSnapshot> finalized = new ArrayList<>();
        AtomicInteger asrCount = new AtomicInteger();

        OmiListenSession session = new OmiListenSession(
                new AuthUser(1L, "alice", "Alice"),
                "omi-dev-1",
                "mobile",
                OmiCodec.PCM16,
                1,
                "zh",
                160L,
                5_000L,
                normalizer,
                energyVad(),
                (pcm, lang) -> "Utterance #" + asrCount.incrementAndGet(),
                snapshot -> {
                    finalized.add(snapshot);
                    return 42L;
                },
                pushedSegments::addAll,
                pushedEvents::add);

        // Stream 480 ms of voiced audio followed by 320 ms of silence to trigger utterance completion.
        session.onAudioFrame(tonePcm16k(480, 12_000), 1_000L);
        session.onAudioFrame(silencePcm16k(320), 1_500L);

        assertThat(pushedSegments).hasSize(1);
        assertThat(pushedSegments.getFirst().text()).isEqualTo("Utterance #1");
        assertThat(pushedSegments.getFirst().endMs()).isGreaterThan(pushedSegments.getFirst().startMs());

        // Before silence timeout expires, conversation must stay open.
        assertThat(session.checkSilenceTimeout(5_000L)).isNull();
        assertThat(finalized).isEmpty();

        // Once silence timeout elapses, session finalizes and emits start + created events.
        Long convId = session.checkSilenceTimeout(7_000L);
        assertThat(convId).isEqualTo(42L);
        assertThat(finalized).hasSize(1);
        assertThat(finalized.getFirst().segments()).hasSize(1);
        assertThat(pushedEvents)
                .extracting(OmiProtocolDtos.ListenEventDto::type)
                .containsExactly("memory_processing_started", "memory_created");

        // Closing after finalization without new speech must not double-finalize.
        assertThat(session.close(8_000L)).isNull();
        assertThat(finalized).hasSize(1);
    }

    @Test
    void flushesTrailingSpeechOnCloseAndIgnoresSilentOnlySession() {
        List<OmiListenSession.FinalizationSnapshot> finalized = new ArrayList<>();
        List<OmiProtocolDtos.TranscriptSegmentDto> pushed = new ArrayList<>();

        OmiListenSession activeSpeech = new OmiListenSession(
                new AuthUser(2L, "bob", "Bob"),
                "omi-dev-2",
                "mobile",
                OmiCodec.PCM16,
                1,
                "en",
                500L,
                30_000L,
                normalizer,
                energyVad(),
                (pcm, lang) -> "Closing sentence",
                snapshot -> {
                    finalized.add(snapshot);
                    return 99L;
                },
                pushed::addAll,
                event -> {
                });

        // No trailing silence sent before disconnect; close() must flush and finalize.
        activeSpeech.onAudioFrame(tonePcm16k(640, 10_000), 1_000L);
        assertThat(pushed).isEmpty();
        Long convId = activeSpeech.close(2_000L);
        assertThat(convId).isEqualTo(99L);
        assertThat(pushed).hasSize(1);
        assertThat(finalized).hasSize(1);

        // Pure silence session must close cleanly without creating an empty conversation.
        OmiListenSession silentOnly = new OmiListenSession(
                new AuthUser(2L, "bob", "Bob"),
                "omi-dev-2",
                "mobile",
                OmiCodec.PCM16,
                1,
                "en",
                500L,
                30_000L,
                normalizer,
                energyVad(),
                (pcm, lang) -> "Should not run",
                snapshot -> {
                    finalized.add(snapshot);
                    return 100L;
                },
                segments -> {
                },
                event -> {
                });
        silentOnly.onAudioFrame(silencePcm16k(640), 1_000L);
        assertThat(silentOnly.close(2_000L)).isNull();
        assertThat(finalized).hasSize(1);
    }

    @Test
    void preservesRecordedAtAndBlocksMidStreamSilenceSplitForOfflineSession() {
        Instant originalCapture = Instant.parse("2026-12-18T08:30:00Z");
        List<OmiListenSession.FinalizationSnapshot> finalized = new ArrayList<>();

        OmiListenSession offline = new OmiListenSession(
                new AuthUser(3L, "carol", "Carol"),
                null,
                "omi-pendant-3",
                "offline",
                OmiCodec.PCM16,
                1,
                "en",
                160L,
                2_000L,
                originalCapture,
                true,
                normalizer,
                energyVad(),
                pcm -> pcm,
                (pcm, lang) -> "Offline utterance",
                (pcm, doa) -> new SpeakerDiarizationService.SpeakerAssignment(null, "Speaker A", new float[0], 0.0),
                vec -> null,
                snapshot -> {
                    finalized.add(snapshot);
                    return 301L;
                },
                segments -> {
                },
                event -> {
                });

        offline.onAudioFrame(tonePcm16k(480, 12_000), 10_000L);
        offline.onAudioFrame(silencePcm16k(320), 10_500L);
        // Even well past conversationTimeoutMs, offline backlog streams must not split mid-stream.
        assertThat(offline.checkSilenceTimeout(99_000L)).isNull();
        assertThat(finalized).isEmpty();

        OmiListenSession.FinalizationResult result = offline.closeAndReport(100_000L);
        assertThat(result.conversationId()).isEqualTo(301L);
        assertThat(result.segmentCount()).isEqualTo(1);
        assertThat(result.audioSeconds()).isGreaterThan(0.7);
        assertThat(finalized).hasSize(1);
        assertThat(finalized.getFirst().startedAt()).isEqualTo(originalCapture);
    }

    @Test
    void customSttHandlerSpeaksResultsEnvelopeAndEnforcesOfflineDoneIdempotency() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        OmiProperties props = new OmiProperties();
        props.getAudio().setUtteranceSilenceMs(160L);
        props.getAudio().setConversationSilenceTimeoutSec(5);

        SpeechSeparationProcessor separator = mock(SpeechSeparationProcessor.class);
        when(separator.enhanceUtterance(any())).thenAnswer(inv -> inv.getArgument(0));
        AsrRouter asrRouter = mock(AsrRouter.class);
        when(asrRouter.transcribe(any(), anyString())).thenReturn("Sync pendant recording to self-hosted server");
        SpeakerDiarizationService diarization = mock(SpeakerDiarizationService.class);
        SpeakerDiarizationService.DiarizationSession speakerSession =
                mock(SpeakerDiarizationService.DiarizationSession.class);
        when(diarization.newSession(anyLong())).thenReturn(speakerSession);
        when(speakerSession.assignFromAudio(any(), any()))
                .thenReturn(new SpeakerDiarizationService.SpeakerAssignment(7L, "Joey", new float[0], 0.92));
        SpeakerProfileRepository profileRepo = mock(SpeakerProfileRepository.class);
        ConversationLifecycleService lifecycle = mock(ConversationLifecycleService.class);
        AtomicReference<Instant> capturedStartedAt = new AtomicReference<>();
        when(lifecycle.finalizeConversation(
                anyLong(), any(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any()))
                .thenAnswer(inv -> {
                    capturedStartedAt.set(inv.getArgument(5));
                    return 555L;
                });

        MemoryRepository memoryRepo = mock(MemoryRepository.class);
        when(memoryRepo.findConversationDetail(1L, 555L)).thenReturn(Optional.of(new MemoryModels.ConversationDetail(
                new MemoryModels.ConversationSummary(
                        555L, 1L, null, "omi-1", "offline", "en", "Title", "Summary", "COMPLETED",
                        null, 800L, Instant.parse("2026-12-18T08:30:00Z"), Instant.parse("2026-12-18T08:30:01Z")),
                List.of(new MemoryModels.TranscriptSegment(
                        1L, 555L, 0, 7L, "Joey", false, "Sync pendant recording to self-hosted server", 0, 480, null)),
                List.of())));

        StubSyncJobStore syncJobStore = new StubSyncJobStore();
        StubLeaseStore leaseStore = new StubLeaseStore();
        TeamSpaceService teamSpaceService = mock(TeamSpaceService.class);

        OmiListenWebSocketHandler handler = new OmiListenWebSocketHandler(
                normalizer,
                energyVad(),
                separator,
                asrRouter,
                diarization,
                profileRepo,
                lifecycle,
                memoryRepo,
                syncJobStore,
                leaseStore,
                teamSpaceService,
                props,
                mapper,
                Runnable::run,
                false);

        // 1. Mid-stream disconnect without CloseStream must NOT persist partial audio or emit Done.
        StubWsSession dropped = new StubWsSession(
                "ws-drop",
                Map.of(
                        OmiHandshakeInterceptor.ATTR_AUTH_USER, new AuthUser(1L, "joey", "Joey"),
                        OmiHandshakeInterceptor.ATTR_REQUEST_PATH, OmiProtocolConstants.WS_CUSTOM_STT_PATH,
                        OmiHandshakeInterceptor.ATTR_QUERY_PARAMS, Map.of(
                                "source", "offline",
                                "recording_id", "omi-cv1-rec00001",
                                "recorded_at", "2026-12-18T08:30:00Z",
                                "encoding", "linear16",
                                "sample_rate", "16000",
                                "language", "en")));
        handler.afterConnectionEstablished(dropped.session);
        handler.handleBinaryMessage(dropped.session, new BinaryMessage(tonePcm16k(480, 12_000)));
        handler.afterConnectionClosed(dropped.session, CloseStatus.GOING_AWAY);
        verify(lifecycle, times(0)).finalizeConversation(
                anyLong(), any(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any());
        assertThat(dropped.sentPayloads).noneMatch(msg -> msg.contains("\"Done\""));

        // 2. Full delivery with CloseStream emits {"type":"Results","segments":[...]} then {"type":"Done","duplicate":false}.
        StubWsSession first = new StubWsSession(
                "ws-1",
                Map.of(
                        OmiHandshakeInterceptor.ATTR_AUTH_USER, new AuthUser(1L, "joey", "Joey"),
                        OmiHandshakeInterceptor.ATTR_REQUEST_PATH, OmiProtocolConstants.WS_CUSTOM_STT_PATH,
                        OmiHandshakeInterceptor.ATTR_QUERY_PARAMS, Map.of(
                                "source", "offline",
                                "recording_id", "omi-cv1-rec00001",
                                "recorded_at", "2026-12-18T08:30:00Z",
                                "encoding", "linear16",
                                "sample_rate", "16000",
                                "language", "en")));
        handler.afterConnectionEstablished(first.session);
        assertThat(first.sentPayloads).isEmpty();
        handler.handleBinaryMessage(first.session, new BinaryMessage(tonePcm16k(480, 12_000)));
        handler.handleBinaryMessage(first.session, new BinaryMessage(silencePcm16k(320)));
        handler.handleTextMessage(first.session, new TextMessage("{\"type\":\"CloseStream\"}"));

        assertThat(first.sentPayloads).hasSize(2);
        JsonNode resultsNode = mapper.readTree(first.sentPayloads.get(0));
        assertThat(resultsNode.isObject()).isTrue();
        assertThat(resultsNode.path("type").asText()).isEqualTo("Results");
        assertThat(resultsNode.path("segments")).hasSize(1);
        assertThat(resultsNode.path("segments").get(0).path("speaker").asText()).isEqualTo("Joey");

        JsonNode doneNode = mapper.readTree(first.sentPayloads.get(1));
        assertThat(doneNode.path("type").asText()).isEqualTo("Done");
        assertThat(doneNode.path("recording_id").asText()).isEqualTo("omi-cv1-rec00001");
        assertThat(doneNode.path("segments").asInt()).isEqualTo(1);
        assertThat(doneNode.path("duplicate").asBoolean()).isFalse();
        assertThat(first.closedStatus.get()).isEqualTo(CloseStatus.NORMAL);
        assertThat(capturedStartedAt.get()).isEqualTo(Instant.parse("2026-12-18T08:30:00Z"));

        // 3. Retry with the same recording_id must immediately reply Done(duplicate=true) without re-finalizing.
        StubWsSession retry = new StubWsSession(
                "ws-2",
                Map.of(
                        OmiHandshakeInterceptor.ATTR_AUTH_USER, new AuthUser(1L, "joey", "Joey"),
                        OmiHandshakeInterceptor.ATTR_REQUEST_PATH, OmiProtocolConstants.WS_CUSTOM_STT_PATH,
                        OmiHandshakeInterceptor.ATTR_QUERY_PARAMS, Map.of(
                                "source", "offline",
                                "recording_id", "omi-cv1-rec00001",
                                "recorded_at", "2026-12-18T08:30:00Z")));
        handler.afterConnectionEstablished(retry.session);
        assertThat(retry.sentPayloads).hasSize(1);
        JsonNode dupDone = mapper.readTree(retry.sentPayloads.getFirst());
        assertThat(dupDone.path("type").asText()).isEqualTo("Done");
        assertThat(dupDone.path("recording_id").asText()).isEqualTo("omi-cv1-rec00001");
        assertThat(dupDone.path("duplicate").asBoolean()).isTrue();
        assertThat(dupDone.path("segments").asInt()).isEqualTo(1);
        assertThat(retry.closedStatus.get()).isEqualTo(CloseStatus.NORMAL);
        verify(lifecycle, times(1)).finalizeConversation(
                eq(1L), any(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any());

        // 4. Server failure during finalization must omit Done and close with SERVER_ERROR so client retries.
        when(lifecycle.finalizeConversation(
                anyLong(), any(), anyString(), anyString(), anyString(), any(), anyLong(), any(), any()))
                .thenThrow(new IllegalStateException("Simulated DB failure"));
        StubWsSession failing = new StubWsSession(
                "ws-3",
                Map.of(
                        OmiHandshakeInterceptor.ATTR_AUTH_USER, new AuthUser(1L, "joey", "Joey"),
                        OmiHandshakeInterceptor.ATTR_REQUEST_PATH, OmiProtocolConstants.WS_CUSTOM_STT_PATH,
                        OmiHandshakeInterceptor.ATTR_QUERY_PARAMS, Map.of(
                                "source", "offline",
                                "recording_id", "omi-cv1-rec00002")));
        handler.afterConnectionEstablished(failing.session);
        handler.handleBinaryMessage(failing.session, new BinaryMessage(tonePcm16k(480, 12_000)));
        handler.handleTextMessage(failing.session, new TextMessage("{\"type\":\"CloseStream\"}"));
        assertThat(failing.sentPayloads).noneMatch(msg -> msg.contains("\"Done\""));
        assertThat(failing.closedStatus.get()).isEqualTo(CloseStatus.SERVER_ERROR);
    }

    @Test
    void developerWebhooksAuthenticateAndDeduplicateTranscriptAndMemoryEvents() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        OmiProperties props = new OmiProperties();
        props.getJwt().setSecret("unit-test-secret-key-with-more-than-32-bytes!");
        props.getWebhook().setSecret("wh-shared-secret");

        JwtTokenService jwt = new JwtTokenService(props, mapper);
        AuthUser joey = new AuthUser(7L, "joey", "Joey");
        String validToken = jwt.issueToken(joey);

        UserRepository userRepo = mock(UserRepository.class);
        when(userRepo.findByUsername("joey"))
                .thenReturn(Optional.of(new UserRepository.UserRecord(7L, "joey", "hash", "Joey")));

        MemoryRepository memoryRepo = mock(MemoryRepository.class);
        List<MemoryModels.TranscriptSegment> storedTx = new ArrayList<>();
        when(memoryRepo.createConversation(eq(7L), any(), anyString(), eq("omi_webhook_tx"), anyString(), eq("ACTIVE"), any()))
                .thenReturn(801L);
        when(memoryRepo.findConversationDetail(7L, 801L)).thenAnswer(inv -> Optional.of(new MemoryModels.ConversationDetail(
                new MemoryModels.ConversationSummary(801L, 7L, null, "sess-1", "omi_webhook_tx", "en", "", "", "ACTIVE",
                        null, 0L, Instant.now(), Instant.now()),
                List.copyOf(storedTx),
                List.of())));
        when(memoryRepo.insertSegments(eq(801L), eq(7L), any())).thenAnswer(inv -> {
            List<MemoryModels.DraftSegment> drafts = inv.getArgument(2);
            List<MemoryModels.TranscriptSegment> inserted = new ArrayList<>();
            for (MemoryModels.DraftSegment d : drafts) {
                MemoryModels.TranscriptSegment seg = new MemoryModels.TranscriptSegment(
                        storedTx.size() + 1L, 801L, d.seqNo(), null, d.speakerLabel(), d.isUser(),
                        d.text(), d.startMs(), d.endMs(), null);
                storedTx.add(seg);
                inserted.add(seg);
            }
            return inserted;
        });

        ConversationLifecycleService lifecycle = mock(ConversationLifecycleService.class);
        when(lifecycle.finalizeExternalMemory(
                eq(7L), eq("mem-abc"), eq("omi_webhook_mem"), anyString(), anyString(), anyString(),
                any(), any(), any(), any()))
                .thenReturn(new ConversationLifecycleService.ExternalMemoryResult(901L, 1, 2, 2));

        ObsidianSyncService obsidian = mock(ObsidianSyncService.class);
        when(obsidian.syncConversationToVault(7L, 901L)).thenReturn(Optional.of("u7/omi-901-Roadmap.md"));

        OmiWebhookService service = new OmiWebhookService(
                jwt, userRepo, memoryRepo, lifecycle, obsidian, new StubSyncJobStore(), new StubLeaseStore(), props);

        // Auth checks: Bearer JWT, uid + matching secret, and fail-closed on missing/wrong credentials.
        assertThat(service.authenticate("Bearer " + validToken, null, null, null, null, null).userId()).isEqualTo(7L);
        assertThat(service.authenticate(null, null, null, "wh-shared-secret", null, "joey").userId()).isEqualTo(7L);
        assertThatThrownBy(() -> service.authenticate(null, null, null, "wrong", null, "joey"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.authenticate(null, null, null, null, null, "joey"))
                .isInstanceOf(ResponseStatusException.class);

        // Transcript webhook: bare array ingest + overlapping retry deduplication.
        JsonNode batch1 = mapper.readTree("[{\"text\":\"Hello team\",\"speaker\":\"SPEAKER_00\",\"start\":1.0,\"end\":2.5}]");
        OmiWebhookService.TranscriptWebhookResponse tx1 = service.ingestTranscript(joey, "sess-1", batch1);
        assertThat(tx1.conversationId()).isEqualTo(801L);
        assertThat(tx1.insertedSegments()).isEqualTo(1);
        assertThat(tx1.skippedDuplicates()).isEqualTo(0);

        JsonNode batch2 = mapper.readTree("""
                [
                  {"text":"Hello team","speaker":"SPEAKER_00","start":1.0,"end":2.5},
                  {"text":"Ship v0.4.0","speaker":"SPEAKER_01","start":3.0,"end":4.5}
                ]
                """);
        OmiWebhookService.TranscriptWebhookResponse tx2 = service.ingestTranscript(joey, "sess-1", batch2);
        assertThat(tx2.conversationId()).isEqualTo(801L);
        assertThat(tx2.insertedSegments()).isEqualTo(1);
        assertThat(tx2.skippedDuplicates()).isEqualTo(1);

        // Memory webhook: ignored discarded payload, first ingest syncs Qdrant+Obsidian, duplicate skipped.
        JsonNode discarded = mapper.readTree("{\"id\":\"mem-disc\",\"discarded\":true}");
        assertThat(service.ingestMemory(joey, null, discarded).status()).isEqualTo("ignored");

        JsonNode memoryPayload = mapper.readTree("""
                {
                  "id": "mem-abc",
                  "started_at": "2026-12-24T01:00:00Z",
                  "finished_at": "2026-12-24T01:05:00Z",
                  "structured": {
                    "title": "Roadmap Sync",
                    "overview": "Ship real CPU ASR and webhooks.",
                    "action_items": [
                      "Enable local-asr profile",
                      {"description": "Verify Obsidian vault sync", "completed": false}
                    ]
                  },
                  "transcript_segments": [
                    {"text": "Let us ship v0.4.0.", "speaker": "SPEAKER_00", "is_user": true, "start": 0.0, "end": 2.0}
                  ]
                }
                """);
        OmiWebhookService.MemoryWebhookResponse m1 = service.ingestMemory(joey, null, memoryPayload);
        assertThat(m1.duplicate()).isFalse();
        assertThat(m1.conversationId()).isEqualTo(901L);
        assertThat(m1.qdrantIndexedCount()).isEqualTo(2);
        assertThat(m1.obsidianSynced()).isTrue();
        assertThat(m1.obsidianFile()).isEqualTo("u7/omi-901-Roadmap.md");

        OmiWebhookService.MemoryWebhookResponse m2 = service.ingestMemory(joey, null, memoryPayload);
        assertThat(m2.duplicate()).isTrue();
        assertThat(m2.conversationId()).isEqualTo(901L);
        verify(lifecycle, times(1)).finalizeExternalMemory(
                eq(7L), eq("mem-abc"), eq("omi_webhook_mem"), anyString(), anyString(), anyString(),
                any(), any(), any(), any());
        verify(obsidian, times(1)).syncConversationToVault(7L, 901L);
    }

    private static final class StubWsSession {
        final WebSocketSession session = mock(WebSocketSession.class);
        final List<String> sentPayloads = new ArrayList<>();
        final AtomicBoolean open = new AtomicBoolean(true);
        final AtomicReference<CloseStatus> closedStatus = new AtomicReference<>();

        StubWsSession(String id, Map<String, Object> attrs) throws Exception {
            when(session.getId()).thenReturn(id);
            when(session.getAttributes()).thenReturn(new HashMap<>(attrs));
            when(session.isOpen()).thenAnswer(inv -> open.get());
            doAnswer(inv -> {
                WebSocketMessage<?> msg = inv.getArgument(0);
                if (msg instanceof TextMessage tm) {
                    sentPayloads.add(tm.getPayload());
                }
                return null;
            }).when(session).sendMessage(any());
            doAnswer(inv -> {
                closedStatus.set(inv.getArgument(0));
                open.set(false);
                return null;
            }).when(session).close(any(CloseStatus.class));
        }
    }

    private static final class StubSyncJobStore implements SyncJobStore {
        private final AtomicLong seq = new AtomicLong(1L);
        private final Map<String, SyncJobRecord> byKey = new HashMap<>();

        @Override
        public SyncJobRecord upsertUploaded(long userId, String deviceId, String sequenceId, int codecId,
                                            int sampleRate, String language, String audioPath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<SyncJobRecord> findById(long jobId) {
            return Optional.empty();
        }

        @Override
        public Optional<SyncJobRecord> findByIdForUser(long jobId, long userId) {
            return Optional.empty();
        }

        @Override
        public Optional<SyncJobRecord> findByDeviceAndSequence(String deviceId, String sequenceId) {
            return Optional.ofNullable(byKey.get(deviceId + "::" + sequenceId));
        }

        @Override
        public void markTransition(long jobId, SyncJobStatus status, int attemptCount, Instant leaseUntil, String lastError) {
        }

        @Override
        public void markCompleted(long jobId, long conversationId) {
        }

        @Override
        public SyncJobRecord recordCompletedStreamJob(long userId, String deviceId, String sequenceId, int codecId,
                                                      int sampleRate, String language, Long conversationId) {
            SyncJobRecord record = new SyncJobRecord(
                    seq.getAndIncrement(), userId, deviceId, sequenceId, codecId, sampleRate, language,
                    null, SyncJobStatus.COMPLETED, 1, conversationId, null, null);
            byKey.putIfAbsent(deviceId + "::" + sequenceId, record);
            return byKey.get(deviceId + "::" + sequenceId);
        }

        @Override
        public List<SyncJobRecord> findRecoverableStaleJobs(Instant now, int maxAttempts, int limit) {
            return List.of();
        }
    }

    private static final class StubLeaseStore implements SyncLeaseStore {
        private final Map<String, String> owners = new HashMap<>();

        @Override
        public synchronized boolean tryAcquire(String leaseKey, String ownerToken, long leaseMs) {
            return owners.putIfAbsent(leaseKey, ownerToken) == null;
        }

        @Override
        public synchronized boolean renew(String leaseKey, String ownerToken, long leaseMs) {
            return ownerToken.equals(owners.get(leaseKey));
        }

        @Override
        public synchronized void release(String leaseKey, String ownerToken) {
            if (ownerToken.equals(owners.get(leaseKey))) {
                owners.remove(leaseKey);
            }
        }
    }

    private VoiceActivityDetector energyVad() {
        return () -> frame -> {
            int samples = frame.length / 2;
            double sum = 0.0;
            for (int i = 0; i < samples; i++) {
                short s = (short) ((frame[i * 2] & 0xFF) | ((frame[i * 2 + 1] & 0xFF) << 8));
                double norm = s / 32768.0;
                sum += norm * norm;
            }
            float rms = (float) Math.sqrt(sum / Math.max(1, samples));
            return new VoiceActivityDetector.VadResult(rms >= 0.02f, rms);
        };
    }

    private byte[] tonePcm16k(int durationMs, int amplitude) {
        int frames = Math.max(1, (durationMs * AudioCodecNormalizer.BYTES_PER_MS) / SileroVadDetector.SILERO_FRAME_BYTES);
        int samples = frames * SileroVadDetector.SILERO_FRAME_SAMPLES;
        ByteBuffer buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            short val = (short) (Math.sin(2.0 * Math.PI * 300.0 * i / 16_000.0) * amplitude);
            buf.putShort(val);
        }
        return buf.array();
    }

    private byte[] silencePcm16k(int durationMs) {
        int frames = Math.max(1, (durationMs * AudioCodecNormalizer.BYTES_PER_MS) / SileroVadDetector.SILERO_FRAME_BYTES);
        return new byte[frames * SileroVadDetector.SILERO_FRAME_BYTES];
    }
}
