import 'package:shared_preferences/shared_preferences.dart';

/// Persists self-hosted backend URL, local JWT token, and user preferences on-device.
class CompanionSettings {
  const CompanionSettings({
    required this.serverUrl,
    required this.username,
    required this.displayName,
    required this.jwtToken,
    required this.language,
  });

  static const String _keyServerUrl = 'omi.server_url';
  static const String _keyUsername = 'omi.username';
  static const String _keyDisplayName = 'omi.display_name';
  static const String _keyJwtToken = 'omi.jwt_token';
  static const String _keyLanguage = 'omi.language';

  static const String defaultServerUrl = 'http://192.168.1.100:8080';

  final String serverUrl;
  final String username;
  final String displayName;
  final String jwtToken;
  final String language;

  bool get isAuthenticated => jwtToken.isNotEmpty && serverUrl.isNotEmpty;

  CompanionSettings copyWith({
    String? serverUrl,
    String? username,
    String? displayName,
    String? jwtToken,
    String? language,
  }) {
    return CompanionSettings(
      serverUrl: serverUrl ?? this.serverUrl,
      username: username ?? this.username,
      displayName: displayName ?? this.displayName,
      jwtToken: jwtToken ?? this.jwtToken,
      language: language ?? this.language,
    );
  }

  static Future<CompanionSettings> load() async {
    final SharedPreferences prefs = await SharedPreferences.getInstance();
    return CompanionSettings(
      serverUrl: prefs.getString(_keyServerUrl) ?? defaultServerUrl,
      username: prefs.getString(_keyUsername) ?? 'admin',
      displayName: prefs.getString(_keyDisplayName) ?? '',
      jwtToken: prefs.getString(_keyJwtToken) ?? '',
      language: prefs.getString(_keyLanguage) ?? 'zh',
    );
  }

  Future<void> save() async {
    final SharedPreferences prefs = await SharedPreferences.getInstance();
    await prefs.setString(_keyServerUrl, serverUrl);
    await prefs.setString(_keyUsername, username);
    await prefs.setString(_keyDisplayName, displayName);
    await prefs.setString(_keyJwtToken, jwtToken);
    await prefs.setString(_keyLanguage, language);
  }
}
