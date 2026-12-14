import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:web_socket_channel/web_socket_channel.dart';

import 'audio_ring_buffer.dart';
import 'omi_api_client.dart';

enum RelayConnectionState {
  disconnected,
  connecting,
  connected,
  reconnecting,
}

class TranscriptLine {
  const TranscriptLine({
    required this.id,
    required this.speaker,
    required this.text,
    required this.startSec,
    required this.endSec,
  });

  final String id;
  final String speaker;
  final String text;
  final double startSec;
  final double endSec;
}

/// Streams live BLE audio frames to a self-hosted /v4/listen WebSocket endpoint with JWT auth.
/// Automatically buffers frames into [AudioRingBuffer] on disconnects and flushes them via
/// idempotent POST /v1/sync/audio upon reconnection.
class WsAudioRelay {
  WsAudioRelay({
    OmiApiClient? apiClient,
    AudioRingBuffer? ringBuffer,
  })  : _apiClient = apiClient ?? OmiApiClient(),
        _ringBuffer = ringBuffer ?? AudioRingBuffer();

  final OmiApiClient _apiClient;
  final AudioRingBuffer _ringBuffer;

  final StreamController<RelayConnectionState> _stateController =
      StreamController<RelayConnectionState>.broadcast();
  final StreamController<List<TranscriptLine>> _transcriptController =
      StreamController<List<TranscriptLine>>.broadcast();
  final StreamController<String> _eventController =
      StreamController<String>.broadcast();
  final StreamController<int> _bufferedBatchesController =
      StreamController<int>.broadcast();

  WebSocketChannel? _channel;
  StreamSubscription<dynamic>? _wsSub;
  Timer? _reconnectTimer;

  RelayConnectionState _state = RelayConnectionState.disconnected;
  bool _manualStop = false;
  bool _flushingOffline = false;
  int _reconnectAttempt = 0;

  String _serverUrl = '';
  String _jwtToken = '';
  String _deviceId = 'omi-mobile';
  String _language = 'zh';
  int _codecId = 20;
  String _codecWireName = 'opus';
  int _sampleRate = 16000;

  Stream<RelayConnectionState> get connectionState => _stateController.stream;
  Stream<List<TranscriptLine>> get transcripts => _transcriptController.stream;
  Stream<String> get events => _eventController.stream;
  Stream<int> get bufferedBatchCount => _bufferedBatchesController.stream;

  RelayConnectionState get currentState => _state;
  int get currentBufferedBatches => _ringBuffer.pendingBatchCount;

  Future<void> connect({
    required String serverUrl,
    required String jwtToken,
    required String deviceId,
    required String language,
    required int codecId,
    required String codecWireName,
    required int sampleRate,
  }) async {
    _manualStop = false;
    _serverUrl = serverUrl;
    _jwtToken = jwtToken;
    _deviceId = deviceId;
    _language = language;
    _codecId = codecId;
    _codecWireName = codecWireName;
    _sampleRate = sampleRate;
    _reconnectAttempt = 0;
    await _openSocket();
  }

  void sendAudioFrame(Uint8List frame) {
    if (frame.isEmpty) {
      return;
    }
    if (_state == RelayConnectionState.connected && _channel != null) {
      try {
        _channel!.sink.add(frame);
        return;
      } catch (_) {
        _scheduleReconnect();
      }
    }
    _ringBuffer.append(frame, codecId: _codecId, sampleRate: _sampleRate);
    _emitBufferedCount();
  }

  void requestFinalize() {
    if (_state == RelayConnectionState.connected && _channel != null) {
      _channel!.sink.add(jsonEncode(const <String, String>{'type': 'finalize'}));
    }
  }

  Future<void> disconnect() async {
    _manualStop = true;
    _reconnectTimer?.cancel();
    _reconnectTimer = null;
    await _wsSub?.cancel();
    _wsSub = null;
    await _channel?.sink.close();
    _channel = null;
    _emitState(RelayConnectionState.disconnected);
  }

  Future<void> dispose() async {
    await disconnect();
    _apiClient.close();
    await _stateController.close();
    await _transcriptController.close();
    await _eventController.close();
    await _bufferedBatchesController.close();
  }

