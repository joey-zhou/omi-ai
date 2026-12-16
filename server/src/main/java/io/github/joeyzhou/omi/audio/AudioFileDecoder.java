package io.github.joeyzhou.omi.audio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Decodes uploaded audio recordings into normalized 16 kHz, 16-bit signed LE mono PCM.
 * Handles standard RIFF/WAVE files (8/16/24/32-bit PCM, mono or multi-channel, any sample rate)
 * natively in pure Java, and delegates compressed formats (.mp3/.m4a/.webm/.ogg) to ffmpeg if available.
 */
public final class AudioFileDecoder {

    private AudioFileDecoder() {
    }

    public static byte[] decodeToPcm16kMono(String fileName, byte[] rawBytes) throws IOException {
        if (rawBytes == null || rawBytes.length < 12) {
            throw new IllegalArgumentException("Audio file is empty or too short");
        }
        if (isWav(rawBytes)) {
            return decodeWav(rawBytes);
        }
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pcm")) {
            return rawBytes;
        }
        return transcodeWithFfmpeg(fileName, rawBytes);
    }

    public static boolean isWav(byte[] data) {
        return data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E';
    }

    public static byte[] decodeWav(byte[] wav) {
        ByteBuffer buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 12;
        int audioFormat = 1;
        int channels = 1;
        int sampleRate = 16_000;
        int bitsPerSample = 16;
        byte[] pcmData = null;

        while (pos + 8 <= wav.length) {
            String chunkId = new String(wav, pos, 4);
            int chunkSize = buf.getInt(pos + 4);
            int dataStart = pos + 8;
            if (chunkSize < 0 || dataStart > wav.length) {
                break;
            }
            int safeLen = Math.min(chunkSize, wav.length - dataStart);
            if ("fmt ".equals(chunkId) && safeLen >= 16) {
                audioFormat = buf.getShort(dataStart) & 0xFFFF;
                channels = Math.max(1, buf.getShort(dataStart + 2) & 0xFFFF);
                sampleRate = Math.max(4_000, buf.getInt(dataStart + 4));
                bitsPerSample = buf.getShort(dataStart + 14) & 0xFFFF;
            } else if ("data".equals(chunkId)) {
                pcmData = new byte[safeLen];
                System.arraycopy(wav, dataStart, pcmData, 0, safeLen);
            }
            pos = dataStart + chunkSize + (chunkSize & 1);
        }

        if (pcmData == null || pcmData.length == 0) {
            throw new IllegalArgumentException("WAV file contains no audio data chunk");
        }
        if (audioFormat != 1 && audioFormat != 3) {
            throw new IllegalArgumentException("Unsupported WAV compression format: " + audioFormat);
        }

        int bytesPerSample = Math.max(1, bitsPerSample / 8);
        int frameSize = bytesPerSample * channels;
        int frameCount = pcmData.length / frameSize;
        float[] mono = new float[frameCount];
        ByteBuffer dataBuf = ByteBuffer.wrap(pcmData).order(ByteOrder.LITTLE_ENDIAN);

        for (int f = 0; f < frameCount; f++) {
            float sum = 0.0f;
            int frameOffset = f * frameSize;
            for (int ch = 0; ch < channels; ch++) {
                int off = frameOffset + ch * bytesPerSample;
                float sample;
                if (audioFormat == 3 && bitsPerSample == 32) {
                    sample = dataBuf.getFloat(off);
                } else if (bitsPerSample == 16) {
                    sample = dataBuf.getShort(off) / 32768.0f;
                } else if (bitsPerSample == 8) {
                    sample = ((pcmData[off] & 0xFF) - 128) / 128.0f;
                } else if (bitsPerSample == 24) {
                    int v = (pcmData[off] & 0xFF) | ((pcmData[off + 1] & 0xFF) << 8) | (pcmData[off + 2] << 16);
                    sample = v / 8388608.0f;
                } else if (bitsPerSample == 32) {
                    sample = dataBuf.getInt(off) / 2147483648.0f;
                } else {
                    throw new IllegalArgumentException("Unsupported WAV bit depth: " + bitsPerSample);
                }
                sum += sample;
            }
            mono[f] = sum / channels;
        }

        float[] resampled = resampleLinear(mono, sampleRate, AudioCodecNormalizer.TARGET_SAMPLE_RATE);
        byte[] out = new byte[resampled.length * 2];
        for (int i = 0; i < resampled.length; i++) {
            float clamped = Math.max(-1.0f, Math.min(1.0f, resampled[i]));
            short s = (short) Math.round(clamped * 32767.0f);
            out[i * 2] = (byte) (s & 0xFF);
            out[i * 2 + 1] = (byte) ((s >>> 8) & 0xFF);
        }
        return out;
    }

    private static float[] resampleLinear(float[] src, int srcRate, int dstRate) {
        if (srcRate == dstRate || src.length <= 1) {
            return src;
        }
        double ratio = srcRate / (double) dstRate;
        int outLen = Math.max(1, (int) Math.round(src.length / ratio));
        float[] dst = new float[outLen];
        for (int i = 0; i < outLen; i++) {
            double srcPos = i * ratio;
            int idx = (int) Math.floor(srcPos);
            double frac = srcPos - idx;
            float a = src[Math.min(idx, src.length - 1)];
            float b = src[Math.min(idx + 1, src.length - 1)];
            dst[i] = (float) (a + (b - a) * frac);
        }
        return dst;
    }

    private static byte[] transcodeWithFfmpeg(String fileName, byte[] rawBytes) throws IOException {
        Path tmp = Files.createTempFile("omi-upload-", "-" + (fileName == null ? "audio.bin" : Path.of(fileName).getFileName()));
        try {
            Files.write(tmp, rawBytes);
            Process proc = new ProcessBuilder(
                    "ffmpeg", "-v", "error", "-i", tmp.toString(),
                    "-ac", "1", "-ar", "16000", "-f", "s16le", "pipe:1")
                    .start();
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            proc.getInputStream().transferTo(pcm);
            int code = proc.waitFor();
            if (code != 0 || pcm.size() == 0) {
                throw new IllegalArgumentException(
                        "Unsupported audio format. Please upload 16-bit WAV/PCM or install ffmpeg for MP3/M4A.");
            }
            return pcm.toByteArray();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("Audio transcode interrupted", ex);
        } catch (IOException ex) {
            throw new IllegalArgumentException(
                    "Compressed audio (.mp3/.m4a/.webm) requires ffmpeg in container; WAV/PCM works natively.");
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
