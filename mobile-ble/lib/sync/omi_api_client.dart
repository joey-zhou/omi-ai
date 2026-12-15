import 'dart:convert';

import 'package:http/http.dart' as http;

import 'audio_ring_buffer.dart';

class LoginResponse {
  const LoginResponse({
    required this.token,
    required this.userId,
    required this.username,
    required this.displayName,
  });

  final String token;
  final int userId;
  final String username;
  final String displayName;
}

class HealthCheckResult {
  const HealthCheckResult({
    required this.healthy,
    required this.latencyMs,
    required this.message,
  });

  final bool healthy;
  final int latencyMs;
  final String message;
}

class ConversationItem {
  const ConversationItem({
    required this.id,
    required this.title,
    required this.summary,
    required this.source,
    required this.language,
    required this.status,
    required this.durationMs,
    required this.startedAt,
  });

  final int id;
  final String title;
  final String summary;
  final String source;
  final String language;
  final String status;
  final int durationMs;
  final DateTime? startedAt;

  factory ConversationItem.fromJson(Map<String, dynamic> json) {
    final String? rawStarted = json['startedAt'] as String?;
    return ConversationItem(
      id: (json['id'] as num).toInt(),
      title: (json['title'] as String? ?? '').trim(),
      summary: (json['summary'] as String? ?? '').trim(),
      source: json['source'] as String? ?? 'omi_ble',
      language: json['language'] as String? ?? 'zh',
      status: json['status'] as String? ?? 'COMPLETED',
      durationMs: (json['durationMs'] as num?)?.toInt() ?? 0,
      startedAt: rawStarted == null ? null : DateTime.tryParse(rawStarted)?.toLocal(),
    );
  }
}

class SegmentItem {
  const SegmentItem({
    required this.id,
    required this.speakerLabel,
    required this.text,
    required this.startMs,
    required this.endMs,
  });

  final int id;
  final String speakerLabel;
  final String text;
  final int startMs;
  final int endMs;

  factory SegmentItem.fromJson(Map<String, dynamic> json) {
    return SegmentItem(
      id: (json['id'] as num?)?.toInt() ?? 0,
      speakerLabel: json['speakerLabel'] as String? ?? 'Speaker 0',
      text: json['text'] as String? ?? '',
      startMs: (json['startMs'] as num?)?.toInt() ?? 0,
      endMs: (json['endMs'] as num?)?.toInt() ?? 0,
    );
  }
}

class ActionTaskItem {
  const ActionTaskItem({
    required this.id,
    required this.description,
    required this.completed,
  });

  final int id;
  final String description;
  final bool completed;

  factory ActionTaskItem.fromJson(Map<String, dynamic> json) {
    return ActionTaskItem(
      id: (json['id'] as num?)?.toInt() ?? 0,
      description: json['description'] as String? ?? '',
      completed: json['completed'] as bool? ?? false,
    );
  }
}

class ConversationDetailData {
  const ConversationDetailData({
    required this.conversation,
    required this.segments,
    required this.actionItems,
  });

  final ConversationItem conversation;
  final List<SegmentItem> segments;
  final List<ActionTaskItem> actionItems;

  factory ConversationDetailData.fromJson(Map<String, dynamic> json) {
    final List<dynamic> rawSegments = json['segments'] as List<dynamic>? ?? <dynamic>[];
    final List<dynamic> rawActions = json['actionItems'] as List<dynamic>? ?? <dynamic>[];
    return ConversationDetailData(
      conversation: ConversationItem.fromJson(json['conversation'] as Map<String, dynamic>),
      segments: rawSegments
          .map((dynamic e) => SegmentItem.fromJson(e as Map<String, dynamic>))
          .toList(),
      actionItems: rawActions
          .map((dynamic e) => ActionTaskItem.fromJson(e as Map<String, dynamic>))
          .toList(),
    );
  }
}

class MemorySnippet {
  const MemorySnippet({
    required this.conversationId,
    required this.speakerLabel,
    required this.text,
    required this.score,
  });

