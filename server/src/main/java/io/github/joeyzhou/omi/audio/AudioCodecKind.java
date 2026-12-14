package io.github.joeyzhou.omi.audio;

/**
 * Transport-agnostic audio codec kinds normalized to 16 kHz 16-bit mono PCM.
 */
public enum AudioCodecKind {
    PCM_16K(16_000),
    PCM_8K(8_000),
    MULAW_16K(16_000),
    MULAW_8K(8_000),
    OPUS_16K(16_000);

    private final int sampleRate;

    AudioCodecKind(int sampleRate) {
        this.sampleRate = sampleRate;
    }

    public int sampleRate() {
        return sampleRate;
    }
}
