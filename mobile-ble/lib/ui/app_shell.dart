import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../ble/omi_ble_protocol.dart';
import '../ble/omi_gatt_client.dart';
import '../ble/virtual_omi_source.dart';
import '../service/foreground_keepalive_service.dart';
import '../storage/companion_settings.dart';
import '../sync/omi_api_client.dart';
import '../sync/ws_audio_relay.dart';
import 'ask_memory_tab.dart';
import 'conversation_detail_page.dart';
import 'conversations_tab.dart';
import 'device_tab.dart';
import 'profile_tab.dart';

/// Root 4-tab shell coordinating live BLE/virtual streaming, conversation history, RAG chat, and settings.
class OmiAppShell extends StatefulWidget {
  const OmiAppShell({super.key});

  @override
  State<OmiAppShell> createState() => _OmiAppShellState();
}

class _OmiAppShellState extends State<OmiAppShell> {
  final OmiGattClient _bleClient = OmiGattClient();
  final VirtualOmiSource _virtualSource = VirtualOmiSource();
  final OmiApiClient _apiClient = OmiApiClient();
  final WsAudioRelay _relay = WsAudioRelay();
  final ForegroundKeepAliveService _keepAlive = ForegroundKeepAliveService();

  int _tabIndex = 0;
  int _historyRefreshSignal = 0;

  CompanionSettings _settings = const CompanionSettings(
    serverUrl: CompanionSettings.defaultServerUrl,
    username: 'admin',
    displayName: '',
    jwtToken: '',
    language: 'zh',
  );

  List<DiscoveredOmiDevice> _devices = const <DiscoveredOmiDevice>[];
  final List<TranscriptLine> _transcripts = <TranscriptLine>[];
  BleConnectionPhase _blePhase = BleConnectionPhase.idle;
  bool _virtualConnected = false;
  RelayConnectionState _relayState = RelayConnectionState.disconnected;
  int? _batteryLevel;
  int _bufferedBatches = 0;
  String? _lastEventText;
  int? _lastCreatedConversationId;

  final List<StreamSubscription<dynamic>> _subs = <StreamSubscription<dynamic>>[];

  @override
  void initState() {
    super.initState();
    _keepAlive.init();
    _bindStreams();
    unawaited(_loadSettings());
  }

  void _bindStreams() {
    _subs.add(_bleClient.discoveredDevices.listen((List<DiscoveredOmiDevice> list) {
      if (mounted) {
        setState(() => _devices = list);
      }
    }));
    _subs.add(_bleClient.connectionPhase.listen((BleConnectionPhase phase) {
      if (mounted) {
        setState(() => _blePhase = phase);
      }
      if (phase == BleConnectionPhase.disconnected && !_virtualConnected) {
        unawaited(_keepAlive.stop());
      }
    }));
    _subs.add(_bleClient.batteryLevels.listen((int level) {
      if (mounted) {
        setState(() => _batteryLevel = level);
      }
    }));
    _subs.add(_bleClient.audioFrames.listen(_relay.sendAudioFrame));
    _subs.add(_bleClient.photoFrames.listen(_uploadCapturedPhoto));
    _subs.add(_virtualSource.audioFrames.listen(_relay.sendAudioFrame));
    _subs.add(_relay.connectionState.listen((RelayConnectionState state) {
      if (mounted) {
        setState(() => _relayState = state);
      }
    }));
    _subs.add(_relay.transcripts.listen((List<TranscriptLine> lines) {
      if (mounted) {
        setState(() => _transcripts.insertAll(0, lines.reversed));
      }
    }));
    _subs.add(_relay.events.listen(_handleServerEvent));
    _subs.add(_relay.bufferedBatchCount.listen((int count) {
      if (mounted) {
        setState(() => _bufferedBatches = count);
      }
    }));
  }

