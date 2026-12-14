package io.github.joeyzhou.omi.adapter.omi;

import io.github.joeyzhou.omi.audio.AudioCodecKind;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import io.github.joeyzhou.omi.memory.CodecIdResolver;
import org.springframework.stereotype.Component;

/**
 * Adapter binding upstream Omi codec IDs ({@code 0/1/10/11/20}) to the core 16 kHz mono PCM normalizer.
 */
@Component
public class OmiAudioCodecNormalizer implements CodecIdResolver {

    private final AudioCodecNormalizer delegate;

    public OmiAudioCodecNormalizer(AudioCodecNormalizer delegate) {
        this.delegate = delegate;
    }

    @Override
    public AudioCodecKind resolve(int codecId, int sampleRate) {
        return OmiCodec.fromCodecId(codecId).codecKind();
    }

    public byte[] normalize(int codecId, byte[] rawFrame) {
        return delegate.normalize(OmiCodec.fromCodecId(codecId).codecKind(), rawFrame);
    }

    public byte[] normalize(OmiCodec codec, byte[] rawFrame) {
        return delegate.normalize(codec.codecKind(), rawFrame);
    }

    public AudioCodecNormalizer.SessionDecoder newSessionDecoder(OmiCodec codec, int channels) {
        return delegate.newSessionDecoder(codec.codecKind(), channels);
    }
}
