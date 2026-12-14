package io.github.joeyzhou.omi.adapter.omi;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.joeyzhou.omi.audio.AudioCodecNormalizer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OmiAudioCodecNormalizerTest {

    private final OmiAudioCodecNormalizer normalizer = new OmiAudioCodecNormalizer(new AudioCodecNormalizer());

    @Test
    void normalizesPcm16AndAlignsOddByteTail() {
        byte[] raw = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05};
        byte[] normalized = normalizer.normalize(0, raw);

        assertThat(normalized).containsExactly(0x01, 0x02, 0x03, 0x04);
    }

    @Test
    void upsamplesPcm8From8kTo16kWithLinearInterpolation() {
        ByteBuffer buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort((short) 1000);
        buf.putShort((short) 3000);

        byte[] normalized = normalizer.normalize(1, buf.array());
        assertThat(normalized).hasSize(8);

        ByteBuffer out = ByteBuffer.wrap(normalized).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(out.getShort()).isEqualTo((short) 1000);
        assertThat(out.getShort()).isEqualTo((short) 2000);
        assertThat(out.getShort()).isEqualTo((short) 3000);
        assertThat(out.getShort()).isEqualTo((short) 3000);
    }

    @Test
    void decodesMulaw16AndUpsamplesMulaw8() {
        // 0xFF is canonical G.711 mu-law silence (0); 0x80 is high-amplitude positive sample.
        byte[] mulaw = new byte[]{(byte) 0xFF, (byte) 0x80, (byte) 0x00};

        byte[] pcm16 = normalizer.normalize(10, mulaw);
        assertThat(pcm16).hasSize(6);
        ByteBuffer out16 = ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(out16.getShort()).isEqualTo((short) 0);
        assertThat(out16.getShort()).isGreaterThan((short) 10000);
        assertThat(out16.getShort()).isLessThan((short) -10000);

        byte[] pcmFrom8k = normalizer.normalize(11, mulaw);
        assertThat(pcmFrom8k).hasSize(12);
    }

    @Test
    void decodesRfc6716OpusFramesAndSkipsMalformedPackets() throws Exception {
        // Encode a 20 ms 440 Hz sine wave at 16 kHz mono (320 samples) via Concentus.
        int frameSamples = 320;
        short[] sine = new short[frameSamples];
        for (int i = 0; i < frameSamples; i++) {
            sine[i] = (short) (Math.sin(2.0 * Math.PI * 440.0 * i / 16_000.0) * 12_000.0);
        }
        OpusEncoder encoder = new OpusEncoder(16_000, 1, OpusApplication.OPUS_APPLICATION_VOIP);
        byte[] encodedBuf = new byte[512];
        int encodedLen = encoder.encode(sine, 0, frameSamples, encodedBuf, 0, encodedBuf.length);
        byte[] opusPacket = new byte[encodedLen];
        System.arraycopy(encodedBuf, 0, opusPacket, 0, encodedLen);

        AudioCodecNormalizer.SessionDecoder decoder = normalizer.newSessionDecoder(OmiCodec.OPUS, 1);
        byte[] decoded = decoder.decode(opusPacket);

        assertThat(decoded).hasSize(frameSamples * 2);
        double energy = computeRms(decoded);
        assertThat(energy).isGreaterThan(500.0);

        // Malformed Opus bytes must not throw and crash the active stream.
        byte[] bad = decoder.decode(new byte[]{(byte) 0xFF, (byte) 0xFF});
        assertThat(bad).isNotNull();
    }

    @Test
    void mapsQueryCodecAliasesAndRejectsUnknownCodecIds() {
        assertThat(OmiCodec.fromQuery("opus", 16_000)).isEqualTo(OmiCodec.OPUS);
        assertThat(OmiCodec.fromQuery("20", 16_000)).isEqualTo(OmiCodec.OPUS);
        assertThat(OmiCodec.fromQuery("pcm", 8_000)).isEqualTo(OmiCodec.PCM8);
        assertThat(OmiCodec.fromQuery("mulaw", 16_000)).isEqualTo(OmiCodec.MULAW16);

        assertThatThrownBy(() -> OmiCodec.fromCodecId(99))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private double computeRms(byte[] pcm16Le) {
        int samples = pcm16Le.length / 2;
        double sum = 0.0;
        for (int i = 0; i < samples; i++) {
            short s = (short) ((pcm16Le[i * 2] & 0xFF) | ((pcm16Le[i * 2 + 1] & 0xFF) << 8));
            sum += (double) s * s;
        }
        return Math.sqrt(sum / Math.max(1, samples));
    }
}
