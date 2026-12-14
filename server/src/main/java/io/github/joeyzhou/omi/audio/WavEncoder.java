package io.github.joeyzhou.omi.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Encodes canonical 16 kHz 16-bit mono PCM bytes with a standard 44-byte RIFF/WAVE header.
 */
public final class WavEncoder {

    private static final int HEADER_BYTES = 44;
    private static final short PCM_AUDIO_FORMAT = 1;
    private static final short MONO_CHANNELS = 1;
    private static final short BITS_PER_SAMPLE = 16;

    private WavEncoder() {
    }

    public static byte[] encodePcm16kMono(byte[] pcmData) {
        int dataSize = pcmData == null ? 0 : pcmData.length;
        int sampleRate = AudioCodecNormalizer.TARGET_SAMPLE_RATE;
        int byteRate = sampleRate * MONO_CHANNELS * (BITS_PER_SAMPLE / 8);
        short blockAlign = (short) (MONO_CHANNELS * (BITS_PER_SAMPLE / 8));

        ByteBuffer buffer = ByteBuffer.allocate(HEADER_BYTES + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        buffer.putInt(36 + dataSize);
        buffer.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        buffer.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        buffer.putInt(16);
        buffer.putShort(PCM_AUDIO_FORMAT);
        buffer.putShort(MONO_CHANNELS);
        buffer.putInt(sampleRate);
        buffer.putInt(byteRate);
        buffer.putShort(blockAlign);
        buffer.putShort(BITS_PER_SAMPLE);
        buffer.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        buffer.putInt(dataSize);
        if (dataSize > 0) {
            buffer.put(pcmData);
        }
        return buffer.array();
    }
}
