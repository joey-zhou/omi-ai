package io.github.joeyzhou.omi.audio.model;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Clean-room ONNX audio model registry enforcing strict permissive-license compliance
 * ({@code Apache-2.0}, {@code MIT}, {@code CC0-1.0}, {@code BSD-3-Clause}) and optional SHA256 verification.
 * Any model pack declaring NC/ND/AGPL/GPL licenses or restricted corpora is rejected before loading.
 */
@Service
public class CleanRoomModelRegistry {

    private static final Logger log = LoggerFactory.getLogger(CleanRoomModelRegistry.class);

    private static final Set<String> ALLOWED_LICENSES = Set.of(
            "apache-2.0", "mit", "cc0-1.0", "bsd-3-clause", "bsd-2-clause");

    private static final List<String> FORBIDDEN_TOKENS = List.of(
            "cc-by-nc", "by-nc", "by-nd", "nc-nd", "agpl", "gpl", "st-cmds", "ramc", "non-commercial", "proprietary");

    private final OmiProperties properties;
    private final ObjectMapper objectMapper;

    public CleanRoomModelRegistry(OmiProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * Validates that a model descriptor complies with clean-room open-source license boundaries.
     */
    public static boolean isPermissiveCleanRoom(String license, String trainingSummary) {
        if (license == null || license.isBlank()) {
            return false;
        }
        String normLicense = license.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_LICENSES.contains(normLicense)) {
            return false;
        }
        String corpus = trainingSummary == null ? "" : trainingSummary.toLowerCase(Locale.ROOT);
        for (String forbidden : FORBIDDEN_TOKENS) {
            if (corpus.contains(forbidden)) {
                return false;
            }
        }
        return true;
    }

    public List<ModelPackStatus> inspectModels() {
        Path manifestPath = Path.of(properties.getAudio().getModelsManifestPath());
        if (Files.isRegularFile(manifestPath)) {
            return loadFromManifest(manifestPath);
        }
        return defaultRuntimeStatus();
    }

    public List<ModelPackStatus> loadFromManifest(Path manifestPath) {
        List<ModelPackStatus> results = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(Files.readString(manifestPath));
            JsonNode models = root.path("models");
            if (!models.isArray()) {
                return defaultRuntimeStatus();
            }
            Path baseDir = manifestPath.toAbsolutePath().getParent();
            for (JsonNode item : models) {
                String role = item.path("role").asText("");
                String name = item.path("name").asText("");
                String file = item.path("file").asText("");
                String license = item.path("license").asText("");
                String hfRepo = item.path("huggingface_repo").asText("");
                String corpusNote = item.path("training_data").asText("");
                String expectedSha = item.path("sha256").asText("");

                boolean compliant = isPermissiveCleanRoom(license, corpusNote);
                Path resolved = baseDir.resolve(file).normalize();
                boolean installed = Files.isRegularFile(resolved);
                boolean shaValid = !installed || expectedSha.isBlank() || verifySha256(resolved, expectedSha);

                String state;
                if (!compliant) {
                    state = "REJECTED_LICENSE";
                    log.warn("Rejected non-compliant model pack '{}' (license={}, data={})", name, license, corpusNote);
                } else if (!installed) {
                    state = "FALLBACK_LOCAL";
                } else if (!shaValid) {
                    state = "CHECKSUM_MISMATCH";
                } else {
                    state = "ACTIVE_ONNX";
                }
                results.add(new ModelPackStatus(role, name, license, hfRepo, resolved.toString(), compliant, installed, state));
            }
        } catch (IOException | RuntimeException ex) {
            log.warn("Failed to parse clean-room models manifest at {}", manifestPath, ex);
            return defaultRuntimeStatus();
        }
        return results;
    }

    private List<ModelPackStatus> defaultRuntimeStatus() {
        OmiProperties.Audio audio = properties.getAudio();
        return List.of(
                probeSlot("vad", "Silero VAD", "MIT", "snakers4/silero-vad", audio.getSileroVadModelPath()),
                probeSlot("endpoint", "Bilingual Acoustic Endpointing", "Apache-2.0", "", audio.getEndpointModelPath()),
                probeSlot("separator", "Clean-Room Speech Separator", "Apache-2.0", "", audio.getSeparatorModelPath()),
                probeSlot("speaker", "Clean-Room ERes2NetV2 Speaker", "Apache-2.0", "", audio.getSpeakerModelPath()));
    }

    private ModelPackStatus probeSlot(String role, String name, String license, String hfRepo, String pathStr) {
        boolean installed = pathStr != null && !pathStr.isBlank() && Files.isRegularFile(Path.of(pathStr));
        return new ModelPackStatus(
                role, name, license, hfRepo, pathStr, true, installed, installed ? "ACTIVE_ONNX" : "FALLBACK_LOCAL");
    }

    public static boolean verifySha256(Path file, String expectedHex) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(Files.readAllBytes(file));
            String actual = HexFormat.of().formatHex(md.digest());
            return actual.equalsIgnoreCase(expectedHex.trim());
        } catch (IOException | NoSuchAlgorithmException ex) {
            return false;
        }
    }

    public record ModelPackStatus(
            String role,
            String name,
            String license,
            String huggingfaceRepo,
            String path,
            boolean licenseCompliant,
            boolean installed,
            String status) {
    }
}