  final int conversationId;
  final String speakerLabel;
  final String text;
  final double score;

  factory MemorySnippet.fromJson(Map<String, dynamic> json) {
    return MemorySnippet(
      conversationId: (json['conversationId'] as num?)?.toInt() ?? 0,
      speakerLabel: json['speakerLabel'] as String? ?? 'Speaker 0',
      text: json['text'] as String? ?? '',
      score: (json['score'] as num?)?.toDouble() ?? 0.0,
    );
  }
}

class ChatAskResponse {
  const ChatAskResponse({
    required this.answer,
    required this.provider,
    required this.matches,
  });

  final String answer;
  final String provider;
  final List<MemorySnippet> matches;

  factory ChatAskResponse.fromJson(Map<String, dynamic> json) {
    final List<dynamic> rawMatches = json['matches'] as List<dynamic>? ?? <dynamic>[];
    return ChatAskResponse(
      answer: json['answer'] as String? ?? '',
      provider: json['provider'] as String? ?? 'local',
      matches: rawMatches
          .map((dynamic e) => MemorySnippet.fromJson(e as Map<String, dynamic>))
          .toList(),
    );
  }
}

/// Normalizes user-entered self-hosted URLs (http/https/ws/wss) into consistent REST & WS endpoints.
abstract final class OmiEndpointResolver {
  static Uri toHttpBaseUri(String rawUrl) {
    String trimmed = rawUrl.trim();
    if (trimmed.isEmpty) {
      throw ArgumentError('Server URL must not be empty');
    }
    if (!trimmed.contains('://')) {
      trimmed = 'http://$trimmed';
    }
    final Uri uri = Uri.parse(trimmed);
    final String scheme = switch (uri.scheme.toLowerCase()) {
      'ws' => 'http',
      'wss' => 'https',
      'http' || 'https' => uri.scheme.toLowerCase(),
      _ => throw ArgumentError('Unsupported URL scheme: ${uri.scheme}'),
    };
    String path = uri.path;
    if (path.endsWith('/v4/listen')) {
      path = path.substring(0, path.length - '/v4/listen'.length);
    }
    while (path.endsWith('/')) {
      path = path.substring(0, path.length - 1);
    }
    return uri.replace(scheme: scheme, path: path, query: null, fragment: null);
  }

  static Uri toListenWebSocketUri(
    String rawUrl, {
    required String codecWireName,
    required int sampleRate,
    required String language,
    required String deviceId,
    required String token,
  }) {
    final Uri httpBase = toHttpBaseUri(rawUrl);
    final String wsScheme = httpBase.scheme == 'https' ? 'wss' : 'ws';
    final String listenPath = '${httpBase.path}/v4/listen';
    return httpBase.replace(
      scheme: wsScheme,
      path: listenPath,
      queryParameters: <String, String>{
        'source': 'mobile',
        'channels': '1',
        'codec': codecWireName,
        'sample_rate': sampleRate.toString(),
        'language': language,
        'device_id': deviceId,
        'token': token,
      },
    );
  }
}

/// Self-hosted HTTP client for local JWT auth, conversation history, Qdrant RAG Q&A, and offline sync.
class OmiApiClient {
  OmiApiClient({http.Client? httpClient}) : _http = httpClient ?? http.Client();

  final http.Client _http;

  /// Converts raw transport/socket exceptions into concise Chinese user-facing copy.
  static String friendlyError(Object ex) {
    final String raw = ex.toString();
    final String lower = raw.toLowerCase();
    if (lower.contains('connection refused') ||
        lower.contains('socketexception') ||
        lower.contains('failed host lookup') ||
        lower.contains('network is unreachable') ||
        lower.contains('clientexception')) {
      return '无法连接到私有服务器，请确认后端已启动且地址可达';
    }
    if (lower.contains('timeoutexception') || lower.contains('timed out')) {
      return '连接服务器超时，请检查网络或服务状态';
    }
    if (raw.contains('HTTP 401')) {
      return '登录已过期，请前往「我的」重新登录';
    }
    return raw.replaceFirst('Bad state: ', '');
  }

