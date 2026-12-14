package io.github.joeyzhou.omi.audio;

/**
 * Voice Activity Detection abstraction supporting Silero ONNX or lightweight energy fallback.
 */
public interface VoiceActivityDetector {

    VadSession newSession();

    interface VadSession {
        VadResult detect(byte[] pcm16kFrame);
    }

    record VadResult(boolean speech, float probability) {
    }
}
