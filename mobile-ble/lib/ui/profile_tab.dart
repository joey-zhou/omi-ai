import 'package:material_ui/material_ui.dart';

import '../storage/companion_settings.dart';
import '../sync/omi_api_client.dart';
import 'app_theme.dart';

/// Tab 4: Self-hosted server configuration, health check, local JWT login/register, and preferences.
class ProfileTab extends StatefulWidget {
  const ProfileTab({
    super.key,
    required this.settings,
    required this.bufferedBatches,
    required this.onSettingsChanged,
  });

  final CompanionSettings settings;
  final int bufferedBatches;
  final void Function(CompanionSettings updated) onSettingsChanged;

  @override
  State<ProfileTab> createState() => _ProfileTabState();
}

class _ProfileTabState extends State<ProfileTab> {
  late final TextEditingController _urlController;
  late final TextEditingController _usernameController;
  final TextEditingController _passwordController = TextEditingController();
  final TextEditingController _displayNameController = TextEditingController();

  late String _language;
  bool _registerMode = false;
  bool _submitting = false;
  bool _checkingHealth = false;
  HealthCheckResult? _health;
  String? _feedback;
  bool _feedbackError = false;

  @override
  void initState() {
    super.initState();
    _urlController = TextEditingController(text: widget.settings.serverUrl);
    _usernameController = TextEditingController(text: widget.settings.username);
    _language = widget.settings.language;
  }