  void _handleServerEvent(String rawEvent) {
    if (!mounted) {
      return;
    }
    if (rawEvent.startsWith('memory_created')) {
      final RegExpMatch? match = RegExp(r'#(\d+)').firstMatch(rawEvent);
      final int? convId = match == null ? null : int.tryParse(match.group(1)!);
      setState(() {
        _lastCreatedConversationId = convId;
        _lastEventText = convId == null ? '已生成记忆并存入本地库' : '已归档至记忆库 #$convId';
        _historyRefreshSignal++;
      });
    } else if (rawEvent.startsWith('memory_processing_started')) {
      setState(() {
        _lastEventText = '正在抽取摘要与写入本地向量库…';
      });
    } else if (rawEvent.startsWith('session_ready')) {
      setState(() {
        _lastEventText = '音频通道已就绪，开始实时转写';
      });
    }
  }

  Future<void> _uploadCapturedPhoto(List<int> jpegBytes) async {
    if (!_settings.isAuthenticated || jpegBytes.isEmpty) {
      return;
    }
    try {
      await _apiClient.uploadVisionFrame(
        serverUrl: _settings.serverUrl,
        jwtToken: _settings.jwtToken,
        deviceId: _bleClient.connectedDeviceId ?? 'omi-glass',
        jpegBytes: jpegBytes,
        conversationId: _lastCreatedConversationId,
      );
    } catch (_) {
      // Vision upload failures must never disrupt live audio streaming.
    }
  }

  Future<void> _loadSettings() async {
    final CompanionSettings loaded = await CompanionSettings.load();
    if (mounted) {
      setState(() => _settings = loaded);
    }
  }

  Future<void> _startScan() async {
    try {
      await _bleClient.startScan();
    } catch (ex) {
      _showSnack('蓝牙扫描未启动，可使用「模拟录制」体验完整链路');
    }
  }

  Future<void> _connectHardware(DiscoveredOmiDevice device) async {
    if (!_settings.isAuthenticated) {
      _showSnack('请先在「我的」登录私有服务器');
      setState(() => _tabIndex = 3);
      return;
    }
    try {
      _virtualSource.stop();
      final OmiBleCodec codec = await _bleClient.connect(device.device);
      await _keepAlive.start(deviceName: device.name);
      await _relay.connect(
        serverUrl: _settings.serverUrl,
        jwtToken: _settings.jwtToken,
        deviceId: device.id,
        language: _settings.language,
        codecId: codec.id,
        codecWireName: codec.wireName,
        sampleRate: codec.sampleRate,
      );
      if (mounted) {
        setState(() {
          _virtualConnected = false;
          _lastCreatedConversationId = null;
        });
      }
    } catch (ex) {
      await _keepAlive.stop();
      _showSnack('连接失败：$ex');
    }
  }

  Future<void> _startSimulation() async {
    if (!_settings.isAuthenticated) {
      _showSnack('请先在「我的」登录私有服务器');
      setState(() => _tabIndex = 3);
      return;
    }
    try {
      await _bleClient.stopScan();
      await _bleClient.disconnect();
      await _keepAlive.start(deviceName: VirtualOmiSource.deviceName);
      await _relay.connect(
        serverUrl: _settings.serverUrl,
        jwtToken: _settings.jwtToken,
        deviceId: VirtualOmiSource.deviceId,
        language: _settings.language,
        codecId: _virtualSource.codec.id,
        codecWireName: _virtualSource.codec.wireName,
        sampleRate: _virtualSource.codec.sampleRate,
      );
      _virtualSource.start();
      if (mounted) {
        setState(() {
          _virtualConnected = true;
          _batteryLevel = 94;
          _lastCreatedConversationId = null;
        });
      }
    } catch (ex) {
      await _keepAlive.stop();
      _showSnack('启动模拟失败：$ex');
    }
  }

  Future<void> _disconnectAll() async {
    _virtualSource.stop();
    await _bleClient.disconnect();
    await _relay.disconnect();
    await _keepAlive.stop();
    if (mounted) {
      setState(() {
        _virtualConnected = false;
        _historyRefreshSignal++;
      });
    }
  }

