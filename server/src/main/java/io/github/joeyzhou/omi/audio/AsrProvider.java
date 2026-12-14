package io.github.joeyzhou.omi.audio;

/**
 * Pluggable Speech-to-Text provider SPI supporting local pure-CPU ONNX and cloud endpoints.
 */
public interface AsrProvider {

    String providerId();

    /**
     * Transcribes a normalized 16 kHz 16-bit mono PCM speech utterance.
     */
    String transcribe(byte[] pcm16kMono, String language);
}
