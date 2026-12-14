import 'package:material_ui/material_ui.dart';

import '../sync/omi_api_client.dart';
import 'app_theme.dart';

/// Conversation detail screen showing AI summary, extracted action items, and timestamped transcript.
class ConversationDetailPage extends StatefulWidget {
  const ConversationDetailPage({
    super.key,
    required this.serverUrl,
    required this.jwtToken,
    required this.conversationId,
  });

  final String serverUrl;
  final String jwtToken;
  final int conversationId;

  @override
  State<ConversationDetailPage> createState() => _ConversationDetailPageState();
}

class _ConversationDetailPageState extends State<ConversationDetailPage> {
  final OmiApiClient _api = OmiApiClient();
  ConversationDetailData? _detail;
  String? _error;
  bool _loading = true;
  final Set<int> _checkedActions = <int>{};

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _api.close();
    super.dispose();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final ConversationDetailData data = await _api.getConversationDetail(
        serverUrl: widget.serverUrl,
        jwtToken: widget.jwtToken,
        conversationId: widget.conversationId,
      );
      if (mounted) {
        setState(() {
          _detail = data;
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
        title: Text('记录 #${widget.conversationId}'),
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _error != null
              ? Center(
                  child: Padding(
                    padding: const EdgeInsets.all(24),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: <Widget>[
                        Text(_error!, style: const TextStyle(color: OmiTheme.danger)),
                        const SizedBox(height: 12),
                        FilledButton(onPressed: _load, child: const Text('重试')),
                      ],
                    ),
                  ),
                )
              : _buildContent(_detail!),
    );
  }

  Widget _buildContent(ConversationDetailData data) {
    final ConversationItem conv = data.conversation;
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
      children: <Widget>[
        Container(
          padding: const EdgeInsets.all(18),
          decoration: OmiTheme.cardDecoration(),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(
                conv.title.isEmpty ? '未命名语音记录' : conv.title,
                style: const TextStyle(
                  fontSize: 18,
                  fontWeight: FontWeight.w700,
                  color: OmiTheme.textPrimary,
                  height: 1.35,
                ),
              ),
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: <Widget>[
                  _metaChip(Icons.schedule_rounded, OmiTheme.formatDateTime(conv.startedAt)),
                  _metaChip(Icons.timer_outlined, OmiTheme.formatDurationMs(conv.durationMs)),
                  _metaChip(Icons.sensors_rounded, conv.source),
                ],
              ),
              if (conv.summary.isNotEmpty) ...<Widget>[
                const SizedBox(height: 14),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: const Color(0xFFF0F6FF),
                    borderRadius: BorderRadius.circular(14),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      const Row(
                        children: <Widget>[
                          Icon(Icons.auto_awesome_rounded, size: 15, color: OmiTheme.primary),
                          SizedBox(width: 6),
                          Text(
                            '核心摘要',
                            style: TextStyle(
                              fontSize: 13,
                              fontWeight: FontWeight.w700,
                              color: OmiTheme.primary,
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 6),
                      Text(
                        conv.summary,
                        style: const TextStyle(
                          fontSize: 14,
                          color: OmiTheme.textPrimary,
                          height: 1.55,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ],
          ),
        ),
        if (data.actionItems.isNotEmpty) ...<Widget>[
          const SizedBox(height: 16),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: OmiTheme.cardDecoration(),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                const Text(
                  '提取待办',
                  style: TextStyle(
                    fontSize: 15.5,
                    fontWeight: FontWeight.w700,
                    color: OmiTheme.textPrimary,
                  ),
                ),
                const SizedBox(height: 8),
                ...data.actionItems.map((ActionTaskItem item) {
                  final bool done = item.completed || _checkedActions.contains(item.id);
                  return CheckboxListTile(
                    value: done,
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    controlAffinity: ListTileControlAffinity.leading,
                    title: Text(
                      item.description,
                      style: TextStyle(
                        fontSize: 14,
                        decoration: done ? TextDecoration.lineThrough : null,
                        color: done ? OmiTheme.textMuted : OmiTheme.textPrimary,
                      ),
                    ),
                    onChanged: (bool? v) {
                      setState(() {
                        if (v == true) {
                          _checkedActions.add(item.id);
                        } else {
                          _checkedActions.remove(item.id);
                        }
                      });
                    },
                  );
                }),
              ],
            ),
          ),
        ],
        const SizedBox(height: 16),
        Container(
          padding: const EdgeInsets.all(16),
          decoration: OmiTheme.cardDecoration(),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(
                '完整逐字稿 (${data.segments.length})',
                style: const TextStyle(
                  fontSize: 15.5,
                  fontWeight: FontWeight.w700,
                  color: OmiTheme.textPrimary,
                ),
              ),
              const SizedBox(height: 12),
              if (data.segments.isEmpty)
                const Text('暂无转写片段', style: TextStyle(color: OmiTheme.textMuted))
              else
                ListView.separated(
                  shrinkWrap: true,
                  physics: const NeverScrollableScrollPhysics(),
                  itemCount: data.segments.length,
                  separatorBuilder: (_, __) => const Divider(height: 20, color: OmiTheme.divider),
                  itemBuilder: (_, int idx) {
                    final SegmentItem seg = data.segments[idx];
                    return Column(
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
                                seg.speakerLabel,
                                style: const TextStyle(
                                  fontSize: 11.5,
                                  fontWeight: FontWeight.w600,
                                  color: OmiTheme.primary,
                                ),
                              ),
                            ),
                            const SizedBox(width: 8),
                            Text(
                              '${OmiTheme.formatMmSs(seg.startMs / 1000.0)} - ${OmiTheme.formatMmSs(seg.endMs / 1000.0)}',
                              style: const TextStyle(fontSize: 11.5, color: OmiTheme.textMuted),
                            ),
                          ],
                        ),
                        const SizedBox(height: 6),
                        Text(
                          seg.text,
                          style: const TextStyle(
                            fontSize: 14.5,
                            color: OmiTheme.textPrimary,
                            height: 1.55,
                          ),
                        ),
                      ],
                    );
                  },
                ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _metaChip(IconData icon, String label) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
      decoration: BoxDecoration(
        color: OmiTheme.canvas,
        borderRadius: BorderRadius.circular(10),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: <Widget>[
          Icon(icon, size: 13.5, color: OmiTheme.textSecondary),
          const SizedBox(width: 4),
          Text(label, style: const TextStyle(fontSize: 12, color: OmiTheme.textSecondary)),
        ],
      ),
    );
  }
}
