import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_blue_plus/flutter_blue_plus.dart';

import 'omi_ble_protocol.dart';
import 'omi_photo_reassembler.dart';

enum BleConnectionPhase {
  idle,
  scanning,
  connecting,
  connected,
  disconnected,
}

class DiscoveredOmiDevice {
  const DiscoveredOmiDevice({
    required this.device,
    required this.name,
    required this.rssi,
  });

  final BluetoothDevice device;
  final String name;
  final int rssi;

  String get id => device.remoteId.str;
}

/// BLE GATT client for Omi Pendant / CV1 / Omi Glass / ESP32-S3 Omi firmware.
class OmiGattClient {
  final StreamController<List<DiscoveredOmiDevice>> _scanController =
      StreamController<List<DiscoveredOmiDevice>>.broadcast();
  final StreamController<BleConnectionPhase> _phaseController =
      StreamController<BleConnectionPhase>.broadcast();
  final StreamController<Uint8List> _audioFrameController =
      StreamController<Uint8List>.broadcast();
  final StreamController<Uint8List> _photoFrameController =
      StreamController<Uint8List>.broadcast();
  final StreamController<int> _batteryController =
      StreamController<int>.broadcast();

  final Map<String, DiscoveredOmiDevice> _discovered = <String, DiscoveredOmiDevice>{};
  final OmiBlePacketAssembler _assembler = OmiBlePacketAssembler();
  final OmiPhotoReassembler _photoReassembler = OmiPhotoReassembler();

  StreamSubscription<List<ScanResult>>? _scanSub;
  StreamSubscription<BluetoothConnectionState>? _connStateSub;
  StreamSubscription<List<int>>? _audioCharSub;
  StreamSubscription<List<int>>? _photoCharSub;
  StreamSubscription<List<int>>? _batteryCharSub;

  BluetoothDevice? _connectedDevice;
  BluetoothCharacteristic? _photoControlChar;
  OmiBleCodec _activeCodec = OmiBleCodec.opus;
  int? _batteryLevel;
  BleConnectionPhase _phase = BleConnectionPhase.idle;

  Stream<List<DiscoveredOmiDevice>> get discoveredDevices => _scanController.stream;
  Stream<BleConnectionPhase> get connectionPhase => _phaseController.stream;
  Stream<Uint8List> get audioFrames => _audioFrameController.stream;
  Stream<Uint8List> get photoFrames => _photoFrameController.stream;
  Stream<int> get batteryLevels => _batteryController.stream;
  bool get supportsPhotoCapture => _photoControlChar != null;

  BleConnectionPhase get currentPhase => _phase;
  OmiBleCodec get activeCodec => _activeCodec;
  int? get batteryLevel => _batteryLevel;
  String? get connectedDeviceId => _connectedDevice?.remoteId.str;
  String? get connectedDeviceName => _connectedDevice?.platformName;

  Future<void> startScan({Duration timeout = const Duration(seconds: 12)}) async {
    _discovered.clear();
    _emitPhase(BleConnectionPhase.scanning);

    await _scanSub?.cancel();
    _scanSub = FlutterBluePlus.scanResults.listen((List<ScanResult> results) {
      for (final ScanResult r in results) {
        final String name = r.device.platformName.isNotEmpty
            ? r.device.platformName
            : (r.advertisementData.advName.isNotEmpty
                ? r.advertisementData.advName
                : 'Omi Wearable');
        _discovered[r.device.remoteId.str] = DiscoveredOmiDevice(
          device: r.device,
          name: name,
          rssi: r.rssi,
        );
      }
      final List<DiscoveredOmiDevice> sorted = _discovered.values.toList()
        ..sort((DiscoveredOmiDevice a, DiscoveredOmiDevice b) => b.rssi.compareTo(a.rssi));
      _scanController.add(sorted);
    });

    await FlutterBluePlus.startScan(
      withServices: <Guid>[Guid(OmiBleProtocol.audioServiceUuid)],
      timeout: timeout,
    );
  }

  Future<void> stopScan() async {
    await FlutterBluePlus.stopScan();
    await _scanSub?.cancel();
    _scanSub = null;
    if (_phase == BleConnectionPhase.scanning) {
      _emitPhase(_connectedDevice != null
          ? BleConnectionPhase.connected
          : BleConnectionPhase.idle);
    }
  }

