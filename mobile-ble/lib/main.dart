import 'package:flutter/material.dart';

/// Primary BLE GATT service UUID shared by Omi Pendant / CV1 and Omi Glass.
const String kOmiAudioServiceUuid = '19b10000-e8f2-537e-4f6c-d104768a1214';
const String kOmiAudioStreamCharUuid = '19b10001-e8f2-537e-4f6c-d104768a1214';
const String kOmiAudioCodecCharUuid = '19b10002-e8f2-537e-4f6c-d104768a1214';
const String kOmiPhotoStreamCharUuid = '19b10005-e8f2-537e-4f6c-d104768a1214';
const String kOmiPhotoControlCharUuid = '19b10006-e8f2-537e-4f6c-d104768a1214';

void main() {
  runApp(const OmiCompanionApp());
}

class OmiCompanionApp extends StatelessWidget {
  const OmiCompanionApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'omi-ai Companion',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF0F766E),
          brightness: Brightness.dark,
        ),
        useMaterial3: true,
      ),
      home: const CompanionHomePage(),
    );
  }
}

class CompanionHomePage extends StatefulWidget {
  const CompanionHomePage({super.key});

  @override
  State<CompanionHomePage> createState() => _CompanionHomePageState();
}

class _CompanionHomePageState extends State<CompanionHomePage> {
  final TextEditingController _endpointController = TextEditingController(
    text: 'ws://192.168.1.100:8080/v4/listen',
  );
  bool _scanning = false;

  @override
  void dispose() {
    _endpointController.dispose();
    super.dispose();
  }

  void _toggleScan() {
    setState(() {
      _scanning = !_scanning;
    });
  }

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(
        title: const Text('omi-ai BLE Companion'),
      ),
      body: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Text(
              'Self-Hosted Endpoint (Zero Firebase)',
              style: theme.textTheme.titleMedium,
            ),
            const SizedBox(height: 8),
            TextField(
              controller: _endpointController,
              decoration: const InputDecoration(
                border: OutlineInputBorder(),
                hintText: 'wss://omi.example.com/v4/listen',
                labelText: 'Backend WebSocket URL',
              ),
              keyboardType: TextInputType.url,
            ),
            const SizedBox(height: 20),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(
                      'Target Omi BLE Service',
                      style: theme.textTheme.titleSmall,
                    ),
                    const SizedBox(height: 6),
                    SelectableText(
                      kOmiAudioServiceUuid,
                      style: theme.textTheme.bodySmall?.copyWith(
                        fontFamily: 'monospace',
                      ),
                    ),
                    const SizedBox(height: 12),
                    Text(
                      _scanning
                          ? 'Scanning for Omi Pendant / Omi Glass...'
                          : 'Ready to connect via BLE GATT.',
                      style: theme.textTheme.bodyMedium,
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 20),
            FilledButton.icon(
              onPressed: _toggleScan,
              icon: Icon(_scanning ? Icons.stop : Icons.bluetooth_searching),
              label: Text(_scanning ? 'Stop BLE Scan' : 'Scan Omi Hardware'),
            ),
          ],
        ),
      ),
    );
  }
}