  Future<void> _openSocket() async {
    if (_manualStop || _serverUrl.isEmpty || _jwtToken.isEmpty) {
      return;
    }
    _emitState(_reconnectAttempt == 0
        ? RelayConnectionState.connecting
        : RelayConnectionState.reconnecting);

    try {
      final Uri uri = OmiEndpointResolver.toListenWebSocketUri(
        _serverUrl,
        codecWireName: _codecWireName,
        sampleRate: _sampleRate,
        language: _language,
        deviceId: _deviceId,
        token: _jwtToken,
      );
      final WebSocketChannel channel = WebSocketChannel.connect(uri);
      await channel.ready;

      _channel = channel;
      _reconnectAttempt = 0;
      _emitState(RelayConnectionState.connected);

      _wsSub = channel.stream.listen(
        _handleServerMessage,
        onError: (_) => _scheduleReconnect(),
        onDone: () {
          if (!_manualStop) {
            _scheduleReconnect();
          }
        },
        cancelOnError: true,
      );

      unawaited(_flushOfflineRingBuffer());
    } catch (_) {
      _scheduleReconnect();
    }
  }

  void _handleServerMessage(dynamic message) {
    if (message is! String || message.isEmpty) {
      return;
    }
    try {
      final dynamic decoded = jsonDecode(message);
      if (decoded is List) {
        final List<TranscriptLine> lines = <TranscriptLine>[];
        for (final dynamic item in decoded) {
          if (item is Map<String, dynamic>) {
            final String text = (item['text'] as String? ?? '').trim();
            if (text.isNotEmpty) {
              lines.add(TranscriptLine(
                id: item['id'] as String? ?? '',
                speaker: item['speaker'] as String? ?? 'Speaker 0',
                text: text,
                startSec: (item['start'] as num?)?.toDouble() ?? 0.0,
                endSec: (item['end'] as num?)?.toDouble() ?? 0.0,
              ));
            }
          }
        }
        if (lines.isNotEmpty && !_transcriptController.isClosed) {
          _transcriptController.add(lines);
        }
      } else if (decoded is Map<String, dynamic>) {
        final String type = decoded['type'] as String? ?? '';
        if (type.isNotEmpty && !_eventController.isClosed) {
          final Object? convId = decoded['conversation_id'];
          _eventController.add(convId == null ? type : '$type (#$convId)');
        }
      }
    } catch (_) {
      // Ignore non-JSON control messages.
    }
  }

  Future<void> _flushOfflineRingBuffer() async {
    if (_flushingOffline) {
      return;
    }
    _flushingOffline = true;
    try {
      _ringBuffer.sealStagingBatch();
      while (!_manualStop) {
        final OfflineAudioBatch? next = _ringBuffer.peekNextBatch();
        if (next == null) {
          break;
        }
        final bool ok = await _apiClient.uploadOfflineBatch(
          serverUrl: _serverUrl,
          jwtToken: _jwtToken,
          deviceId: _deviceId,
          language: _language,
          batch: next,
        );
        if (!ok) {
          break;
        }
        _ringBuffer.acknowledgeBatch(next.sequenceId);
        _emitBufferedCount();
      }
    } catch (_) {
      // Keep remaining batches in ring buffer for the next reconnect sweep.
    } finally {
      _flushingOffline = false;
      _emitBufferedCount();
    }
  }

  void _scheduleReconnect() {
    if (_manualStop) {
      return;
    }
    _channel = null;
    _wsSub?.cancel();
    _wsSub = null;
    _emitState(RelayConnectionState.reconnecting);

    _reconnectAttempt++;
    final int backoffSec = (_reconnectAttempt * 2).clamp(2, 30);
    _reconnectTimer?.cancel();
    _reconnectTimer = Timer(Duration(seconds: backoffSec), () {
      unawaited(_openSocket());
    });
  }

  void _emitState(RelayConnectionState next) {
    _state = next;
    if (!_stateController.isClosed) {
      _stateController.add(next);
    }
  }

  void _emitBufferedCount() {
    if (!_bufferedBatchesController.isClosed) {
      _bufferedBatchesController.add(_ringBuffer.pendingBatchCount);
    }
  }
}
