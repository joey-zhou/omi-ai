package io.github.joeyzhou.omi.memory;

import io.github.joeyzhou.omi.audio.AudioCodecKind;

/**
 * Decouples transport-specific numeric codec IDs (isolated under {@code adapter/omi})
 * from the core offline sync pipeline.
 */
@FunctionalInterface
public interface CodecIdResolver {

    AudioCodecKind resolve(int codecId, int sampleRate);
}
