package io.github.joeyzhou.omi.audio;

/**
 * A VAD-segmented speech utterance normalized to 16 kHz 16-bit mono PCM with session timestamps.
 */
public record SpeechUtterance(byte[] pcm16kMono, long startMs, long endMs) {

    public long durationMs() {
        return Math.max(0L, endMs - startMs);
    }
}