  Future<HealthCheckResult> checkHealth(String serverUrl) async {
    final Stopwatch sw = Stopwatch()..start();
    try {
      final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
      final Uri uri = base.replace(path: '${base.path}/actuator/health');
      final http.Response response = await _http.get(uri).timeout(const Duration(seconds: 6));
      sw.stop();
      if (response.statusCode == 200) {
        final Map<String, dynamic> body = jsonDecode(response.body) as Map<String, dynamic>;
        final bool up = (body['status'] as String?)?.toUpperCase() == 'UP';
        return HealthCheckResult(
          healthy: up,
          latencyMs: sw.elapsedMilliseconds,
          message: up ? '连接正常 (${sw.elapsedMilliseconds}ms)' : '服务异常',
        );
      }
      return HealthCheckResult(
        healthy: false,
        latencyMs: sw.elapsedMilliseconds,
        message: '服务返回 HTTP ${response.statusCode}',
      );
    } catch (ex) {
      sw.stop();
      return HealthCheckResult(
        healthy: false,
        latencyMs: sw.elapsedMilliseconds,
        message: '无法连接服务器',
      );
    }
  }

  Future<LoginResponse> login({
    required String serverUrl,
    required String username,
    required String password,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri loginUri = base.replace(path: '${base.path}/api/auth/login');
    final http.Response response = await _http
        .post(
          loginUri,
          headers: const <String, String>{'Content-Type': 'application/json'},
          body: jsonEncode(<String, String>{
            'username': username.trim(),
            'password': password,
          }),
        )
        .timeout(const Duration(seconds: 10));

    if (response.statusCode != 200) {
      throw StateError('账号或密码错误 (HTTP ${response.statusCode})');
    }
    return _parseLoginBody(response.body);
  }

  Future<LoginResponse> register({
    required String serverUrl,
    required String username,
    required String password,
    required String displayName,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri uri = base.replace(path: '${base.path}/api/auth/register');
    final http.Response response = await _http
        .post(
          uri,
          headers: const <String, String>{'Content-Type': 'application/json'},
          body: jsonEncode(<String, String>{
            'username': username.trim(),
            'password': password,
            'displayName': displayName.trim(),
          }),
        )
        .timeout(const Duration(seconds: 10));

    if (response.statusCode != 200) {
      throw StateError('注册失败 (HTTP ${response.statusCode})');
    }
    return _parseLoginBody(response.body);
  }

  Future<List<ConversationItem>> listConversations({
    required String serverUrl,
    required String jwtToken,
    int limit = 30,
    int offset = 0,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri uri = base.replace(
      path: '${base.path}/v1/conversations',
      queryParameters: <String, String>{
        'limit': limit.toString(),
        'offset': offset.toString(),
      },
    );
    final http.Response response = await _http
        .get(uri, headers: _authHeaders(jwtToken))
        .timeout(const Duration(seconds: 10));
    if (response.statusCode != 200) {
      throw StateError('加载对话列表失败 (HTTP ${response.statusCode})');
    }
    final List<dynamic> list = jsonDecode(response.body) as List<dynamic>;
    return list
        .map((dynamic e) => ConversationItem.fromJson(e as Map<String, dynamic>))
        .toList();
  }

  Future<ConversationDetailData> getConversationDetail({
    required String serverUrl,
    required String jwtToken,
    required int conversationId,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri uri = base.replace(path: '${base.path}/v1/conversations/$conversationId');
    final http.Response response = await _http
        .get(uri, headers: _authHeaders(jwtToken))
        .timeout(const Duration(seconds: 10));
    if (response.statusCode != 200) {
      throw StateError('加载对话详情失败 (HTTP ${response.statusCode})');
    }
    return ConversationDetailData.fromJson(jsonDecode(response.body) as Map<String, dynamic>);
  }

  Future<List<MemorySnippet>> searchMemories({
    required String serverUrl,
    required String jwtToken,
    required String query,
    int limit = 15,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri uri = base.replace(
      path: '${base.path}/v1/memories',
      queryParameters: <String, String>{
        if (query.trim().isNotEmpty) 'q': query.trim(),
        'limit': limit.toString(),
      },
    );
    final http.Response response = await _http
        .get(uri, headers: _authHeaders(jwtToken))
        .timeout(const Duration(seconds: 10));
    if (response.statusCode != 200) {
      throw StateError('检索记忆失败 (HTTP ${response.statusCode})');
    }
    final List<dynamic> list = jsonDecode(response.body) as List<dynamic>;
    return list
        .map((dynamic e) => MemorySnippet.fromJson(e as Map<String, dynamic>))
        .toList();
  }

  Future<ChatAskResponse> askMemories({
    required String serverUrl,
    required String jwtToken,
    required String question,
    int limit = 5,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri uri = base.replace(path: '${base.path}/v1/chat/ask');
    final http.Response response = await _http
        .post(
          uri,
          headers: <String, String>{
            'Content-Type': 'application/json',
            ..._authHeaders(jwtToken),
          },
          body: jsonEncode(<String, Object>{
            'question': question.trim(),
            'limit': limit,
          }),
        )
        .timeout(const Duration(seconds: 25));
    if (response.statusCode != 200) {
      throw StateError('记忆问答失败 (HTTP ${response.statusCode})');
    }
    return ChatAskResponse.fromJson(jsonDecode(response.body) as Map<String, dynamic>);
  }

  Future<bool> uploadOfflineBatch({
    required String serverUrl,
    required String jwtToken,
    required String deviceId,
    required String language,
    required OfflineAudioBatch batch,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri syncUri = base.replace(path: '${base.path}/v1/sync/audio');
    final http.Response response = await _http
        .post(
          syncUri,
          headers: <String, String>{
            'Content-Type': 'application/json',
            ..._authHeaders(jwtToken),
          },
          body: jsonEncode(<String, Object>{
            'device_id': deviceId,
            'sequence_id': batch.sequenceId,
            'codec_id': batch.codecId,
            'sample_rate': batch.sampleRate,
            'language': language,
            'audio_base64': base64Encode(batch.bytes),
          }),
        )
        .timeout(const Duration(seconds: 20));
    return response.statusCode >= 200 && response.statusCode < 300;
  }

  Future<bool> uploadVisionFrame({
    required String serverUrl,
    required String jwtToken,
    required String deviceId,
    required List<int> jpegBytes,
    int? conversationId,
    String? caption,
  }) async {
    final Uri base = OmiEndpointResolver.toHttpBaseUri(serverUrl);
    final Uri uri = base.replace(path: '${base.path}/v1/vision/frames');
    final Map<String, Object> body = <String, Object>{
      'device_id': deviceId,
      'captured_at_ms': DateTime.now().millisecondsSinceEpoch,
      'image_base64': base64Encode(jpegBytes),
      if (conversationId != null) 'conversation_id': conversationId,
      if (caption != null && caption.isNotEmpty) 'caption': caption,
    };
    final http.Response response = await _http
        .post(
          uri,
          headers: <String, String>{
            'Content-Type': 'application/json',
            ..._authHeaders(jwtToken),
          },
          body: jsonEncode(body),
        )
        .timeout(const Duration(seconds: 20));
    return response.statusCode >= 200 && response.statusCode < 300;
  }

  void close() {
    _http.close();
  }

  Map<String, String> _authHeaders(String jwtToken) => <String, String>{
        'Authorization': 'Bearer $jwtToken',
        'Accept': 'application/json',
      };

  LoginResponse _parseLoginBody(String rawBody) {
    final Map<String, dynamic> body = jsonDecode(rawBody) as Map<String, dynamic>;
    final Map<String, dynamic> user = body['user'] as Map<String, dynamic>;
    return LoginResponse(
      token: body['token'] as String,
      userId: (user['userId'] as num).toInt(),
      username: user['username'] as String,
      displayName: (user['displayName'] as String?) ?? (user['username'] as String),
    );
  }
}
