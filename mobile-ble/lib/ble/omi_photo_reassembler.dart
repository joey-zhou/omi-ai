import 'dart:typed_data';

/// Reassembles fragmented JPEG photo notifications from Omi Glass BLE characteristic 19b10005
/// and encodes snapshot interval commands for characteristic 19b10006.
///
/// Upstream framing contract:
/// - Bytes 0..1: 2-byte little-endian packet sequence index (0, 1, 2, ...)
/// - Bytes 2..N: binary JPEG slice
/// - Terminal packet starting with 0xFF 0xFF marks end-of-frame.
class OmiPhotoReassembler {
  OmiPhotoReassembler({this.maxFrameBytes = 2 * 1024 * 1024});

  static const int headerBytes = 2;
  static const int eofMarker = 0xFFFF;

  final int maxFrameBytes;
  final BytesBuilder _buffer = BytesBuilder(copy: false);

  int _expectedSeq = 0;
  bool _receiving = false;
  bool _corrupted = false;

  /// Encodes the Omi Glass snapshot interval (uint8 seconds; 0 disables periodic snapshots).
  static Uint8List encodeSnapshotInterval(int seconds) {
    if (seconds < 0 || seconds > 255) {
      throw RangeError.range(seconds, 0, 255, 'seconds', 'Snapshot interval must fit in uint8');
    }
    return Uint8List.fromList(<int>[seconds]);
  }

  /// Accepts one BLE notification from 19b10005 and returns a complete JPEG frame when EOF arrives.
  Uint8List? acceptChunk(List<int> packet) {
    if (packet.length < headerBytes) {
      return null;
    }
    final int seq = (packet[0] & 0xFF) | ((packet[1] & 0xFF) << 8);

    // 0xFF 0xFF terminal packet signals frame completion.
    if (seq == eofMarker) {
      if (!_receiving || _corrupted || _buffer.isEmpty) {
        reset();
        return null;
      }
      final Uint8List jpeg = _buffer.takeBytes();
      reset();
      // Validate JPEG Start-Of-Image (0xFF 0xD8) to avoid uploading malformed fragments.
      if (jpeg.length < 4 || jpeg[0] != 0xFF || jpeg[1] != 0xD8) {
        return null;
      }
      return jpeg;
    }

    if (packet.length == headerBytes) {
      return null;
    }
    final List<int> slice = packet.sublist(headerBytes);

    // Sequence 0 always begins a fresh frame (recovering cleanly if the prior EOF was lost).
    if (seq == 0) {
      reset();
      _receiving = true;
      _expectedSeq = 1;
      _buffer.add(slice);
      return null;
    }

    if (!_receiving || _corrupted) {
      return null;
    }

    if (seq != _expectedSeq) {
      // Missing or out-of-order chunk: mark frame corrupted until next seq=0 frame starts.
      _corrupted = true;
      _buffer.clear();
      return null;
    }

    if (_buffer.length + slice.length > maxFrameBytes) {
      _corrupted = true;
      _buffer.clear();
      return null;
    }

    _buffer.add(slice);
    _expectedSeq++;
    return null;
  }

  void reset() {
    _buffer.clear();
    _expectedSeq = 0;
    _receiving = false;
    _corrupted = false;
  }
}
