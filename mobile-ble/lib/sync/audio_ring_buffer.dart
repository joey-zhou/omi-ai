import 'dart:collection';
import 'dart:typed_data';

class OfflineAudioBatch {
  const OfflineAudioBatch({
    required this.sequenceId,
    required this.codecId,
    required this.sampleRate,
    required this.bytes,
  });

  final String sequenceId;
  final int codecId;
  final int sampleRate;
  final Uint8List bytes;
}

/// Bounded in-memory ring buffer storing offline audio chunks during temporary network drops.
/// Each flushed batch receives a deterministic sequence ID for idempotent POST /v1/sync/audio retries.
class AudioRingBuffer {
  AudioRingBuffer({
    this.maxBytes = 2 * 1024 * 1024,
    this.batchTargetBytes = 32 * 1024,
  });

  final int maxBytes;
  final int batchTargetBytes;

  final ListQueue<OfflineAudioBatch> _pendingBatches = ListQueue<OfflineAudioBatch>();
  final BytesBuilder _staging = BytesBuilder(copy: false);

  int _totalStoredBytes = 0;
  int _stagingCodecId = 20;
  int _stagingSampleRate = 16000;
  int _sequenceCounter = 0;

  int get pendingBatchCount => _pendingBatches.length + (_staging.isEmpty ? 0 : 1);
  int get bufferedBytes => _totalStoredBytes + _staging.length;

  void append(Uint8List frame, {required int codecId, required int sampleRate}) {
    if (frame.isEmpty) {
      return;
    }
    if (_staging.isNotEmpty &&
        (_stagingCodecId != codecId || _stagingSampleRate != sampleRate)) {
      sealStagingBatch();
    }
    _stagingCodecId = codecId;
    _stagingSampleRate = sampleRate;
    _staging.add(frame);

    if (_staging.length >= batchTargetBytes) {
      sealStagingBatch();
    }
    _evictIfOverCapacity();
  }

  /// Seals any partially filled staging buffer into a retryable batch ready for upload.
  void sealStagingBatch() {
    if (_staging.isEmpty) {
      return;
    }
    final Uint8List payload = _staging.takeBytes();
    _sequenceCounter++;
    final String seqId =
        'offline-${DateTime.now().millisecondsSinceEpoch}-$_sequenceCounter';
    _pendingBatches.addLast(OfflineAudioBatch(
      sequenceId: seqId,
      codecId: _stagingCodecId,
      sampleRate: _stagingSampleRate,
      bytes: payload,
    ));
    _totalStoredBytes += payload.length;
    _evictIfOverCapacity();
  }

  OfflineAudioBatch? peekNextBatch() {
    if (_pendingBatches.isEmpty && _staging.isNotEmpty) {
      sealStagingBatch();
    }
    return _pendingBatches.isEmpty ? null : _pendingBatches.first;
  }

  void acknowledgeBatch(String sequenceId) {
    if (_pendingBatches.isNotEmpty && _pendingBatches.first.sequenceId == sequenceId) {
      final OfflineAudioBatch removed = _pendingBatches.removeFirst();
      _totalStoredBytes -= removed.bytes.length;
    }
  }

  void clear() {
    _pendingBatches.clear();
    _staging.clear();
    _totalStoredBytes = 0;
  }

  void _evictIfOverCapacity() {
    while ((_totalStoredBytes + _staging.length) > maxBytes &&
        _pendingBatches.isNotEmpty) {
      final OfflineAudioBatch dropped = _pendingBatches.removeFirst();
      _totalStoredBytes -= dropped.bytes.length;
    }
  }
}
