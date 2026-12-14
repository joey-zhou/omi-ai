import 'package:material_ui/material_ui.dart';

import '../storage/companion_settings.dart';
import '../sync/omi_api_client.dart';
import 'app_theme.dart';

class _ChatMessage {
  const _ChatMessage({
    required this.isUser,
    required this.text,
    this.sources = const <MemorySnippet>[],
    this.isError = false,
  });

  final bool isUser;
  final String text;
  final List<MemorySnippet> sources;
  final bool isError;
}

/// Tab 3: Cross-conversation Qdrant semantic Q&A chat screen.
class AskMemoryTab extends StatefulWidget {
  const AskMemoryTab({
    super.key,
    required this.settings,
    required this.onOpenConversation,
    required this.onGoLogin,
  });

  final CompanionSettings settings;
  final void Function(int conversationId) onOpenConversation;
  final VoidCallback onGoLogin;

  @override
  State<AskMemoryTab> createState() => _AskMemoryTabState();
}

class _AskMemoryTabState extends State<AskMemoryTab> {
  static const List<String> _quickPrompts = <String>[
    '总结我最近的语音记录内容',
    '检索 local-sherpa 录制的片段',
    '最近有哪些需要跟进的事项？',
  ];

  final OmiApiClient _api = OmiApiClient();
  final TextEditingController _inputController = TextEditingController();
  final ScrollController _scrollController = ScrollController();
  final List<_ChatMessage> _messages = <_ChatMessage>[];
  bool _sending = false;

  @override
  void dispose() {
    _inputController.dispose();
    _scrollController.dispose();
    _api.close();
    super.dispose();
  }

  Future<void> _send([String? preset]) async {
    final String question = (preset ?? _inputController.text).trim();
    if (question.isEmpty || _sending || !widget.settings.isAuthenticated) {
      return;
    }
    _inputController.clear();
    setState(() {
      _messages.add(_ChatMessage(isUser: true, text: question));
      _sending = true;
    });
    _scrollToBottom();

    try {
      final ChatAskResponse resp = await _api.askMemories(
        serverUrl: widget.settings.serverUrl,
        jwtToken: widget.settings.jwtToken,
        question: question,
      );
      if (mounted) {
        setState(() {
          _messages.add(_ChatMessage(
            isUser: false,
            text: resp.answer,
            sources: resp.matches,
          ));
          _sending = false;
        });
        _scrollToBottom();
      }
    } catch (ex) {
      if (mounted) {
        setState(() {
          _messages.add(_ChatMessage(
            isUser: false,
            text: OmiApiClient.friendlyError(ex),
            isError: true,
          ));
          _sending = false;
        });
      }
    }
  }

