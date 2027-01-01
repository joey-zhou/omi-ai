package io.github.joeyzhou.omi.device;

import io.github.joeyzhou.omi.memory.MemoryRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages paired wearable device metadata (local custom nicknames, default languages, and binding tags),
 * automatically merging devices discovered from recorded conversations.
 */
@Service
public class DeviceService {

    private static final int MAX_UID_LEN = 128;
    private static final int MAX_NAME_LEN = 64;
    private static final int MAX_TAG_COUNT = 8;
    private static final int MAX_TAG_LEN = 32;

    private final DeviceRepository deviceRepository;
    private final MemoryRepository memoryRepository;
    private final ObjectMapper objectMapper;

    public DeviceService(
            DeviceRepository deviceRepository,
            MemoryRepository memoryRepository,
            ObjectMapper objectMapper) {
        this.deviceRepository = deviceRepository;
        this.memoryRepository = memoryRepository;
        this.objectMapper = objectMapper;
    }

    public List<DeviceProfile> listDevices(long userId) {
        Map<String, DeviceProfile> merged = new LinkedHashMap<>();
        for (DeviceRepository.DeviceRow row : deviceRepository.listByUser(userId)) {
            merged.put(row.deviceUid(), toProfile(row));
        }
        // Include devices seen in conversations even before the user assigns a custom nickname.
        for (String discoveredUid : memoryRepository.listDistinctDevices(userId)) {
            if (discoveredUid == null || discoveredUid.isBlank()) {
                continue;
            }
            merged.computeIfAbsent(discoveredUid, uid -> new DeviceProfile(
                    uid,
                    uid,
                    null,
                    uid,
                    inferHardwareType(uid),
                    20,
                    "zh",
                    List.of(),
                    null,
                    null,
                    false));
        }
        return new ArrayList<>(merged.values());
    }

    public Optional<DeviceProfile> findDevice(long userId, String deviceUid) {
        if (deviceUid == null || deviceUid.isBlank()) {
            return Optional.empty();
        }
        return deviceRepository.findByUserAndUid(userId, deviceUid.trim()).map(this::toProfile);
    }

    public Map<String, DeviceProfile> indexByUid(long userId) {
        Map<String, DeviceProfile> map = new LinkedHashMap<>();
        for (DeviceProfile profile : listDevices(userId)) {
            map.put(profile.deviceUid(), profile);
        }
        return map;
    }

    public DeviceProfile upsertMetadata(long userId, String rawDeviceUid, DeviceUpdateRequest request) {
        String deviceUid = normalizeDeviceUid(rawDeviceUid);
        Optional<DeviceRepository.DeviceRow> existing = deviceRepository.findByUserAndUid(userId, deviceUid);

        String defaultName = existing.map(DeviceRepository.DeviceRow::name).orElse(deviceUid);
        String customName = normalizeCustomName(request.customName());
        String hardwareType = (request.hardwareType() == null || request.hardwareType().isBlank())
                ? existing.map(DeviceRepository.DeviceRow::hardwareType).orElseGet(() -> inferHardwareType(deviceUid))
                : truncate(request.hardwareType().trim(), 32);
        int codecId = request.codecId() != null
                ? request.codecId()
                : existing.map(DeviceRepository.DeviceRow::codecId).orElse(20);
        String defaultLanguage = normalizeLanguage(
                request.defaultLanguage(),
                existing.map(DeviceRepository.DeviceRow::defaultLanguage).orElse("zh"));
        List<String> tags = normalizeTags(request.tags());
        String tagsJson = serializeTags(tags);

        deviceRepository.upsertMetadata(
                userId,
                deviceUid,
                defaultName,
                customName,
                hardwareType,
                codecId,
                defaultLanguage,
                tagsJson,
                existing.map(DeviceRepository.DeviceRow::lastSeenAt).orElse(null));
        return deviceRepository.findByUserAndUid(userId, deviceUid)
                .map(this::toProfile)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to reload device metadata"));
    }

    public void deleteMetadata(long userId, String rawDeviceUid) {
        deviceRepository.deleteByUserAndUid(userId, normalizeDeviceUid(rawDeviceUid));
    }

    private DeviceProfile toProfile(DeviceRepository.DeviceRow row) {
        String customName = (row.customName() == null || row.customName().isBlank()) ? null : row.customName().trim();
        String displayName = customName != null ? customName : row.name();
        return new DeviceProfile(
                row.deviceUid(),
                row.name(),
                customName,
                displayName,
                row.hardwareType(),
                row.codecId(),
                row.defaultLanguage() == null || row.defaultLanguage().isBlank() ? "zh" : row.defaultLanguage(),
                parseTags(row.tagsJson()),
                row.batteryLevel(),
                row.lastSeenAt(),
                true);
    }

    public static String normalizeDeviceUid(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Device UID must not be blank");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_UID_LEN || trimmed.contains("/") || trimmed.contains("\\")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid device UID");
        }
        return trimmed;
    }

    public static String normalizeCustomName(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return truncate(raw.trim(), MAX_NAME_LEN);
    }

    public static String normalizeLanguage(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return (fallback == null || fallback.isBlank()) ? "zh" : fallback;
        }
        String cleaned = raw.trim().toLowerCase();
        if (cleaned.length() > 16 || !cleaned.matches("[a-z0-9-]+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid language code");
        }
        return cleaned;
    }

    public static List<String> normalizeTags(List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return List.of();
        }
        Set<String> deduped = new LinkedHashSet<>();
        for (String tag : rawTags) {
            if (tag == null) {
                continue;
            }
            for (String piece : tag.split("[,，]")) {
                String cleaned = piece.trim();
                if (!cleaned.isEmpty()) {
                    deduped.add(truncate(cleaned, MAX_TAG_LEN));
                }
                if (deduped.size() >= MAX_TAG_COUNT) {
                    return List.copyOf(deduped);
                }
            }
        }
        return List.copyOf(deduped);
    }

    static String inferHardwareType(String deviceUid) {
        String lower = deviceUid.toLowerCase();
        if (lower.contains("glass")) {
            return "omi_glass";
        }
        if (lower.contains("respeaker") || lower.contains("xvf3800")) {
            return "respeaker_xvf3800";
        }
        if (lower.contains("web")) {
            return "web_client";
        }
        return "omi_pendant";
    }

    private String serializeTags(List<String> tags) {
        try {
            return objectMapper.writeValueAsString(tags);
        } catch (RuntimeException ex) {
            return "[]";
        }
    }

    private List<String> parseTags(String tagsJson) {
        if (tagsJson == null || tagsJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(tagsJson);
            if (!node.isArray()) {
                return List.of();
            }
            List<String> result = new ArrayList<>();
            for (JsonNode item : node) {
                String t = item.asText("").trim();
                if (!t.isEmpty()) {
                    result.add(t);
                }
            }
            return List.copyOf(result);
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private static String truncate(String val, int maxLen) {
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }

    public record DeviceUpdateRequest(
            String customName,
            String defaultLanguage,
            List<String> tags,
            String hardwareType,
            Integer codecId) {
    }

    public record DeviceProfile(
            String deviceUid,
            String name,
            String customName,
            String displayName,
            String hardwareType,
            int codecId,
            String defaultLanguage,
            List<String> tags,
            Integer batteryLevel,
            Instant lastSeenAt,
            boolean configured) {
    }
}