  Future<OmiBleCodec> connect(BluetoothDevice device) async {
    await stopScan();
    await disconnect();
    _emitPhase(BleConnectionPhase.connecting);

    await device.connect(autoConnect: false, timeout: const Duration(seconds: 15));
    _connectedDevice = device;
    _assembler.reset();

    if (Platform.isAndroid) {
      try {
        // Larger BLE MTU reduces audio fragment overhead on Android GATT links.
        await device.requestMtu(517);
      } catch (_) {
        // Proceed with negotiated default MTU if peripheral declines.
      }
    }

    _connStateSub = device.connectionState.listen((BluetoothConnectionState state) {
      if (state == BluetoothConnectionState.disconnected) {
        _flushTrailingFrame();
        _connectedDevice = null;
        _emitPhase(BleConnectionPhase.disconnected);
      }
    });

    final List<BluetoothService> services = await device.discoverServices();
    BluetoothCharacteristic? audioStreamChar;
    BluetoothCharacteristic? codecChar;
    BluetoothCharacteristic? photoStreamChar;
    BluetoothCharacteristic? photoControlChar;
    BluetoothCharacteristic? batteryChar;

    for (final BluetoothService service in services) {
      final String serviceUuid = service.serviceUuid.str128.toLowerCase();
      if (serviceUuid == OmiBleProtocol.audioServiceUuid) {
        for (final BluetoothCharacteristic c in service.characteristics) {
          final String charUuid = c.characteristicUuid.str128.toLowerCase();
          if (charUuid == OmiBleProtocol.audioStreamCharUuid) {
            audioStreamChar = c;
          } else if (charUuid == OmiBleProtocol.audioCodecCharUuid) {
            codecChar = c;
          } else if (charUuid == OmiBleProtocol.photoStreamCharUuid) {
            photoStreamChar = c;
          } else if (charUuid == OmiBleProtocol.photoControlCharUuid) {
            photoControlChar = c;
          }
        }
      } else if (serviceUuid == OmiBleProtocol.batteryServiceUuid) {
        for (final BluetoothCharacteristic c in service.characteristics) {
          if (c.characteristicUuid.str128.toLowerCase() == OmiBleProtocol.batteryLevelCharUuid) {
            batteryChar = c;
          }
        }
      }
    }

    if (audioStreamChar == null) {
      await disconnect();
      throw StateError('Omi audio characteristic (${OmiBleProtocol.audioStreamCharUuid}) not found');
    }

    _activeCodec = OmiBleCodec.opus;
    if (codecChar != null) {
      final List<int> codecBytes = await codecChar.read();
      if (codecBytes.isNotEmpty) {
        try {
          _activeCodec = OmiBleCodec.fromId(codecBytes.first);
        } catch (_) {
          _activeCodec = OmiBleCodec.opus;
        }
      }
    }

    if (batteryChar != null) {
      await _bindBattery(batteryChar);
    }

    _photoControlChar = photoControlChar;
    _photoReassembler.reset();
    if (photoStreamChar != null) {
      await photoStreamChar.setNotifyValue(true);
      _photoCharSub = photoStreamChar.onValueReceived.listen((List<int> chunk) {
        final Uint8List? jpeg = _photoReassembler.acceptChunk(chunk);
        if (jpeg != null && !_photoFrameController.isClosed) {
          _photoFrameController.add(jpeg);
        }
      });
    }

    await audioStreamChar.setNotifyValue(true);
    _audioCharSub = audioStreamChar.onValueReceived.listen((List<int> packet) {
      final Uint8List? frame = _assembler.acceptNotification(packet);
      if (frame != null && frame.isNotEmpty) {
        _audioFrameController.add(frame);
      }
    });

    _emitPhase(BleConnectionPhase.connected);
    return _activeCodec;
  }

  /// Configures Omi Glass snapshot interval via characteristic 19b10006 (uint8 seconds; 0 disables).
  Future<void> setPhotoIntervalSeconds(int seconds) async {
    final BluetoothCharacteristic? control = _photoControlChar;
    if (control == null) {
      return;
    }
    await control.write(
      OmiPhotoReassembler.encodeSnapshotInterval(seconds),
      withoutResponse: false,
    );
  }

  Future<void> disconnect() async {
    _flushTrailingFrame();
    _photoReassembler.reset();
    await _audioCharSub?.cancel();
    await _photoCharSub?.cancel();
    await _batteryCharSub?.cancel();
    await _connStateSub?.cancel();
    _audioCharSub = null;
    _photoCharSub = null;
    _batteryCharSub = null;
    _connStateSub = null;
    _photoControlChar = null;

    final BluetoothDevice? current = _connectedDevice;
    _connectedDevice = null;
    if (current != null) {
      try {
        await current.disconnect();
      } catch (_) {
        // Ignore errors when peripheral has already dropped link.
      }
    }
    _emitPhase(BleConnectionPhase.disconnected);
  }

  Future<void> dispose() async {
    await stopScan();
    await disconnect();
    await _scanController.close();
    await _phaseController.close();
    await _audioFrameController.close();
    await _photoFrameController.close();
    await _batteryController.close();
  }

  Future<void> _bindBattery(BluetoothCharacteristic batteryChar) async {
    try {
      final List<int> initial = await batteryChar.read();
      if (initial.isNotEmpty) {
        _batteryLevel = initial.first.clamp(0, 100);
        _batteryController.add(_batteryLevel!);
      }
      if (batteryChar.properties.notify) {
        await batteryChar.setNotifyValue(true);
        _batteryCharSub = batteryChar.onValueReceived.listen((List<int> data) {
          if (data.isNotEmpty) {
            _batteryLevel = data.first.clamp(0, 100);
            _batteryController.add(_batteryLevel!);
          }
        });
      }
    } catch (_) {
      // Telemetry failure must never block audio streaming.
    }
  }

  void _flushTrailingFrame() {
    final Uint8List? tail = _assembler.flush();
    if (tail != null && tail.isNotEmpty && !_audioFrameController.isClosed) {
      _audioFrameController.add(tail);
    }
  }

  void _emitPhase(BleConnectionPhase next) {
    _phase = next;
    if (!_phaseController.isClosed) {
      _phaseController.add(next);
    }
  }
}
