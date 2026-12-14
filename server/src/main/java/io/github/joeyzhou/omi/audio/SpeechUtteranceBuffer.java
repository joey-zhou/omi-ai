package io.github.joeyzhou.omi.audio;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Stateful VAD utterance segmenter that buffers 16 kHz mono PCM frames, preserves a short pre-roll,
 * and emits complete utterances with accurate session-relative start/end timestamps.
 */
public class SpeechUtteranceBuffer {

    private static final int FRAME_BYTES = SileroVadDetector.SILERO_FRAME_BYTES;
    private static final long FRAME_MS = FRAME_BYTES / AudioCodecNormalizer.BYTES_PER_MS;
    private static final int PRE_ROLL_FRAMES = 5;
    private static final long MIN_UTTERANCE_MS = 250L;
    private static final long MAX_UTTERANCE_MS = 30_000L;

    private final VoiceActivityDetector.VadSession vadSession;
    private final long silenceHangoverMs;

    private final ByteArrayOutputStream pendingRemainder = new ByteArrayOutputStream();
    private final Deque<byte[]> preRoll = new ArrayDeque<>(PRE_ROLL_FRAMES);
    private final ByteArrayOutputStream utteranceAudio = new ByteArrayOutputStream();

    private long consumedFrames = 0L;
    private boolean inSpeech = false;
    private long utteranceStartMs = 0L;
    private long trailingSilenceMs = 0L;

    public SpeechUtteranceBuffer(VoiceActivityDetector.VadSession vadSession, long silenceHangoverMs) {
        this.vadSession = vadSession;
        this.silenceHangoverMs = Math.max(FRAME_MS, silenceHangoverMs);
    }

    public List<SpeechUtterance> accept(byte[] pcm16kMono) {
        List<SpeechUtterance> emitted = new ArrayList<>();
        if (pcm16kMono == null || pcm16kMono.length == 0) {
            return emitted;
        }
        pendingRemainder.write(pcm16kMono, 0, pcm16kMono.length);
        byte[] buffered = pendingRemainder.toByteArray();
        int fullFrameCount = buffered.length / FRAME_BYTES;
        int offset = 0;

        for (int i = 0; i < fullFrameCount; i++) {
            byte[] frame = new byte[FRAME_BYTES];
            System.arraycopy(buffered, offset, frame, 0, FRAME_BYTES);
            offset += FRAME_BYTES;
            SpeechUtterance completed = processFrame(frame);
            if (completed != null) {
                emitted.add(completed);
            }
        }

        pendingRemainder.reset();
        if (offset < buffered.length) {
            pendingRemainder.write(buffered, offset, buffered.length - offset);
        }
        return emitted;
    }

    public SpeechUtterance flush() {
        if (!inSpeech || utteranceAudio.size() == 0) {
            resetUtterance();
            return null;
        }
        if (pendingRemainder.size() > 0) {
            utteranceAudio.writeBytes(pendingRemainder.toByteArray());
            pendingRemainder.reset();
        }
        long endMs = currentTimelineMs();
        return completeUtterance(endMs);
    }

    public long currentTimelineMs() {
        return consumedFrames * FRAME_MS + (pendingRemainder.size() / AudioCodecNormalizer.BYTES_PER_MS);
    }

    private SpeechUtterance processFrame(byte[] frame) {
        long frameStartMs = consumedFrames * FRAME_MS;
        consumedFrames++;
        long frameEndMs = consumedFrames * FRAME_MS;

        VoiceActivityDetector.VadResult result = vadSession.detect(frame);
        if (result.speech()) {
            if (!inSpeech) {
                inSpeech = true;
                long preRollMs = preRoll.size() * FRAME_MS;
                utteranceStartMs = Math.max(0L, frameStartMs - preRollMs);
                for (byte[] cached : preRoll) {
                    utteranceAudio.writeBytes(cached);
                }
                preRoll.clear();
            }
            trailingSilenceMs = 0L;
            utteranceAudio.writeBytes(frame);
            if (frameEndMs - utteranceStartMs >= MAX_UTTERANCE_MS) {
                return completeUtterance(frameEndMs);
            }
            return null;
        }

        if (inSpeech) {
            utteranceAudio.writeBytes(frame);
            trailingSilenceMs += FRAME_MS;
            if (trailingSilenceMs >= silenceHangoverMs) {
                // Trim the trailing silence overhang from the reported end timestamp.
                long speechEndMs = Math.max(utteranceStartMs + FRAME_MS, frameEndMs - trailingSilenceMs);
                return completeUtterance(speechEndMs);
            }
            return null;
        }

        if (preRoll.size() >= PRE_ROLL_FRAMES) {
            preRoll.removeFirst();
        }
        preRoll.addLast(frame);
        return null;
    }

    private SpeechUtterance completeUtterance(long endMs) {
        byte[] audio = utteranceAudio.toByteArray();
        long startMs = utteranceStartMs;
        resetUtterance();
        if (endMs - startMs < MIN_UTTERANCE_MS || audio.length == 0) {
            return null;
        }
        return new SpeechUtterance(audio, startMs, endMs);
    }

    private void resetUtterance() {
        inSpeech = false;
        trailingSilenceMs = 0L;
        utteranceStartMs = 0L;
        utteranceAudio.reset();
    }
}
