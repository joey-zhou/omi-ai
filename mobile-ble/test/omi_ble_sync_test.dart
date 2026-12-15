import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:omi_ai_companion/ble/omi_ble_protocol.dart';
import 'package:omi_ai_companion/ble/omi_photo_reassembler.dart';
import 'package:omi_ai_companion/ble/virtual_omi_source.dart';
import 'package:omi_ai_companion/sync/audio_ring_buffer.dart';
import 'package:omi_ai_companion/sync/omi_api_client.dart';

void main() {
  group('Omi BLE protocol & offline sync core invariants', () {
    test('maps upstream BLE codec IDs 0/1/10/11/20 and rejects unknown IDs', () {
      expect(OmiBleCodec.fromId(0), OmiBleCodec.pcm16);
      expect(OmiBleCodec.fromId(1), OmiBleCodec.pcm8);
      expect(OmiBleCodec.fromId(10), OmiBleCodec.mulaw16);
      expect(OmiBleCodec.fromId(11), OmiBleCodec.mulaw8);
      expect(OmiBleCodec.fromId(20), OmiBleCodec.opus);
      expect(() => OmiBleCodec.fromId(99), throwsArgumentError);
    });

    test('reassembles multi-fragment BLE packets and discards corrupted gaps', () {
      final OmiBlePacketAssembler assembler = OmiBlePacketAssembler();

      // Packet 1 split into two sub-fragments (index 0 and 1).
      expect(assembler.acceptNotification(<int>[0x01, 0x00, 0x00, 10, 11]), isNull);
      expect(assembler.acceptNotification(<int>[0x01, 0x00, 0x01, 12, 13]), isNull);

      // Packet 2 starts -> emits completed Packet 1 payload.
      final Uint8List? pkt1 = assembler.acceptNotification(<int>[0x02, 0x00, 0x00, 20, 21]);
      expect(pkt1, orderedEquals(<int>[10, 11, 12, 13]));

      // Out-of-order continuation (index 3 instead of 1) drops corrupted Packet 2 cleanly.
      expect(assembler.acceptNotification(<int>[0x02, 0x00, 0x03, 99]), isNull);
      expect(assembler.flush(), isNull);

      // Next clean packet flushes cleanly on disconnect.
      expect(assembler.acceptNotification(<int>[0x03, 0x00, 0x00, 30, 31, 32]), isNull);
      expect(assembler.flush(), orderedEquals(<int>[30, 31, 32]));

      // Virtual Omi simulator notifications must round-trip cleanly through the same assembler.
      final Uint8List synthetic = Uint8List.fromList(List<int>.generate(400, (int i) => i & 0xFF));
      final List<Uint8List> fragments = VirtualOmiSource.fragmentAsBleNotifications(7, synthetic);
      expect(fragments.length, 3);
      for (final Uint8List pkt in fragments) {
        assembler.acceptNotification(pkt);
      }
      expect(assembler.flush(), orderedEquals(synthetic));
    });

    test('buffers offline chunks with bounded eviction and idempotent ACK removal', () {
      final AudioRingBuffer ring = AudioRingBuffer(maxBytes: 12, batchTargetBytes: 4);

      ring.append(Uint8List.fromList(<int>[1, 2, 3, 4]), codecId: 20, sampleRate: 16000);
      ring.append(Uint8List.fromList(<int>[5, 6, 7, 8]), codecId: 20, sampleRate: 16000);
      ring.append(Uint8List.fromList(<int>[9, 10, 11, 12]), codecId: 20, sampleRate: 16000);
      ring.append(Uint8List.fromList(<int>[13, 14, 15, 16]), codecId: 20, sampleRate: 16000);

      // Capacity is 12 bytes, so the oldest 4-byte batch must have been evicted.
      expect(ring.bufferedBytes, lessThanOrEqualTo(12));
      final OfflineAudioBatch? first = ring.peekNextBatch();
      expect(first, isNotNull);
      expect(first!.bytes, orderedEquals(<int>[5, 6, 7, 8]));

      // Repeated peek returns the same sequence ID until acknowledged.
      expect(ring.peekNextBatch()!.sequenceId, first.sequenceId);
      ring.acknowledgeBatch(first.sequenceId);
      expect(ring.peekNextBatch()!.bytes, orderedEquals(<int>[9, 10, 11, 12]));
    });

    test('normalizes self-hosted HTTP and WebSocket URLs to /v4/listen', () {
      expect(
        OmiEndpointResolver.toHttpBaseUri('ws://192.168.1.50:8080/v4/listen').toString(),
        'http://192.168.1.50:8080',
      );
      expect(
        OmiEndpointResolver.toHttpBaseUri('https://omi.home.lan/').toString(),
        'https://omi.home.lan',
      );

      final Uri wsUri = OmiEndpointResolver.toListenWebSocketUri(
        'https://omi.home.lan',
        codecWireName: 'opus',
        sampleRate: 16000,
        language: 'zh',
        deviceId: 'esp32-s3',
        token: 'jwt-abc',
      );
      expect(wsUri.scheme, 'wss');
      expect(wsUri.path, '/v4/listen');
      expect(wsUri.queryParameters['codec'], 'opus');
      expect(wsUri.queryParameters['token'], 'jwt-abc');
    });

    test('reassembles Omi Glass JPEG fragments with 2-byte sequence and 0xFF 0xFF EOF', () {
      expect(OmiPhotoReassembler.encodeSnapshotInterval(5), orderedEquals(<int>[0x05]));
      expect(OmiPhotoReassembler.encodeSnapshotInterval(0), orderedEquals(<int>[0x00]));
      expect(() => OmiPhotoReassembler.encodeSnapshotInterval(256), throwsRangeError);

      final OmiPhotoReassembler reassembler = OmiPhotoReassembler();
      // Valid 2-chunk JPEG starting with SOI (0xFF 0xD8) and ending with EOI (0xFF 0xD9).
      expect(reassembler.acceptChunk(<int>[0x00, 0x00, 0xFF, 0xD8, 0xFF, 0xE0]), isNull);
      expect(reassembler.acceptChunk(<int>[0x01, 0x00, 0x01, 0x02, 0xFF, 0xD9]), isNull);
      final Uint8List? frame1 = reassembler.acceptChunk(<int>[0xFF, 0xFF]);
      expect(frame1, orderedEquals(<int>[0xFF, 0xD8, 0xFF, 0xE0, 0x01, 0x02, 0xFF, 0xD9]));

      // Missing packet seq=1 corrupts frame2; EOF must return null instead of broken JPEG.
      expect(reassembler.acceptChunk(<int>[0x00, 0x00, 0xFF, 0xD8, 0xAA]), isNull);
      expect(reassembler.acceptChunk(<int>[0x02, 0x00, 0xBB, 0xFF, 0xD9]), isNull);
      expect(reassembler.acceptChunk(<int>[0xFF, 0xFF]), isNull);

      // Recovery on new seq=0 even if previous frame never received 0xFF 0xFF EOF.
      expect(reassembler.acceptChunk(<int>[0x00, 0x00, 0xFF, 0xD8, 0x11]), isNull);
      expect(reassembler.acceptChunk(<int>[0x00, 0x00, 0xFF, 0xD8, 0x22, 0xFF, 0xD9]), isNull);
      final Uint8List? recovered = reassembler.acceptChunk(<int>[0xFF, 0xFF]);
      expect(recovered, orderedEquals(<int>[0xFF, 0xD8, 0x22, 0xFF, 0xD9]));
    });
  });
}
