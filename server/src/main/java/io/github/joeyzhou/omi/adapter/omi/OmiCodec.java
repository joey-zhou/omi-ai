package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AudioCodecKind;
import java.util.Locale;

/**
 * Upstream Omi BLE codec identifiers ({@code 19b10002}) and {@code /v4/listen} query codec mapping.
 */
public enum OmiCodec {

    PCM16(0, 16_000, "pcm16", AudioCodecKind.PCM_16K),
    PCM8(1, 8_000, "pcm8", AudioCodecKind.PCM_8K),
    MULAW16(10, 16_000, "mulaw16", AudioCodecKind.MULAW_16K),
    MULAW8(11, 8_000, "mulaw8", AudioCodecKind.MULAW_8K),
    OPUS(20, 16_000, "opus", AudioCodecKind.OPUS_16K);

    private final int codecId;
    private final int sampleRate;
    private final String wireName;
    private final AudioCodecKind codecKind;

    OmiCodec(int codecId, int sampleRate, String wireName, AudioCodecKind codecKind) {
        this.codecId = codecId;
        this.sampleRate = sampleRate;
        this.wireName = wireName;
        this.codecKind = codecKind;
    }

    public int codecId() {
        return codecId;
    }

    public int sampleRate() {
        return sampleRate;
    }

    public String wireName() {
        return wireName;
    }

    public AudioCodecKind codecKind() {
        return codecKind;
    }

    public static OmiCodec fromCodecId(int codecId) {
        for (OmiCodec codec : values()) {
            if (codec.codecId == codecId) {
                return codec;
            }
        }
        throw new IllegalArgumentException("Unsupported Omi codec ID: " + codecId);
    }

    public static OmiCodec fromQuery(String codecParam, int sampleRate) {
        if (codecParam == null || codecParam.isBlank()) {
            return sampleRate == 8_000 ? PCM8 : PCM16;
        }
        String normalized = codecParam.trim().toLowerCase(Locale.ROOT);
        try {
            return fromCodecId(Integer.parseInt(normalized));
        } catch (NumberFormatException ignored) {
            // Fall through to string codec aliases.
        }
        return switch (normalized) {
            case "pcm16", "pcm_16", "linear16" -> PCM16;
            case "pcm8", "pcm_8" -> PCM8;
            case "pcm" -> sampleRate == 8_000 ? PCM8 : PCM16;
            case "mulaw16", "ulaw16" -> MULAW16;
            case "mulaw8", "ulaw8" -> MULAW8;
            case "mulaw", "ulaw" -> sampleRate == 8_000 ? MULAW8 : MULAW16;
            case "opus", "opus_fs320", "opus16" -> OPUS;
            default -> throw new IllegalArgumentException("Unsupported Omi codec parameter: " + codecParam);
        };
    }
}