  void _openConversation(int conversationId) {
    if (!_settings.isAuthenticated) {
      return;
    }
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => ConversationDetailPage(
          serverUrl: _settings.serverUrl,
          jwtToken: _settings.jwtToken,
          conversationId: conversationId,
        ),
      ),
    );
  }

  void _showSnack(String message) {
    if (!mounted) {
      return;
    }
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(message),
        behavior: SnackBarBehavior.floating,
      ),
    );
  }

  @override
  void dispose() {
    for (final StreamSubscription<dynamic> sub in _subs) {
      unawaited(sub.cancel());
    }
    unawaited(_bleClient.dispose());
    unawaited(_virtualSource.dispose());
    _apiClient.close();
    unawaited(_relay.dispose());
    unawaited(_keepAlive.stop());
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final String deviceLabel = _virtualConnected
        ? '虚拟 Omi 硬件'
        : (_bleClient.connectedDeviceName?.isNotEmpty == true
            ? _bleClient.connectedDeviceName!
            : 'Omi Wearable');
    final String codecLabel = _virtualConnected
        ? _virtualSource.codec.wireName.toUpperCase()
        : _bleClient.activeCodec.wireName.toUpperCase();

    return Scaffold(
      body: IndexedStack(
        index: _tabIndex,
        children: <Widget>[
          DeviceTab(
            isAuthenticated: _settings.isAuthenticated,
            serverUrl: _settings.serverUrl,
            blePhase: _blePhase,
            virtualConnected: _virtualConnected,
            connectedDeviceLabel: deviceLabel,
            codecLabel: codecLabel,
            relayState: _relayState,
            batteryLevel: _batteryLevel,
            bufferedBatches: _bufferedBatches,
            lastEventText: _lastEventText,
            lastCreatedConversationId: _lastCreatedConversationId,
            devices: _devices,
            transcripts: _transcripts,
            onStartScan: _startScan,
            onStopScan: _bleClient.stopScan,
            onConnectDevice: _connectHardware,
            onStartSimulation: _startSimulation,
            onDisconnect: _disconnectAll,
            onSaveNow: _relay.requestFinalize,
            onOpenConversation: _openConversation,
            onGoLogin: () => setState(() => _tabIndex = 3),
          ),
          ConversationsTab(
            settings: _settings,
            refreshSignal: _historyRefreshSignal,
            onOpenConversation: _openConversation,
            onGoLogin: () => setState(() => _tabIndex = 3),
          ),
          AskMemoryTab(
            settings: _settings,
            onOpenConversation: _openConversation,
            onGoLogin: () => setState(() => _tabIndex = 3),
          ),
          ProfileTab(
            settings: _settings,
            bufferedBatches: _bufferedBatches,
            onSettingsChanged: (CompanionSettings updated) {
              setState(() {
                _settings = updated;
                _historyRefreshSignal++;
              });
            },
          ),
        ],
      ),
      bottomNavigationBar: NavigationBar(
        selectedIndex: _tabIndex,
        onDestinationSelected: (int idx) {
          setState(() {
            _tabIndex = idx;
            if (idx == 1) {
              _historyRefreshSignal++;
            }
          });
        },
        destinations: const <NavigationDestination>[
          NavigationDestination(
            icon: Icon(Icons.graphic_eq_outlined),
            selectedIcon: Icon(Icons.graphic_eq_rounded),
            label: '设备',
          ),
          NavigationDestination(
            icon: Icon(Icons.article_outlined),
            selectedIcon: Icon(Icons.article_rounded),
            label: '记录',
          ),
          NavigationDestination(
            icon: Icon(Icons.auto_awesome_outlined),
            selectedIcon: Icon(Icons.auto_awesome_rounded),
            label: '问记忆',
          ),
          NavigationDestination(
            icon: Icon(Icons.person_outline_rounded),
            selectedIcon: Icon(Icons.person_rounded),
            label: '我的',
          ),
        ],
      ),
    );
  }
}
