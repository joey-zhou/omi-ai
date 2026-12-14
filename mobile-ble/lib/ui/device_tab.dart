import 'package:material_ui/material_ui.dart';

import '../ble/omi_gatt_client.dart';
import '../sync/ws_audio_relay.dart';
import 'app_theme.dart';
import 'live_waveform.dart';

/// Tab 1: Modern wearable device hero card, BLE scan sheet, no-hardware simulation, and live timeline captions.
class DeviceTab extends StatelessWidget {
  const DeviceTab({
    super.key,
    required this.isAuthenticated,
    required this.serverUrl,
    required this.blePhase,
    required this.virtualConnected,
    required this.connectedDeviceLabel,
    required this.codecLabel,
    required this.relayState,
    required this.batteryLevel,
    required this.bufferedBatches,
    required this.lastEventText,
    required this.lastCreatedConversationId,
    required this.devices,
    required this.transcripts,
    required this.onStartScan,
    required this.onStopScan,
    required this.onConnectDevice,
    required this.onStartSimulation,
    required this.onDisconnect,
    required this.onSaveNow,
    required this.onOpenConversation,
    required this.onGoLogin,
  });

  final bool isAuthenticated;
  final String serverUrl;
  final BleConnectionPhase blePhase;
  final bool virtualConnected;
  final String connectedDeviceLabel;
  final String codecLabel;
  final RelayConnectionState relayState;
  final int? batteryLevel;
  final int bufferedBatches;
  final String? lastEventText;
  final int? lastCreatedConversationId;
  final List<DiscoveredOmiDevice> devices;
  final List<TranscriptLine> transcripts;

  final Future<void> Function() onStartScan;
  final Future<void> Function() onStopScan;
  final Future<void> Function(DiscoveredOmiDevice device) onConnectDevice;
  final Future<void> Function() onStartSimulation;
  final Future<void> Function() onDisconnect;
  final VoidCallback onSaveNow;
  final void Function(int conversationId) onOpenConversation;
  final VoidCallback onGoLogin;

  bool get _isConnected => blePhase == BleConnectionPhase.connected || virtualConnected;
  bool get _isScanning => blePhase == BleConnectionPhase.scanning;

  String _relayLabel() {
    return switch (relayState) {
      RelayConnectionState.connected => '实时通道在线',
      RelayConnectionState.connecting => '通道连接中',
      RelayConnectionState.reconnecting => '断线重连中',
      RelayConnectionState.disconnected => '未连接',
    };
  }

