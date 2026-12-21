package io.github.joeyzhou.omi.adapter.omi;

/**
 * Upstream BasedHardware/omi BLE GATT UUIDs and WebSocket endpoint constants.
 * Kept strictly isolated inside {@code adapter/omi}.
 */
public final class OmiProtocolConstants {

    public static final String WS_LISTEN_PATH = "/v4/listen";
    public static final String WS_CUSTOM_STT_PATH = "/v1/custom-stt";

    // Primary Omi wearable audio & vision BLE GATT service and characteristics.
    public static final String AUDIO_SERVICE_UUID = "19b10000-e8f2-537e-4f6c-d104768a1214";
    public static final String AUDIO_STREAM_CHAR_UUID = "19b10001-e8f2-537e-4f6c-d104768a1214";
    public static final String AUDIO_CODEC_CHAR_UUID = "19b10002-e8f2-537e-4f6c-d104768a1214";
    public static final String PHOTO_STREAM_CHAR_UUID = "19b10005-e8f2-537e-4f6c-d104768a1214";
    public static final String PHOTO_CONTROL_CHAR_UUID = "19b10006-e8f2-537e-4f6c-d104768a1214";

    // Standard BLE telemetry GATT UUIDs.
    public static final String BATTERY_SERVICE_UUID = "0000180f-0000-1000-8000-00805f9b34fb";
    public static final String BATTERY_LEVEL_CHAR_UUID = "00002a19-0000-1000-8000-00805f9b34fb";
    public static final String DEVICE_INFO_SERVICE_UUID = "0000180a-0000-1000-8000-00805f9b34fb";

    private OmiProtocolConstants() {
    }
}
