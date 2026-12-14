package io.github.joeyzhou.omi.audio;

import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Decodes PCM8/PCM16, G.711 Mu-law (8/16 kHz), and RFC 6716 Opus frames into
 * canonical 16 kHz 16-bit signed little-endian mono PCM.
 */
@Component
public class AudioCodecNormalizer {

    public static final int TARGET_SAMPLE_RATE = 16_000;
    public static final int BYTES_PER_SAMPLE = 2;
    public static final int BYTES_PER_MS = (TARGET_SAMPLE_RATE * BYTES_PER_SAMPLE) / 1000;

    private static final Logger log = LoggerFactory.getLogger(AudioCodecNormalizer.class);
    // Max Opus frame size at 16 kHz is 120 ms (1920 samples).
    private static final int MAX_OPUS_FRAME_SAMPLES = 1920;
    private static final short[] MULAW_DECODE_TABLE = buildMulawTable();

    public SessionDecoder newSessionDecoder(AudioCodecKind codecKind, int channels) {
        return new SessionDecoder(codecKind, Math.max(1, channels));
    }

    public byte[] normalize(AudioCodecKind codecKind, byte[] rawFrame) {
        return newSessionDecoder(codecKind, 1).decode(rawFrame);
    }

    public static short decodeMulawSample(byte mulawByte) {
        return MULAW_DECODE_TABLE[mulawByte & 0xFF];
    }

    /**
     * Stateful per-session decoder preserving Opus decoder state across consecutive frames.
     */
    public static final class SessionDecoder {

        private final AudioCodecKind codecKind;
        private final int channels;
        private final OpusDecoder opusDecoder;

        SessionDecoder(AudioCodecKind codecKind, int channels) {
            this.codecKind = codecKind;
            this.channels = channels;
            if (codecKind == AudioCodecKind.OPUS_16K) {
                try {
                    this.opusDecoder = new OpusDecoder(TARGET_SAMPLE_RATE, 1);
                } catch (OpusException ex) {
                    throw new IllegalStateException("Failed to initialize Concentus OpusDecoder", ex);
                }
            } else {
                this.opusDecoder = null;
            }
        }

        public byte[] decode(byte[] rawFrame) {
            if (rawFrame == null || rawFrame.length == 0) {
                return new byte[0];
            }
            byte[] decoded = switch (codecKind) {
                case PCM_16K -> alignEvenBytes(rawFrame);
                case PCM_8K -> upsample8kTo16k(alignEvenBytes(rawFrame));
                case MULAW_16K -> decodeMulaw(rawFrame);
                case MULAW_8K -> upsample8kTo16k(decodeMulaw(rawFrame));
                case OPUS_16K -> decodeOpus(rawFrame);
            };
            if (channels > 1 && codecKind != AudioCodecKind.OPUS_16K) {
                return downmixToMono(decoded, channels);
            }
            return decoded;
        }

        private byte[] decodeOpus(byte[] opusFrame) {
            short[] pcmSamples = new short[MAX_OPUS_FRAME_SAMPLES];
            try {
                int samplesDecoded = opusDecoder.decode(
                        opusFrame, 0, opusFrame.length,
                        pcmSamples, 0, MAX_OPUS_FRAME_SAMPLES,
                        false);
                if (samplesDecoded <= 0) {
                    return new byte[0];
                }
                return shortsToLeBytes(pcmSamples, samplesDecoded);
            } catch (OpusException ex) {
                log.debug("Skipping malformed Opus packet ({} bytes)", opusFrame.length, ex);
                return new byte[0];
            }
        }
    }

    private static byte[] alignEvenBytes(byte[] raw) {
        int evenLen = raw.length & ~1;
        if (evenLen == raw.length) {
            return raw.clone();
        }
        byte[] copy = new byte[evenLen];
        System.arraycopy(raw, 0, copy, 0, evenLen);
        return copy;
    }

    private static byte[] decodeMulaw(byte[] mulaw) {
        byte[] pcm = new byte[mulaw.length * 2];
        for (int i = 0; i < mulaw.length; i++) {
            short sample = MULAW_DECODE_TABLE[mulaw[i] & 0xFF];
            pcm[i * 2] = (byte) (sample & 0xFF);
            pcm[i * 2 + 1] = (byte) ((sample >>> 8) & 0xFF);
        }
        return pcm;
    }

    // Linearly interpolates each 8 kHz sample pair to produce 16 kHz PCM without sharp stair-stepping.
    private static byte[] upsample8kTo16k(byte[] pcm8k) {
        int sampleCount = pcm8k.length / 2;
        if (sampleCount == 0) {
            return new byte[0];
        }
        byte[] pcm16k = new byte[sampleCount * 4];
        for (int i = 0; i < sampleCount; i++) {
            short current = readLeShort(pcm8k, i * 2);
            short next = (i + 1 < sampleCount) ? readLeShort(pcm8k, (i + 1) * 2) : current;
            short mid = (short) ((current + next) / 2);
            writeLeShort(pcm16k, i * 4, current);
            writeLeShort(pcm16k, i * 4 + 2, mid);
        }
        return pcm16k;
    }

    private static byte[] downmixToMono(byte[] interleavedPcm, int channels) {
        int frameBytes = channels * 2;
        int frames = interleavedPcm.length / frameBytes;
        byte[] mono = new byte[frames * 2];
        for (int f = 0; f < frames; f++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                sum += readLeShort(interleavedPcm, f * frameBytes + c * 2);
            }
            writeLeShort(mono, f * 2, (short) (sum / channels));
        }
        return mono;
    }

    private static byte[] shortsToLeBytes(short[] samples, int count) {
        byte[] out = new byte[count * 2];
        for (int i = 0; i < count; i++) {
            writeLeShort(out, i * 2, samples[i]);
        }
        return out;
    }

    private static short readLeShort(byte[] data, int offset) {
        return (short) ((data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8));
    }

    private static void writeLeShort(byte[] data, int offset, short value) {
        data[offset] = (byte) (value & 0xFF);
        data[offset + 1] = (byte) ((value >>> 8) & 0xFF);
    }

    // Standard ITU-T G.711 mu-law expansion table (14-bit linear mapped into signed 16-bit PCM).
    private static short[] buildMulawTable() {
        short[] table = new short[256];
        for (int i = 0; i < 256; i++) {
            int mu = ~i & 0xFF;
            int sign = mu & 0x80;
            int exponent = (mu >> 4) & 0x07;
            int mantissa = mu & 0x0F;
            int sample = ((mantissa << 3) + 0x84) << exponent;
            sample -= 0x84;
            table[i] = (short) (sign != 0 ? -sample : sample);
        }
        return table;
    }
}