  void _openScanSheet(BuildContext context) {
    onStartScan();
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: OmiTheme.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (BuildContext ctx) {
        return Padding(
          padding: const EdgeInsets.fromLTRB(20, 14, 20, 28),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Center(
                child: Container(
                  width: 38,
                  height: 4,
                  decoration: BoxDecoration(
                    color: OmiTheme.divider,
                    borderRadius: BorderRadius.circular(2),
                  ),
                ),
              ),
              const SizedBox(height: 16),
              Row(
                children: <Widget>[
                  const Text(
                    '扫描附近 Omi 硬件',
                    style: TextStyle(
                      fontSize: 18,
                      fontWeight: FontWeight.w700,
                      color: OmiTheme.textPrimary,
                    ),
                  ),
                  const Spacer(),
                  TextButton(
                    onPressed: () {
                      onStopScan();
                      Navigator.of(ctx).pop();
                    },
                    child: const Text('关闭'),
                  ),
                ],
              ),
              const SizedBox(height: 8),
              if (devices.isEmpty)
                Container(
                  padding: const EdgeInsets.symmetric(vertical: 28, horizontal: 16),
                  decoration: BoxDecoration(
                    color: OmiTheme.canvas,
                    borderRadius: BorderRadius.circular(16),
                  ),
                  child: Column(
                    children: <Widget>[
                      const SizedBox(
                        width: 24,
                        height: 24,
                        child: CircularProgressIndicator(strokeWidth: 2.5),
                      ),
                      const SizedBox(height: 12),
                      const Text(
                        '正在搜索 Omi Pendant / ESP32-S3 设备…',
                        style: TextStyle(fontSize: 14, color: OmiTheme.textSecondary),
                      ),
                      const SizedBox(height: 14),
                      OutlinedButton.icon(
                        onPressed: () {
                          onStopScan();
                          Navigator.of(ctx).pop();
                          onStartSimulation();
                        },
                        icon: const Icon(Icons.graphic_eq, size: 18),
                        label: const Text('暂无硬件？启动虚拟设备模拟'),
                      ),
                    ],
                  ),
                )
              else
                ConstrainedBox(
                  constraints: const BoxConstraints(maxHeight: 260),
                  child: ListView.separated(
                    shrinkWrap: true,
                    itemCount: devices.length,
                    separatorBuilder: (_, __) => const SizedBox(height: 8),
                    itemBuilder: (_, int idx) {
                      final DiscoveredOmiDevice item = devices[idx];
                      return Container(
                        decoration: BoxDecoration(
                          color: OmiTheme.canvas,
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: ListTile(
                          leading: const CircleAvatar(
                            backgroundColor: Color(0xFFE0ECFF),
                            child: Icon(Icons.bluetooth, color: OmiTheme.primary),
                          ),
                          title: Text(
                            item.name,
                            style: const TextStyle(fontWeight: FontWeight.w600),
                          ),
                          subtitle: Text('信号 ${item.rssi} dBm'),
                          trailing: FilledButton(
                            onPressed: () {
                              Navigator.of(ctx).pop();
                              onConnectDevice(item);
                            },
                            child: const Text('连接'),
                          ),
                        ),
                      );
                    },
                  ),
                ),
            ],
          ),
        );
      },
    ).whenComplete(() {
      if (_isScanning) {
        onStopScan();
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Omi 语音伴侣'),
        actions: <Widget>[
          Padding(
            padding: const EdgeInsets.only(right: 16),
            child: InkWell(
              borderRadius: BorderRadius.circular(20),
              onTap: onGoLogin,
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                decoration: BoxDecoration(
                  color: isAuthenticated
                      ? OmiTheme.success.withValues(alpha: 0.12)
                      : OmiTheme.warning.withValues(alpha: 0.14),
                  borderRadius: BorderRadius.circular(20),
                ),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: <Widget>[
                    Container(
                      width: 7,
                      height: 7,
                      decoration: BoxDecoration(
                        shape: BoxShape.circle,
                        color: isAuthenticated ? OmiTheme.success : OmiTheme.warning,
                      ),
                    ),
                    const SizedBox(width: 6),
                    Text(
                      isAuthenticated ? '私有节点在线' : '点击登录节点',
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: isAuthenticated ? const Color(0xFF047857) : const Color(0xFFB45309),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
        children: <Widget>[
          _buildHeroCard(context),
          const SizedBox(height: 16),
          _buildActionRow(context),
          if (lastEventText != null) ...<Widget>[
            const SizedBox(height: 14),
            _buildEventBanner(),
          ],
          const SizedBox(height: 20),
          Row(
            children: <Widget>[
              const Text(
                '实时转写',
                style: TextStyle(
                  fontSize: 17,
                  fontWeight: FontWeight.w700,
                  color: OmiTheme.textPrimary,
                ),
              ),
              const SizedBox(width: 8),
              if (transcripts.isNotEmpty)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  decoration: BoxDecoration(
                    color: OmiTheme.primary.withValues(alpha: 0.1),
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: Text(
                    '${transcripts.length} 条',
                    style: const TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: OmiTheme.primary,
                    ),
                  ),
                ),
              const Spacer(),
              if (_isConnected)
                Row(
                  children: const <Widget>[
                    Icon(Icons.shield_outlined, size: 15, color: OmiTheme.success),
                    SizedBox(width: 4),
                    Text(
                      '后台保活已开启',
                      style: TextStyle(fontSize: 12, color: OmiTheme.textSecondary),
                    ),
                  ],
                ),
            ],
          ),
          const SizedBox(height: 12),
          if (transcripts.isEmpty) _buildEmptyTranscriptCard() else _buildTranscriptTimeline(),
        ],
      ),
    );
  }

  Widget _buildHeroCard(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(20),
      decoration: BoxDecoration(
        gradient: _isConnected ? OmiTheme.activeRecordingGradient : OmiTheme.heroGradient,
        borderRadius: BorderRadius.circular(24),
        boxShadow: <BoxShadow>[
          BoxShadow(
            color: (_isConnected ? const Color(0xFF0F766E) : OmiTheme.primary).withValues(alpha: 0.24),
            blurRadius: 20,
            offset: const Offset(0, 10),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Row(
            children: <Widget>[
              Container(
                width: 50,
                height: 50,
                decoration: BoxDecoration(
                  color: Colors.white.withValues(alpha: 0.18),
                  borderRadius: BorderRadius.circular(16),
                ),
                child: Icon(
                  _isConnected ? Icons.graphic_eq_rounded : Icons.bluetooth_audio_rounded,
                  color: Colors.white,
                  size: 28,
                ),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(
                      _isConnected ? connectedDeviceLabel : '未连接穿戴硬件',
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 18,
                        fontWeight: FontWeight.w700,
                      ),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    const SizedBox(height: 4),
                    Text(
                      _isConnected
                          ? '实时采集转写 · $codecLabel'
                          : '支持 Omi 硬件与无硬件模拟调试',
                      style: TextStyle(
                        color: Colors.white.withValues(alpha: 0.86),
                        fontSize: 13,
                      ),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ],
                ),
              ),
              if (batteryLevel != null)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                  decoration: BoxDecoration(
                    color: Colors.white.withValues(alpha: 0.18),
                    borderRadius: BorderRadius.circular(14),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: <Widget>[
                      const Icon(Icons.battery_charging_full, color: Colors.white, size: 15),
                      const SizedBox(width: 3),
                      Text(
                        '$batteryLevel%',
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ],
                  ),
                ),
            ],
          ),
          const SizedBox(height: 18),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            decoration: BoxDecoration(
              color: Colors.white.withValues(alpha: 0.14),
              borderRadius: BorderRadius.circular(16),
            ),
            child: Row(
              children: <Widget>[
                LiveWaveformBars(active: _isConnected && relayState == RelayConnectionState.connected),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      Text(
                        _relayLabel(),
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        bufferedBatches > 0
                            ? '断网缓存 $bufferedBatches 批，重连自动补传'
                            : '本地私有直连 · 数据不出内网',
                        style: TextStyle(
                          color: Colors.white.withValues(alpha: 0.82),
                          fontSize: 12,
                        ),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildActionRow(BuildContext context) {
    if (_isConnected) {
      return Row(
        children: <Widget>[
          Expanded(
            flex: 3,
            child: FilledButton.icon(
              onPressed: onSaveNow,
              icon: const Icon(Icons.auto_awesome_rounded, size: 19),
              label: const Text('立即生成纪要'),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            flex: 2,
            child: OutlinedButton.icon(
              onPressed: onDisconnect,
              style: OutlinedButton.styleFrom(
                foregroundColor: OmiTheme.danger,
                side: const BorderSide(color: Color(0xFFFECACA)),
                backgroundColor: Colors.white,
                padding: const EdgeInsets.symmetric(vertical: 14),
                shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
              ),
              icon: const Icon(Icons.stop_circle_outlined, size: 19),
              label: const Text('断开'),
            ),
          ),
        ],
      );
    }

    return Row(
      children: <Widget>[
        Expanded(
          flex: 3,
          child: FilledButton.icon(
            onPressed: () => _openScanSheet(context),
            icon: const Icon(Icons.bluetooth_searching_rounded, size: 19),
            label: const Text('扫描连接设备'),
          ),
        ),
        const SizedBox(width: 12),
        Expanded(
          flex: 2,
          child: OutlinedButton.icon(
            onPressed: onStartSimulation,
            style: OutlinedButton.styleFrom(
              foregroundColor: OmiTheme.primary,
              side: BorderSide(color: OmiTheme.primary.withValues(alpha: 0.3)),
              backgroundColor: Colors.white,
              padding: const EdgeInsets.symmetric(vertical: 14),
              shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
            ),
            icon: const Icon(Icons.play_circle_outline_rounded, size: 19),
            label: const Text('模拟录制'),
          ),
        ),
      ],
    );
  }

  Widget _buildEventBanner() {
    final bool canOpen = lastCreatedConversationId != null;
    return InkWell(
      borderRadius: BorderRadius.circular(14),
      onTap: canOpen ? () => onOpenConversation(lastCreatedConversationId!) : null,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
        decoration: BoxDecoration(
          color: const Color(0xFFECFDF5),
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: const Color(0xFFA7F3D0)),
        ),
        child: Row(
          children: <Widget>[
            const Icon(Icons.check_circle_rounded, color: OmiTheme.success, size: 18),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                lastEventText!,
                style: const TextStyle(
                  color: Color(0xFF065F46),
                  fontSize: 13,
                  fontWeight: FontWeight.w500,
                ),
              ),
            ),
            if (canOpen)
              const Row(
                mainAxisSize: MainAxisSize.min,
                children: <Widget>[
                  Text(
                    '查看详情',
                    style: TextStyle(
                      color: Color(0xFF047857),
                      fontSize: 12.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  Icon(Icons.chevron_right_rounded, color: Color(0xFF047857), size: 18),
                ],
              ),
          ],
        ),
      ),
    );
  }

  Widget _buildEmptyTranscriptCard() {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 42, horizontal: 24),
      decoration: OmiTheme.cardDecoration(),
      child: Column(
        children: <Widget>[
          Container(
            width: 58,
            height: 58,
            decoration: BoxDecoration(
              color: OmiTheme.primary.withValues(alpha: 0.08),
              shape: BoxShape.circle,
            ),
            child: const Icon(Icons.mic_none_rounded, color: OmiTheme.primary, size: 30),
          ),
          const SizedBox(height: 14),
          const Text(
            '等待语音流入',
            style: TextStyle(
              fontSize: 16,
              fontWeight: FontWeight.w600,
              color: OmiTheme.textPrimary,
            ),
          ),
          const SizedBox(height: 6),
          Text(
            isAuthenticated
                ? '连接 Omi 硬件或点击「模拟录制」，实时字幕将同步显示在此处'
                : '请先前往「我的」配置私有服务器并登录账号',
            textAlign: TextAlign.center,
            style: const TextStyle(fontSize: 13.5, color: OmiTheme.textSecondary, height: 1.5),
          ),
          if (!isAuthenticated) ...<Widget>[
            const SizedBox(height: 16),
            TextButton.icon(
              onPressed: onGoLogin,
              icon: const Icon(Icons.arrow_forward_rounded, size: 17),
              label: const Text('去配置私有服务器'),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildTranscriptTimeline() {
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: OmiTheme.cardDecoration(),
      child: ListView.separated(
        shrinkWrap: true,
        physics: const NeverScrollableScrollPhysics(),
        itemCount: transcripts.length,
        separatorBuilder: (_, __) => const Divider(height: 20, color: OmiTheme.divider),
        itemBuilder: (_, int idx) {
          final TranscriptLine line = transcripts[idx];
          return Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Container(
                margin: const EdgeInsets.only(top: 4),
                width: 9,
                height: 9,
                decoration: BoxDecoration(
                  color: idx == 0 ? OmiTheme.success : OmiTheme.primaryLight,
                  shape: BoxShape.circle,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Row(
                      children: <Widget>[
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                          decoration: BoxDecoration(
                            color: const Color(0xFFEFF6FF),
                            borderRadius: BorderRadius.circular(8),
                          ),
                          child: Text(
                            line.speaker,
                            style: const TextStyle(
                              fontSize: 11.5,
                              fontWeight: FontWeight.w600,
                              color: OmiTheme.primary,
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Text(
                          '${OmiTheme.formatMmSs(line.startSec)} - ${OmiTheme.formatMmSs(line.endSec)}',
                          style: const TextStyle(fontSize: 11.5, color: OmiTheme.textMuted),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Text(
                      line.text,
                      style: const TextStyle(
                        fontSize: 14.5,
                        color: OmiTheme.textPrimary,
                        height: 1.5,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}
