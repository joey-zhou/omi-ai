import 'dart:io';

import 'package:flutter_foreground_task/flutter_foreground_task.dart';

/// Top-level callback required by flutter_foreground_task for Android lock-screen keep-alive.
@pragma('vm:entry-point')
void startOmiForegroundCallback() {
  FlutterForegroundTask.setTaskHandler(_OmiKeepAliveTaskHandler());
}

class _OmiKeepAliveTaskHandler extends TaskHandler {
  int _elapsedSeconds = 0;

  @override
  Future<void> onStart(DateTime timestamp, TaskStarter starter) async {
    _elapsedSeconds = 0;
  }

  @override
  void onRepeatEvent(DateTime timestamp) {
    _elapsedSeconds += 5;
    final int mins = _elapsedSeconds ~/ 60;
    final int secs = _elapsedSeconds % 60;
    final String formatted =
        '${mins.toString().padLeft(2, '0')}:${secs.toString().padLeft(2, '0')}';
    FlutterForegroundTask.updateService(
      notificationTitle: 'omi-ai BLE Relay Active',
      notificationText: 'Streaming wearable audio ($formatted)',
    );
  }

  @override
  Future<void> onDestroy(DateTime timestamp, bool isTimeout) async {
    // Cleanup handled by the foreground service lifecycle.
  }
}

/// Manages Android Foreground Service keep-alive so Doze / screen-off does not drop BLE relay.
/// On iOS, this class is a safe no-op (iOS relies on Info.plist UIBackgroundModes bluetooth-central).
class ForegroundKeepAliveService {
  bool _initialized = false;

  void init() {
    if (!Platform.isAndroid || _initialized) {
      return;
    }
    FlutterForegroundTask.init(
      androidNotificationOptions: AndroidNotificationOptions(
        channelId: 'omi_ai_ble_relay',
        channelName: 'omi-ai BLE Audio Relay',
        channelDescription: 'Keeps BLE wearable audio streaming active while screen is locked.',
        channelImportance: NotificationChannelImportance.LOW,
        priority: NotificationPriority.LOW,
      ),
      iosNotificationOptions: const IOSNotificationOptions(
        showNotification: false,
        playSound: false,
      ),
      foregroundTaskOptions: ForegroundTaskOptions(
        eventAction: ForegroundTaskEventAction.repeat(5000),
        autoRunOnBoot: false,
        allowWakeLock: true,
        allowWifiLock: true,
      ),
    );
    _initialized = true;
  }

  Future<void> start({required String deviceName}) async {
    if (!Platform.isAndroid) {
      return;
    }
    try {
      init();
      final NotificationPermission permission =
          await FlutterForegroundTask.checkNotificationPermission();
      if (permission != NotificationPermission.granted) {
        await FlutterForegroundTask.requestNotificationPermission();
      }
      if (await FlutterForegroundTask.isRunningService) {
        await FlutterForegroundTask.updateService(
          notificationTitle: 'omi-ai BLE Relay Active',
          notificationText: 'Connected to $deviceName',
        );
        return;
      }
      await FlutterForegroundTask.startService(
        serviceId: 19101,
        notificationTitle: 'omi-ai BLE Relay Active',
        notificationText: 'Connected to $deviceName',
        callback: startOmiForegroundCallback,
      );
    } catch (_) {
      // Do not block audio relay if Android restricts FGS permissions on emulators or locked profiles.
    }
  }

  Future<void> stop() async {
    if (!Platform.isAndroid) {
      return;
    }
    if (await FlutterForegroundTask.isRunningService) {
      await FlutterForegroundTask.stopService();
    }
  }
}