  void _scrollToBottom() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scrollController.hasClients) {
        _scrollController.animateTo(
          _scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 240),
          curve: Curves.easeOut,
        );
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('问记忆'),
        actions: <Widget>[
          if (_messages.isNotEmpty)
            IconButton(
              tooltip: '清空对话',
              icon: const Icon(Icons.delete_outline_rounded),
              onPressed: () => setState(() => _messages.clear()),
            ),
        ],
      ),
      body: !widget.settings.isAuthenticated
          ? _buildNeedLogin()
          : Column(
              children: <Widget>[
                Expanded(
                  child: _messages.isEmpty
                      ? _buildWelcome()
                      : ListView.separated(
                          controller: _scrollController,
                          padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
                          itemCount: _messages.length + (_sending ? 1 : 0),
                          separatorBuilder: (_, __) => const SizedBox(height: 12),
                          itemBuilder: (_, int idx) {
                            if (idx >= _messages.length) {
                              return _buildTypingBubble();
                            }
                            return _buildBubble(_messages[idx]);
                          },
                        ),
                ),
                _buildComposer(),
              ],
            ),
    );
  }

  Widget _buildNeedLogin() {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(28),
        child: Container(
          padding: const EdgeInsets.all(24),
          decoration: OmiTheme.cardDecoration(),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              const Icon(Icons.auto_awesome_rounded, size: 42, color: OmiTheme.primary),
              const SizedBox(height: 12),
              const Text(
                '登录后向历史记忆提问',
                style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 6),
              const Text(
                '基于本地 Qdrant 跨会话语义检索并给出出处定位',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 13, color: OmiTheme.textSecondary),
              ),
              const SizedBox(height: 16),
              FilledButton(onPressed: widget.onGoLogin, child: const Text('前往登录')),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildWelcome() {
    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 28, 20, 20),
      children: <Widget>[
        Center(
          child: Container(
            width: 64,
            height: 64,
            decoration: BoxDecoration(
              gradient: OmiTheme.heroGradient,
              borderRadius: BorderRadius.circular(20),
            ),
            child: const Icon(Icons.auto_awesome_rounded, color: Colors.white, size: 32),
          ),
        ),
        const SizedBox(height: 16),
        const Text(
          '随时追问你的历史记忆',
          textAlign: TextAlign.center,
          style: TextStyle(
            fontSize: 19,
            fontWeight: FontWeight.w700,
            color: OmiTheme.textPrimary,
          ),
        ),
        const SizedBox(height: 6),
        const Text(
          '自动检索本地 Qdrant 向量库，回复附带原记录链接',
          textAlign: TextAlign.center,
          style: TextStyle(fontSize: 13.5, color: OmiTheme.textSecondary),
        ),
        const SizedBox(height: 24),
        ..._quickPrompts.map((String prompt) {
          return Padding(
            padding: const EdgeInsets.only(bottom: 10),
            child: InkWell(
              borderRadius: BorderRadius.circular(16),
              onTap: () => _send(prompt),
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
                decoration: OmiTheme.cardDecoration(radius: 16),
                child: Row(
                  children: <Widget>[
                    const Icon(Icons.chat_bubble_outline_rounded, size: 17, color: OmiTheme.primary),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        prompt,
                        style: const TextStyle(fontSize: 14, color: OmiTheme.textPrimary),
                      ),
                    ),
                    const Icon(Icons.north_east_rounded, size: 16, color: OmiTheme.textMuted),
                  ],
                ),
              ),
            ),
          );
        }),
      ],
    );
  }

  Widget _buildBubble(_ChatMessage msg) {
    if (msg.isUser) {
      return Align(
        alignment: Alignment.centerRight,
        child: Container(
          constraints: const BoxConstraints(maxWidth: 290),
          padding: const EdgeInsets.symmetric(horizontal: 15, vertical: 11),
          decoration: const BoxDecoration(
            color: OmiTheme.primary,
            borderRadius: BorderRadius.only(
              topLeft: Radius.circular(18),
              topRight: Radius.circular(18),
              bottomLeft: Radius.circular(18),
              bottomRight: Radius.circular(5),
            ),
          ),
          child: Text(
            msg.text,
            style: const TextStyle(color: Colors.white, fontSize: 14.5, height: 1.45),
          ),
        ),
      );
    }

    return Align(
      alignment: Alignment.centerLeft,
      child: Container(
        constraints: const BoxConstraints(maxWidth: 320),
        padding: const EdgeInsets.all(15),
        decoration: OmiTheme.cardDecoration(radius: 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Text(
              msg.text,
              style: TextStyle(
                color: msg.isError ? OmiTheme.danger : OmiTheme.textPrimary,
                fontSize: 14.5,
                height: 1.5,
              ),
            ),
            if (msg.sources.isNotEmpty) ...<Widget>[
              const SizedBox(height: 12),
              const Text(
                '记忆出处',
                style: TextStyle(
                  fontSize: 11.5,
                  fontWeight: FontWeight.w600,
                  color: OmiTheme.textMuted,
                ),
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                children: msg.sources.take(4).map((MemorySnippet src) {
                  final int pct = (src.score * 100).clamp(0, 100).round();
                  return InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: () => widget.onOpenConversation(src.conversationId),
                    child: Container(
                      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 5),
                      decoration: BoxDecoration(
                        color: const Color(0xFFEFF6FF),
                        borderRadius: BorderRadius.circular(10),
                      ),
                      child: Text(
                        '记录 #${src.conversationId} · $pct%',
                        style: const TextStyle(
                          fontSize: 11.5,
                          fontWeight: FontWeight.w600,
                          color: OmiTheme.primary,
                        ),
                      ),
                    ),
                  );
                }).toList(),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildTypingBubble() {
    return Align(
      alignment: Alignment.centerLeft,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
        decoration: OmiTheme.cardDecoration(radius: 16),
        child: const Row(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            SizedBox(
              width: 15,
              height: 15,
              child: CircularProgressIndicator(strokeWidth: 2),
            ),
            SizedBox(width: 10),
            Text('正在检索本地记忆库…', style: TextStyle(fontSize: 13.5, color: OmiTheme.textSecondary)),
          ],
        ),
      ),
    );
  }

  Widget _buildComposer() {
    return Container(
      padding: const EdgeInsets.fromLTRB(14, 10, 14, 12),
      decoration: const BoxDecoration(
        color: OmiTheme.surface,
        border: Border(top: BorderSide(color: OmiTheme.divider)),
      ),
      child: SafeArea(
        top: false,
        child: Row(
          children: <Widget>[
            Expanded(
              child: TextField(
                controller: _inputController,
                textInputAction: TextInputAction.send,
                onSubmitted: (_) => _send(),
                decoration: const InputDecoration(
                  hintText: '输入问题，例如：昨天讨论了什么？',
                ),
              ),
            ),
            const SizedBox(width: 10),
            IconButton.filled(
              onPressed: _sending ? null : _send,
              style: IconButton.styleFrom(
                backgroundColor: OmiTheme.primary,
                foregroundColor: Colors.white,
                fixedSize: const Size(46, 46),
              ),
              icon: const Icon(Icons.arrow_upward_rounded),
            ),
          ],
        ),
      ),
    );
  }
}
