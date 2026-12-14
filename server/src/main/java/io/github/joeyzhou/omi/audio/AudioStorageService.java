package io.github.joeyzhou.omi.audio;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Persists raw 16 kHz PCM recordings as local WAV files for playback and offline sync recovery.
 */
@Service
public class AudioStorageService {

    private static final Logger log = LoggerFactory.getLogger(AudioStorageService.class);

    private final Path audioRoot;

    public AudioStorageService(OmiProperties properties) {
        this.audioRoot = Path.of(properties.getStorage().getAudioDir()).toAbsolutePath().normalize();
    }

    public String saveConversationWav(long userId, long conversationId, byte[] pcm16kMono) {
        if (pcm16kMono == null || pcm16kMono.length == 0) {
            return null;
        }
        Path target = audioRoot.resolve(String.valueOf(userId)).resolve("conv-" + conversationId + ".wav");
        return writeWav(target, pcm16kMono);
    }

    public String saveOfflineUploadRaw(long userId, String deviceId, String sequenceId, byte[] rawBytes) {
        String safeDevice = sanitizeSegment(deviceId);
        String safeSeq = sanitizeSegment(sequenceId);
        Path target = audioRoot.resolve(String.valueOf(userId))
                .resolve("offline")
                .resolve(safeDevice + "-" + safeSeq + ".raw");
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, rawBytes);
            return target.toString();
        } catch (IOException ex) {
            log.error("Failed to store offline audio batch at {}", target, ex);
            throw new IllegalStateException("Failed to persist offline audio batch", ex);
        }
    }

    public byte[] readRawBytes(String filePath) {
        try {
            return Files.readAllBytes(Path.of(filePath));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read stored audio file: " + filePath, ex);
        }
    }

    private String writeWav(Path target, byte[] pcm16kMono) {
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, WavEncoder.encodePcm16kMono(pcm16kMono));
            return target.toString();
        } catch (IOException ex) {
            log.error("Failed to store conversation WAV at {}", target, ex);
            throw new IllegalStateException("Failed to persist conversation WAV", ex);
        }
    }

    private String sanitizeSegment(String value) {
        return value == null ? "unknown" : value.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
