import 'dart:async';
import 'dart:math';
import 'dart:typed_data';

import 'omi_ble_protocol.dart';

/// Virtual Omi BLE peripheral simulator for hardware-free testing on emulators or phones.
/// Fragments synthetic 16 kHz PCM audio into 180-byte notifications carrying the real 3-byte
/// Omi firmware header and reassembles them through [OmiBlePacketAssembler] before emission.
class VirtualOmiSource {
  static const String deviceId = 'virtual-omi-s3';
  static const String deviceName = 'Virtual Omi (Sim)';
  static const int _mtuPayloadBytes = 180;
  static const int _samplesPerTick = 1600; // 100 ms at 16 kHz
  static const int _voicedTicks = 12; // 1.2 s voiced burst
  static const int _cycleTicks = 22; // 1.2 s voiced + 1.0 s silence

  final OmiBlePacketAssembler _assembler = OmiBlePacketAssembler();
  final StreamController<Uint8List> _frameController =
      StreamController<Uint8List>.broadcast();

  Timer? _timer;
  int _tick = 0;
  int _packetId = 0;
  int _sampleIndex = 0;

  Stream<Uint8List> get audioFrames => _frameController.stream;
  bool get isRunning => _timer != null;
  OmiBleCodec get codec => OmiBleCodec.pcm16;

  void start() {
    if (_timer != null) {
      return;
    }
    _assembler.reset();
    _tick = 0;
    _packetId = 0;
    _sampleIndex = 0;
    _timer = Timer.periodic(const Duration(milliseconds: 100), (_) {
      _emitNextTick();
    });
  }

  void stop() {
    _timer?.cancel();
    _timer = null;
    final Uint8List? tail = _assembler.flush();
    if (tail != null && tail.isNotEmpty && !_frameController.isClosed) {
      _frameController.add(tail);
    }
  }

  Future<void> dispose() async {
    stop();
    await _frameController.close();
  }

  /// Splits one raw PCM chunk into Omi 3-byte-header BLE notification packets.
  static List<Uint8List> fragmentAsBleNotifications(int packetId, Uint8List payload) {
    final List<Uint8List> packets = <Uint8List>[];
    int subIndex = 0;
    for (int offset = 0; offset < payload.length; offset += _mtuPayloadBytes) {
      final int end = min(offset + _mtuPayloadBytes, payload.length);
      final int sliceLen = end - offset;
      final Uint8List packet = Uint8List(OmiBlePacketAssembler.headerLength + sliceLen);
      packet[0] = packetId & 0xFF;
      packet[1] = (packetId >> 8) & 0xFF;
      packet[2] = subIndex & 0xFF;
      packet.setRange(OmiBlePacketAssembler.headerLength, packet.length, payload, offset);
      packets.add(packet);
      subIndex++;
    }
    return packets;
  }

  void _emitNextTick() {
    final bool voiced = (_tick % _cycleTicks) < _voicedTicks;
    _tick++;
    final Uint8List pcm = _synthesizeChunk(voiced);
    _packetId = (_packetId + 1) & 0xFFFF;

    for (final Uint8List blePacket in fragmentAsBleNotifications(_packetId, pcm)) {
      final Uint8List? reassembled = _assembler.acceptNotification(blePacket);
      if (reassembled != null && reassembled.isNotEmpty && !_frameController.isClosed) {
        _frameController.add(reassembled);
      }
    }
  }

  Uint8List _synthesizeChunk(bool voiced) {
    final ByteData data = ByteData(_samplesPerTick * 2);
    if (!voiced) {
      _sampleIndex += _samplesPerTick;
      return data.buffer.asUint8List();
    }
    for (int i = 0; i < _samplesPerTick; i++) {
      final int idx = _sampleIndex++;
      final double env = 0.7 + 0.3 * sin(2.0 * pi * 4.0 * idx / 16000.0);
      final int sample = (12000.0 * env * sin(2.0 * pi * 320.0 * idx / 16000.0)).round();
      data.setInt16(i * 2, sample.clamp(-32767, 32767), Endian.little);
    }
    return data.buffer.asUint8List();
  }
}
