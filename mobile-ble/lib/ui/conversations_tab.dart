import 'package:material_ui/material_ui.dart';

import '../storage/companion_settings.dart';
import '../sync/omi_api_client.dart';
import 'app_theme.dart';

/// Tab 2: Conversation history timeline with Qdrant semantic search.
class ConversationsTab extends StatefulWidget {
  const ConversationsTab({
    super.key,
    required this.settings,
    required this.refreshSignal,
    required this.onOpenConversation,
    required this.onGoLogin,
  });

  final CompanionSettings settings;
  final int refreshSignal;
  final void Function(int conversationId) onOpenConversation;
  final VoidCallback onGoLogin;

  @override
  State<ConversationsTab> createState() => _ConversationsTabState();
}

class _ConversationsTabState extends State<ConversationsTab> {
  final OmiApiClient _api = OmiApiClient();
  final TextEditingController _searchController = TextEditingController();

  List<ConversationItem> _conversations = <ConversationItem>[];
  List<MemorySnippet> _searchHits = <MemorySnippet>[];
  bool _searching = false;
  bool _loading = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    if (widget.settings.isAuthenticated) {
      _loadConversations();
    }
  }

  @override
  void didUpdateWidget(covariant ConversationsTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.settings.isAuthenticated &&
        (oldWidget.refreshSignal != widget.refreshSignal ||
            oldWidget.settings.jwtToken != widget.settings.jwtToken ||
            oldWidget.settings.serverUrl != widget.settings.serverUrl)) {
      _loadConversations();
    }
  }

  @override
  void dispose() {
    _searchController.dispose();
    _api.close();
    super.dispose();
  }

  Future<void> _loadConversations() async {
    if (!widget.settings.isAuthenticated) {
      return;
    }
    setState(() {
      _loading = true;
      _error = null;
      _searching = false;
    });
    try {
      final List<ConversationItem> list = await _api.listConversations(
        serverUrl: widget.settings.serverUrl,
        jwtToken: widget.settings.jwtToken,
      );
      if (mounted) {
        setState(() {
          _conversations = list;
          _loading = false;
        });
      }
    } catch (ex) {
      if (mounted) {
        setState(() {
          _error = OmiApiClient.friendlyError(ex);
          _loading = false;
        });
      }
    }
  }

  Future<void> _runSemanticSearch(String query) async {
    final String trimmed = query.trim();
    if (trimmed.isEmpty) {
      await _loadConversations();
      return;
    }
    if (!widget.settings.isAuthenticated) {
      return;
    }
    setState(() {
      _loading = true;
      _searching = true;
      _error = null;
    });
    try {
      final List<MemorySnippet> hits = await _api.searchMemories(
        serverUrl: widget.settings.serverUrl,
        jwtToken: widget.settings.jwtToken,
        query: trimmed,
      );
      if (mounted) {
        setState(() {
          _searchHits = hits;
          _loading = false;
        });
      }
    } catch (ex) {
      if (mounted) {
        setState(() {
          _error = OmiApiClient.friendlyError(ex);
          _loading = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('记忆记录'),
        actions: <Widget>[
          IconButton(
            tooltip: '刷新',
            icon: const Icon(Icons.refresh_rounded),
            onPressed: widget.settings.isAuthenticated ? _loadConversations : null,
          ),
        ],
      ),
      body: !widget.settings.isAuthenticated
          ? _buildNeedLogin()
          : Column(
              children: <Widget>[
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 4, 16, 12),
                  child: TextField(
                    controller: _searchController,
                    textInputAction: TextInputAction.search,
                    onSubmitted: _runSemanticSearch,
                    decoration: InputDecoration(
                      hintText: '搜索历史对话与语义记忆…',
                      prefixIcon: const Icon(Icons.search_rounded, color: OmiTheme.textMuted),
                      suffixIcon: _searchController.text.isNotEmpty || _searching
                          ? IconButton(
                              icon: const Icon(Icons.close_rounded, size: 18),
                              onPressed: () {
                                _searchController.clear();
                                _loadConversations();
                              },
                            )
                          : null,
                    ),
                    onChanged: (_) => setState(() {}),
                  ),
                ),
                Expanded(
                  child: _loading
                      ? const Center(child: CircularProgressIndicator())
                      : _error != null
                          ? _buildError()
                          : RefreshIndicator(
                              onRefresh: _loadConversations,
                              child: _searching ? _buildSearchList() : _buildConversationList(),
                            ),
                ),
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
              const Icon(Icons.folder_copy_outlined, size: 42, color: OmiTheme.primary),
              const SizedBox(height: 12),
              const Text(
                '登录后查看私有记忆库',
                style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 6),
              const Text(
                '所有录音转写与向量检索均存储在你的本地服务器中',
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

  Widget _buildError() {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Container(
          padding: const EdgeInsets.all(24),
          decoration: OmiTheme.cardDecoration(),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              Container(
                width: 52,
                height: 52,
                decoration: BoxDecoration(
                  color: OmiTheme.danger.withValues(alpha: 0.1),
                  shape: BoxShape.circle,
                ),
                child: const Icon(Icons.cloud_off_rounded, color: OmiTheme.danger, size: 26),
              ),
              const SizedBox(height: 12),
              Text(
                _error!,
                textAlign: TextAlign.center,
                style: const TextStyle(
                  fontSize: 14,
                  color: OmiTheme.textPrimary,
                  height: 1.5,
                ),
              ),
              const SizedBox(height: 16),
              Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: <Widget>[
                  FilledButton(onPressed: _loadConversations, child: const Text('重新加载')),
                  const SizedBox(width: 10),
                  OutlinedButton(
                    onPressed: widget.onGoLogin,
                    style: OutlinedButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 14),
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
                    ),
                    child: const Text('检查节点'),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildConversationList() {
    if (_conversations.isEmpty) {
      return ListView(
        padding: const EdgeInsets.all(24),
        children: <Widget>[
          Container(
            padding: const EdgeInsets.symmetric(vertical: 42, horizontal: 20),
            decoration: OmiTheme.cardDecoration(),
            child: const Column(
              children: <Widget>[
                Icon(Icons.history_toggle_off_rounded, size: 40, color: OmiTheme.textMuted),
                SizedBox(height: 10),
                Text('暂无历史记录', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w600)),
                SizedBox(height: 4),
                Text(
                  '在「设备」页连接硬件或模拟录制后会自动归档到这里',
                  style: TextStyle(fontSize: 13, color: OmiTheme.textSecondary),
                ),
              ],
            ),
          ),
        ],
      );
    }

    return ListView.separated(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
      itemCount: _conversations.length,
      separatorBuilder: (_, __) => const SizedBox(height: 12),
      itemBuilder: (_, int idx) {
        final ConversationItem item = _conversations[idx];
        return InkWell(
          borderRadius: BorderRadius.circular(20),
          onTap: () => widget.onOpenConversation(item.id),
          child: Container(
            padding: const EdgeInsets.all(16),
            decoration: OmiTheme.cardDecoration(),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Row(
                  children: <Widget>[
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                      decoration: BoxDecoration(
                        color: const Color(0xFFEFF6FF),
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Text(
                        '#${item.id}',
                        style: const TextStyle(
                          fontSize: 11.5,
                          fontWeight: FontWeight.w700,
                          color: OmiTheme.primary,
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Text(
                      OmiTheme.formatDateTime(item.startedAt),
                      style: const TextStyle(fontSize: 12, color: OmiTheme.textMuted),
                    ),
                    const Spacer(),
                    Text(
                      OmiTheme.formatDurationMs(item.durationMs),
                      style: const TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: OmiTheme.textSecondary,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                Text(
                  item.title.isEmpty ? '未命名语音记录' : item.title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    fontSize: 15.5,
                    fontWeight: FontWeight.w700,
                    color: OmiTheme.textPrimary,
                  ),
                ),
                if (item.summary.isNotEmpty) ...<Widget>[
                  const SizedBox(height: 6),
                  Text(
                    item.summary,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontSize: 13.5,
                      color: OmiTheme.textSecondary,
                      height: 1.45,
                    ),
                  ),
                ],
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _buildSearchList() {
    if (_searchHits.isEmpty) {
      return const Center(
        child: Text('没有匹配的历史记忆片段', style: TextStyle(color: OmiTheme.textSecondary)),
      );
    }
    return ListView.separated(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
      itemCount: _searchHits.length,
      separatorBuilder: (_, __) => const SizedBox(height: 10),
      itemBuilder: (_, int idx) {
        final MemorySnippet hit = _searchHits[idx];
        final int pct = (hit.score * 100).clamp(0, 100).round();
        return InkWell(
          borderRadius: BorderRadius.circular(18),
          onTap: () => widget.onOpenConversation(hit.conversationId),
          child: Container(
            padding: const EdgeInsets.all(15),
            decoration: OmiTheme.cardDecoration(radius: 18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Row(
                  children: <Widget>[
                    Text(
                      '记录 #${hit.conversationId} · ${hit.speakerLabel}',
                      style: const TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: OmiTheme.primary,
                      ),
                    ),
                    const Spacer(),
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                      decoration: BoxDecoration(
                        color: const Color(0xFFECFDF5),
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Text(
                        '相关度 $pct%',
                        style: const TextStyle(
                          fontSize: 11.5,
                          fontWeight: FontWeight.w600,
                          color: Color(0xFF047857),
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  hit.text,
                  style: const TextStyle(
                    fontSize: 14,
                    color: OmiTheme.textPrimary,
                    height: 1.5,
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}
