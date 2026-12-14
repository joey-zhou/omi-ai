import 'dart:typed_data';

/// Upstream BasedHardware/omi BLE GATT UUIDs and codec contract.
/// Strictly isolated under lib/ble/ so UI widgets stay decoupled from hardware transport.
abstract final class OmiBleProtocol {
  static const String audioServiceUuid = '19b10000-e8f2-537e-4f6c-d104768a1214';
  static const String audioStreamCharUuid = '19b10001-e8f2-537e-4f6c-d104768a1214';
  static const String audioCodecCharUuid = '19b10002-e8f2-537e-4f6c-d104768a1214';
  static const String photoStreamCharUuid = '19b10005-e8f2-537e-4f6c-d104768a1214';
  static const String photoControlCharUuid = '19b10006-e8f2-537e-4f6c-d104768a1214';

  static const String batteryServiceUuid = '0000180f-0000-1000-8000-00805f9b34fb';
  static const String batteryLevelCharUuid = '00002a19-0000-1000-8000-00805f9b34fb';
  static const String deviceInfoServiceUuid = '0000180a-0000-1000-8000-00805f9b34fb';
}

/// Supported Omi BLE audio codec IDs read from characteristic 19b10002.
enum OmiBleCodec {
  pcm16(0, 16000, 'pcm16'),
  pcm8(1, 8000, 'pcm8'),
  mulaw16(10, 16000, 'mulaw16'),
  mulaw8(11, 8000, 'mulaw8'),
  opus(20, 16000, 'opus');

  const OmiBleCodec(this.id, this.sampleRate, this.wireName);

  final int id;
  final int sampleRate;
  final String wireName;

  static OmiBleCodec fromId(int codecId) {
    for (final OmiBleCodec codec in OmiBleCodec.values) {
      if (codec.id == codecId) {
        return codec;
      }
    }
    throw ArgumentError.value(codecId, 'codecId', 'Unsupported Omi BLE codec ID');
  }
}

/// Reassembles fragmented Omi BLE audio notifications carrying the standard 3-byte firmware header
/// ([packetIdLow, packetIdHigh, subPacketIndex, ...audioPayload]).
class OmiBlePacketAssembler {
  static const int headerLength = 3;

  int? _activePacketId;
  int _expectedSubIndex = 0;
  final BytesBuilder _buffer = BytesBuilder(copy: false);

  /// Ingests one raw BLE notification and returns a completed frame payload when ready.
  /// Multi-fragment packets emit once the next packet ID starts, or immediately on flush().
  Uint8List? acceptNotification(List<int> rawPacket) {
    if (rawPacket.length <= headerLength) {
      return null;
    }
    final int packetId = (rawPacket[0] & 0xFF) | ((rawPacket[1] & 0xFF) << 8);
    final int subIndex = rawPacket[2] & 0xFF;
    final Uint8List payload = Uint8List.fromList(rawPacket.sublist(headerLength));

    if (_activePacketId == null) {
      if (subIndex != 0) {
        // Drop orphan continuation fragments until the next packet boundary.
        return null;
      }
      _activePacketId = packetId;
      _expectedSubIndex = 1;
      _buffer.add(payload);
      return null;
    }

    if (packetId == _activePacketId) {
      if (subIndex != _expectedSubIndex) {
        // Out-of-order or missing sub-fragment: discard corrupted frame cleanly.
        reset();
        return null;
      }
      _buffer.add(payload);
      _expectedSubIndex++;
      return null;
    }

    // New packet started: emit previously buffered frame and begin accumulating the new one.
    final Uint8List? completed = _buffer.isEmpty ? null : _buffer.takeBytes();
    if (subIndex == 0) {
      _activePacketId = packetId;
      _expectedSubIndex = 1;
      _buffer.add(payload);
    } else {
      reset();
    }
    return completed;
  }

  Uint8List? flush() {
    if (_buffer.isEmpty) {
      reset();
      return null;
    }
    final Uint8List out = _buffer.takeBytes();
    reset();
    return out;
  }

  void reset() {
    _activePacketId = null;
    _expectedSubIndex = 0;
    _buffer.clear();
  }
}