  @override
  void didUpdateWidget(covariant ProfileTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.settings.serverUrl != widget.settings.serverUrl &&
        _urlController.text != widget.settings.serverUrl) {
      _urlController.text = widget.settings.serverUrl;
    }
    if (oldWidget.settings.username != widget.settings.username &&
        _usernameController.text != widget.settings.username) {
      _usernameController.text = widget.settings.username;
    }
    if (oldWidget.settings.language != widget.settings.language) {
      _language = widget.settings.language;
    }
  }

  @override
  void dispose() {
    _urlController.dispose();
    _usernameController.dispose();
    _passwordController.dispose();
    _displayNameController.dispose();
    super.dispose();
  }

  Future<void> _testHealth() async {
    setState(() {
      _checkingHealth = true;
      _health = null;
    });
    final OmiApiClient api = OmiApiClient();
    try {
      final HealthCheckResult res = await api.checkHealth(_urlController.text.trim());
      if (mounted) {
        setState(() => _health = res);
      }
    } finally {
      api.close();
      if (mounted) {
        setState(() => _checkingHealth = false);
      }
    }
  }

  Future<void> _submitAuth() async {
    final String url = _urlController.text.trim();
    final String username = _usernameController.text.trim();
    final String password = _passwordController.text;
    if (url.isEmpty || username.isEmpty || password.isEmpty) {
      setState(() {
        _feedback = '请填写服务器地址、账号与密码';
        _feedbackError = true;
      });
      return;
    }
    setState(() {
      _submitting = true;
      _feedback = null;
    });
    final OmiApiClient api = OmiApiClient();
    try {
      final LoginResponse resp = _registerMode
          ? await api.register(
              serverUrl: url,
              username: username,
              password: password,
              displayName: _displayNameController.text.trim().isEmpty
                  ? username
                  : _displayNameController.text.trim(),
            )
          : await api.login(
              serverUrl: url,
              username: username,
              password: password,
            );
      final CompanionSettings updated = CompanionSettings(
        serverUrl: url,
        username: resp.username,
        displayName: resp.displayName,
        jwtToken: resp.token,
        language: _language,
      );
      await updated.save();
      widget.onSettingsChanged(updated);
      if (mounted) {
        _passwordController.clear();
        setState(() {
          _feedback = _registerMode ? '注册并登录成功' : '已连接私有节点';
          _feedbackError = false;
        });
      }
    } catch (ex) {
      if (mounted) {
        setState(() {
          _feedback = OmiApiClient.friendlyError(ex);
          _feedbackError = true;
        });
      }
    } finally {
      api.close();
      if (mounted) {
        setState(() => _submitting = false);
      }
    }
  }

  Future<void> _updateLanguage(String nextLang) async {
    setState(() => _language = nextLang);
    final CompanionSettings updated = widget.settings.copyWith(
      serverUrl: _urlController.text.trim(),
      language: nextLang,
    );
    await updated.save();
    widget.onSettingsChanged(updated);
  }

  Future<void> _signOut() async {
    final CompanionSettings cleared = widget.settings.copyWith(
      serverUrl: _urlController.text.trim(),
      language: _language,
      jwtToken: '',
      displayName: '',
    );
    await cleared.save();
    widget.onSettingsChanged(cleared);
    if (mounted) {
      setState(() {
        _feedback = '已退出当前账号';
        _feedbackError = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final bool signedIn = widget.settings.isAuthenticated;
    final String initialChar = (widget.settings.displayName.isNotEmpty
            ? widget.settings.displayName
            : widget.settings.username)
        .substring(0, 1)
        .toUpperCase();

    return Scaffold(
      appBar: AppBar(title: const Text('我的与节点')),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 2, 16, 24),
        children: <Widget>[
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
            decoration: OmiTheme.cardDecoration(),
            child: Row(
              children: <Widget>[
                Container(
                  width: 46,
                  height: 46,
                  decoration: const BoxDecoration(
                    gradient: OmiTheme.heroGradient,
                    shape: BoxShape.circle,
                  ),
                  alignment: Alignment.center,
                  child: Text(
                    initialChar,
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 19,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      Text(
                        signedIn
                            ? (widget.settings.displayName.isEmpty
                                ? widget.settings.username
                                : widget.settings.displayName)
                            : '未登录私有账号',
                        style: const TextStyle(
                          fontSize: 17,
                          fontWeight: FontWeight.w700,
                          color: OmiTheme.textPrimary,
                        ),
                      ),
                      const SizedBox(height: 4),
                      Text(
                        signedIn ? widget.settings.serverUrl : '填写局域网或自建域名即可直连',
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(fontSize: 13, color: OmiTheme.textSecondary),
                      ),
                    ],
                  ),
                ),
                if (signedIn)
                  TextButton(
                    onPressed: _signOut,
                    child: const Text('退出', style: TextStyle(color: OmiTheme.danger)),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 12),
          Container(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 16),
            decoration: OmiTheme.cardDecoration(),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Row(
                  children: <Widget>[
                    const Text(
                      '私有服务器',
                      style: TextStyle(
                        fontSize: 15.5,
                        fontWeight: FontWeight.w700,
                        color: OmiTheme.textPrimary,
                      ),
                    ),
                    if (_health != null) ...<Widget>[
                      const SizedBox(width: 8),
                      Container(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                        decoration: BoxDecoration(
                          color: (_health!.healthy ? OmiTheme.success : OmiTheme.danger)
                              .withValues(alpha: 0.12),
                          borderRadius: BorderRadius.circular(10),
                        ),
                        child: Text(
                          _health!.message,
                          style: TextStyle(
                            fontSize: 11.5,
                            fontWeight: FontWeight.w600,
                            color: _health!.healthy ? const Color(0xFF047857) : OmiTheme.danger,
                          ),
                        ),
                      ),
                    ],
                    const Spacer(),
                    TextButton.icon(
                      style: TextButton.styleFrom(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                        minimumSize: Size.zero,
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                      ),
                      onPressed: _checkingHealth ? null : _testHealth,
                      icon: _checkingHealth
                          ? const SizedBox(
                              width: 14,
                              height: 14,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Icon(Icons.network_check_rounded, size: 16),
                      label: const Text('测速'),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: _urlController,
                  keyboardType: TextInputType.url,
                  decoration: const InputDecoration(
                    hintText: 'http://192.168.1.100:8080',
                    prefixIcon: Icon(Icons.dns_outlined, size: 20),
                  ),
                ),
                const SizedBox(height: 12),
                _PillSegmentSwitch<bool>(
                  value: _registerMode,
                  items: const <_PillSegmentOption<bool>>[
                    _PillSegmentOption<bool>(value: false, label: '账号登录'),
                    _PillSegmentOption<bool>(value: true, label: '注册新账号'),
                  ],
                  onChanged: (bool next) => setState(() => _registerMode = next),
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: _usernameController,
                  decoration: const InputDecoration(
                    hintText: '账号（默认 admin）',
                    prefixIcon: Icon(Icons.person_outline_rounded, size: 20),
                  ),
                ),
                if (_registerMode) ...<Widget>[
                  const SizedBox(height: 10),
                  TextField(
                    controller: _displayNameController,
                    decoration: const InputDecoration(
                      hintText: '昵称（选填）',
                      prefixIcon: Icon(Icons.badge_outlined, size: 20),
                    ),
                  ),
                ],
                const SizedBox(height: 10),
                TextField(
                  controller: _passwordController,
                  obscureText: true,
                  decoration: const InputDecoration(
                    hintText: '密码（默认 omi123456）',
                    prefixIcon: Icon(Icons.lock_outline_rounded, size: 20),
                  ),
                ),
                const SizedBox(height: 14),
                FilledButton(
                  onPressed: _submitting ? null : _submitAuth,
                  child: _submitting
                      ? const SizedBox(
                          width: 18,
                          height: 18,
                          child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                        )
                      : Text(_registerMode ? '注册并连接' : '登录并保存'),
                ),
                if (_feedback != null) ...<Widget>[
                  const SizedBox(height: 10),
                  Text(
                    _feedback!,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 13,
                      color: _feedbackError ? OmiTheme.danger : const Color(0xFF047857),
                    ),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 16),
          Container(
            padding: const EdgeInsets.all(18),
            decoration: OmiTheme.cardDecoration(),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                const Text(
                  '偏好与系统状态',
                  style: TextStyle(
                    fontSize: 16,
                    fontWeight: FontWeight.w700,
                    color: OmiTheme.textPrimary,
                  ),
                ),
                const SizedBox(height: 14),
                Row(
                  children: <Widget>[
                    const Text('识别语言', style: TextStyle(fontSize: 14.5, color: OmiTheme.textPrimary)),
                    const Spacer(),
                    SizedBox(
                      width: 152,
                      child: _PillSegmentSwitch<String>(
                        value: _language,
                        compact: true,
                        items: const <_PillSegmentOption<String>>[
                          _PillSegmentOption<String>(value: 'zh', label: '中文'),
                          _PillSegmentOption<String>(value: 'en', label: 'English'),
                        ],
                        onChanged: _updateLanguage,
                      ),
                    ),
                  ],
                ),
                const Divider(height: 24, color: OmiTheme.divider),
                _statusRow('后台保活服务', 'Android 锁屏防断流已启用'),
                const SizedBox(height: 10),
                _statusRow('断网续传缓存', '待补传 ${widget.bufferedBatches} 批'),
                const SizedBox(height: 10),
                _statusRow('隐私架构', '零 Firebase · 数据全留本地'),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _statusRow(String label, String value) {
    return Row(
      children: <Widget>[
        Text(label, style: const TextStyle(fontSize: 14, color: OmiTheme.textSecondary)),
        const Spacer(),
        Text(
          value,
          style: const TextStyle(
            fontSize: 13.5,
            fontWeight: FontWeight.w600,
            color: OmiTheme.textPrimary,
          ),
        ),
      ],
    );
  }
}

class _PillSegmentOption<T> {
  const _PillSegmentOption({required this.value, required this.label});

  final T value;
  final String label;
}

/// Borderless recessed-track segmented switch with a floating white pill thumb.
class _PillSegmentSwitch<T> extends StatelessWidget {
  const _PillSegmentSwitch({
    required this.value,
    required this.items,
    required this.onChanged,
    this.compact = false,
  });

  final T value;
  final List<_PillSegmentOption<T>> items;
  final ValueChanged<T> onChanged;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(4),
      decoration: BoxDecoration(
        color: const Color(0xFFEEF2F7),
        borderRadius: BorderRadius.circular(compact ? 11 : 13),
      ),
      child: Row(
        children: items.map((_PillSegmentOption<T> item) {
          final bool selected = item.value == value;
          return Expanded(
            child: GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: () => onChanged(item.value),
              child: AnimatedContainer(
                duration: const Duration(milliseconds: 180),
                curve: Curves.easeOut,
                padding: EdgeInsets.symmetric(vertical: compact ? 7 : 10),
                decoration: BoxDecoration(
                  color: selected ? OmiTheme.surface : Colors.transparent,
                  borderRadius: BorderRadius.circular(compact ? 8 : 10),
                  boxShadow: selected
                      ? const <BoxShadow>[
                          BoxShadow(
                            color: Color(0x140F172A),
                            blurRadius: 8,
                            offset: Offset(0, 2),
                          ),
                        ]
                      : null,
                ),
                alignment: Alignment.center,
                child: Text(
                  item.label,
                  style: TextStyle(
                    fontSize: compact ? 13 : 14,
                    fontWeight: selected ? FontWeight.w600 : FontWeight.w500,
                    color: selected ? OmiTheme.primary : OmiTheme.textSecondary,
                  ),
                ),
              ),
            ),
          );
        }).toList(),
      ),
    );
  }
}
