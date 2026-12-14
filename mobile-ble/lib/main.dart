import 'package:flutter_foreground_task/flutter_foreground_task.dart';
import 'package:material_ui/material_ui.dart';

import 'ui/app_shell.dart';
import 'ui/app_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const OmiCompanionApp());
}

class OmiCompanionApp extends StatelessWidget {
  const OmiCompanionApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Omi 语音伴侣',
      debugShowCheckedModeBanner: false,
      theme: OmiTheme.lightTheme(),
      home: const WithForegroundTask(
        child: OmiAppShell(),
      ),
    );
  }
}
