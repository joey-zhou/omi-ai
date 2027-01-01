<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import zhCN from 'ant-design-vue/es/locale/zh_CN';
import { message } from 'ant-design-vue';
import {
  BellOutlined,
  CameraOutlined,
  CheckSquareOutlined,
  ClockCircleOutlined,
  CompassOutlined,
  DownOutlined,
  DownloadOutlined,
  EditOutlined,
  FileTextOutlined,
  LogoutOutlined,
  ReloadOutlined,
  SearchOutlined,
  SettingOutlined,
  SoundOutlined,
  TeamOutlined,
  UploadOutlined,
  UserOutlined
} from '@ant-design/icons-vue';
import type {
  ActionItem,
  AttachmentSummary,
  AuthUser,
  ConversationDetail,
  ConversationSummary,
  DeviceProfile,
  LoginResult,
  MemoryMatch,
  SpeakerSummary,
  SummaryStreamEvent,
  TeamSpace,
  TranscriptSegment,
  VisionFrame
} from './api/omiApi';
import {
  assignConversationSpace,
  buildAuthorizedUrl,
  clearStoredSession,
  fetchConversationDetail,
  fetchWorkspaceConversations,
  getRuntimeSettings,
  importObsidianMarkdown,
  listAttachments,
  listConversationFrames,
  listSpaces,
  listSpeakers,
  loadStoredSession,
  renameSpeaker,
  saveStoredSession,
  searchMemories,
  toggleActionItem
} from './api/omiApi';
import AskMemoryPanel from './components/AskMemoryPanel.vue';
import LiveMicRecorder from './components/LiveMicRecorder.vue';
import LoginView from './components/LoginView.vue';
import PdfPreviewPanel from './components/PdfPreviewPanel.vue';
import SettingsAndDigestModal from './components/SettingsAndDigestModal.vue';
import WaveformPlayer from './components/WaveformPlayer.vue';
import WorkspaceExtrasModal from './components/WorkspaceExtrasModal.vue';

const session = loadStoredSession();
const token = ref(session.token);
const currentUser = ref<AuthUser | null>(session.user);

const leftTab = ref<'timeline' | 'search'>('timeline');
const filterDate = ref('');
const filterDevice = ref('');
const filterKeyword = ref('');
const loadingList = ref(false);
const conversations = ref<ConversationSummary[]>([]);
const devices = ref<string[]>([]);
const deviceProfiles = ref<DeviceProfile[]>([]);

const semanticQuery = ref('');
const searchingMemory = ref(false);
const semanticResults = ref<MemoryMatch[]>([]);

const selectedId = ref<number | null>(null);
const loadingDetail = ref(false);
const detail = ref<ConversationDetail | null>(null);
const attachments = ref<AttachmentSummary[]>([]);
const frames = ref<VisionFrame[]>([]);
const knownSpeakers = ref<SpeakerSummary[]>([]);

const waveformRef = ref<InstanceType<typeof WaveformPlayer> | null>(null);
const currentAudioMs = ref(-1);

const renameModalOpen = ref(false);
const renameOldLabel = ref('');
const renameNewName = ref('');
const renameRetroactive = ref(true);
const renaming = ref(false);

const previewFrame = ref<VisionFrame | null>(null);

const spaces = ref<TeamSpace[]>([]);
const activeSpaceId = ref<number | null>(null);
const spaceModalOpen = ref(false);
const webhookModalOpen = ref(false);
const settingsModalOpen = ref(false);
const settingsInitialTab = ref<'llm' | 'devices' | 'sinks' | 'models' | 'mcp'>('llm');
const asrReady = ref(true);
const asrStatusMessage = ref('');
const digestModalOpen = ref(false);
const modelPullCommand = 'python scripts/download_clean_models.py --hf-endpoint https://hf-mirror.com';
const mdImportRef = ref<HTMLInputElement | null>(null);
const importingMd = ref(false);
const liveRecording = ref(false);
const liveCaptions = ref<Array<{ speaker: string; text: string }>>([]);
const streamingSummary = ref<{ active: boolean; title: string; text: string; actions: string[] }>({
  active: false,
  title: '',
  text: '',
  actions: []
});

const deviceNameByUid = computed(() => {
  const map: Record<string, string> = {};
  for (const d of deviceProfiles.value) {
    map[d.deviceUid] = d.displayName || d.deviceUid;
  }
  return map;
});

function deviceDisplayName(uid: string | null | undefined, fallback?: string): string {
  if (!uid) return fallback || 'omi';
  return deviceNameByUid.value[uid] || uid;
}

const speakerPalette = [
  { bg: '#e0ecff', fg: '#1d4ed8' },
  { bg: '#dcfce7', fg: '#15803d' },
  { bg: '#fef3c7', fg: '#b45309' },
  { bg: '#f3e8ff', fg: '#7e22ce' },
  { bg: '#ffe4e6', fg: '#be123c' },
  { bg: '#cffafe', fg: '#0e7490' }
];

const distinctSpeakers = computed(() => {
  const segs = detail.value?.segments ?? [];
  const seen = new Set<string>();
  const list: string[] = [];
  for (const s of segs) {
    if (s.speakerLabel && !seen.has(s.speakerLabel)) {
      seen.add(s.speakerLabel);
      list.push(s.speakerLabel);
    }
  }
  return list;
});

function speakerColor(label: string): { bg: string; fg: string } {
  const idx = distinctSpeakers.value.indexOf(label);
  if (idx >= 0) {
    return speakerPalette[idx % speakerPalette.length];
  }
  let hash = 0;
  for (let i = 0; i < label.length; i += 1) {
    hash = (hash * 31 + label.charCodeAt(i)) >>> 0;
  }
  return speakerPalette[hash % speakerPalette.length];
}

const audioUrl = computed(() => {
  if (!detail.value || !detail.value.conversation.audioPath || !token.value) {
    return '';
  }
  return buildAuthorizedUrl(`/v1/conversations/${detail.value.conversation.id}/audio`, token.value);
});

const completedActionCount = computed(() => {
  return (detail.value?.actionItems ?? []).filter((item) => item.completed).length;
});

const hasActiveFilter = computed(() => {
  return Boolean(filterDate.value || filterDevice.value || filterKeyword.value.trim());
});

function formatDateTime(iso: string | null): string {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function formatDuration(ms: number): string {
  const totalSec = Math.max(0, Math.round(ms / 1000));
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return m > 0 ? `${m}分${s}秒` : `${s}秒`;
}

function formatMsClock(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

function handleAuthFailure(err: unknown) {
  const msg = err instanceof Error ? err.message : '请求失败';
  if (msg.includes('登录状态已失效')) {
    logout();
    message.warning('登录状态已过期，请重新登录');
    return;
  }
  message.error(msg);
}

function onAuthenticated(result: LoginResult) {
  token.value = result.token;
  currentUser.value = result.user;
  saveStoredSession(result.token, result.user);
  void loadWorkspace();
}

function logout() {
  clearStoredSession();
  token.value = '';
  currentUser.value = null;
  conversations.value = [];
  detail.value = null;
  selectedId.value = null;
  attachments.value = [];
  frames.value = [];
  semanticResults.value = [];
}

async function loadTimeline(keepSelection = true) {
  if (!token.value) return;
  loadingList.value = true;
  try {
    const res = await fetchWorkspaceConversations(token.value, {
      spaceId: activeSpaceId.value,
      date: filterDate.value || undefined,
      deviceId: filterDevice.value || undefined,
      q: filterKeyword.value.trim() || undefined
    });
    conversations.value = res.conversations;
    devices.value = res.devices;
    if (res.deviceProfiles) {
      deviceProfiles.value = res.deviceProfiles;
    }
    if (res.conversations.length === 0) {
      if (!keepSelection) {
        selectedId.value = null;
        detail.value = null;
      }
      return;
    }
    const stillPresent = selectedId.value && res.conversations.some((c) => c.id === selectedId.value);
    if (!keepSelection || !stillPresent) {
      await selectConversation(res.conversations[0].id);
    }
  } catch (err) {
    handleAuthFailure(err);
  } finally {
    loadingList.value = false;
  }
}

async function loadKnownSpeakers() {
  if (!token.value) return;
  try {
    knownSpeakers.value = await listSpeakers(token.value);
  } catch {
    // Non-blocking speaker suggestion list
  }
}

async function loadSpaces() {
  if (!token.value) return;
  try {
    spaces.value = await listSpaces(token.value);
  } catch {
    // Non-blocking team space list
  }
}

async function loadRuntimeStatus() {
  if (!token.value) return;
  try {
    const cfg = await getRuntimeSettings(token.value);
    asrReady.value = cfg.asrReady;
    asrStatusMessage.value = cfg.asrStatusMessage;
  } catch {
    // Non-blocking readiness check
  }
}

async function copyModelPullCommand() {
  try {
    await navigator.clipboard.writeText(modelPullCommand);
    message.success('已复制洁净模型拉取命令');
  } catch {
    message.warning(`请手动执行：${modelPullCommand}`);
  }
}

function openAsrSettings() {
  settingsInitialTab.value = 'llm';
  settingsModalOpen.value = true;
}

async function loadWorkspace() {
  await Promise.all([loadSpaces(), loadTimeline(false), loadKnownSpeakers(), loadRuntimeStatus()]);
}

function onSpaceSwitch(val: number | string | null) {
  activeSpaceId.value = val === '' || val == null ? null : Number(val);
  semanticResults.value = [];
  void loadTimeline(false);
}

async function onSpacesChanged(selectId?: number) {
  await loadSpaces();
  if (selectId != null) {
    activeSpaceId.value = selectId;
    await loadTimeline(false);
  }
}

async function onAssignConvSpace(val: number | string | null) {
  if (!detail.value || !token.value) return;
  const target = val === '' || val == null ? null : Number(val);
  try {
    const updated = await assignConversationSpace(token.value, detail.value.conversation.id, target);
    detail.value.conversation.spaceId = updated.spaceId;
    message.success(target == null ? '已移回个人空间' : '已同步至所选团队空间');
    await Promise.all([loadSpaces(), loadTimeline(true)]);
  } catch (err) {
    handleAuthFailure(err);
  }
}

function downloadObsidianVault() {
  if (!token.value) return;
  const path =
    activeSpaceId.value != null
      ? `/v1/export/obsidian?space_id=${activeSpaceId.value}`
      : '/v1/export/obsidian';
  window.open(buildAuthorizedUrl(path, token.value), '_blank');
}

function downloadSingleMarkdown() {
  if (!detail.value || !token.value) return;
  window.open(buildAuthorizedUrl(`/v1/conversations/${detail.value.conversation.id}/markdown`, token.value), '_blank');
}

function triggerMdImport() {
  mdImportRef.value?.click();
}

async function onMdPicked(evt: Event) {
  const input = evt.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || !token.value) return;
  importingMd.value = true;
  try {
    const res = await importObsidianMarkdown(token.value, file, activeSpaceId.value);
    message.success(
      res.action === 'UPDATED'
        ? `已双向回写笔记「${res.title}」（同步待办 ${res.syncedActionItems} 条）`
        : `已导入 Obsidian 笔记「${res.title}」`
    );
    await loadTimeline(false);
    await selectConversation(res.conversationId);
  } catch (err) {
    handleAuthFailure(err);
  } finally {
    importingMd.value = false;
  }
}

async function selectConversation(conversationId: number) {
  if (!token.value) return;
  selectedId.value = conversationId;
  currentAudioMs.value = -1;
  loadingDetail.value = true;
  try {
    const [convDetail, convAttachments, convFrames] = await Promise.all([
      fetchConversationDetail(token.value, conversationId),
      listAttachments(token.value, conversationId),
      listConversationFrames(token.value, conversationId)
    ]);
    detail.value = convDetail;
    attachments.value = convAttachments;
    frames.value = convFrames;
  } catch (err) {
    handleAuthFailure(err);
  } finally {
    loadingDetail.value = false;
  }
}

function resetFilters() {
  filterDate.value = '';
  filterDevice.value = '';
  filterKeyword.value = '';
  void loadTimeline(false);
}

async function runSemanticSearch() {
  const q = semanticQuery.value.trim();
  if (!q || !token.value) return;
  searchingMemory.value = true;
  try {
    semanticResults.value = await searchMemories(token.value, q, activeSpaceId.value);
  } catch (err) {
    handleAuthFailure(err);
  } finally {
    searchingMemory.value = false;
  }
}

function seekSegment(seg: TranscriptSegment) {
  currentAudioMs.value = seg.startMs;
  waveformRef.value?.seekToMs(seg.startMs);
}

function isSegmentPlaying(seg: TranscriptSegment): boolean {
  if (currentAudioMs.value < 0) return false;
  return currentAudioMs.value >= seg.startMs && currentAudioMs.value <= Math.max(seg.endMs, seg.startMs + 800);
}

function openRenameModal(label: string) {
  renameOldLabel.value = label;
  renameNewName.value = label.startsWith('Speaker ') ? '' : label;
  renameRetroactive.value = true;
  renameModalOpen.value = true;
}

async function confirmRenameSpeaker() {
  const targetName = renameNewName.value.trim();
  if (!targetName || !detail.value || !token.value) {
    message.warning('请输入说话人姓名');
    return;
  }
  renaming.value = true;
  try {
    const res = await renameSpeaker(
      token.value,
      detail.value.conversation.id,
      renameOldLabel.value,
      targetName,
      renameRetroactive.value
    );
    renameModalOpen.value = false;
    message.success(
      `已重命名为「${res.name}」（本会话 ${res.updatedCurrentSegments} 段，历史回写 ${res.updatedHistoricalSegments} 段）`
    );
    await Promise.all([
      selectConversation(detail.value.conversation.id),
      loadTimeline(true),
      loadKnownSpeakers()
    ]);
  } catch (err) {
    handleAuthFailure(err);
  } finally {
    renaming.value = false;
  }
}

function handleActionCheck(item: ActionItem, evt: { target: { checked?: boolean } }) {
  void onToggleAction(item, Boolean(evt.target.checked));
}

async function onToggleAction(item: ActionItem, checked: boolean) {
  if (!token.value) return;
  const previous = item.completed;
  item.completed = checked;
  try {
    await toggleActionItem(token.value, item.id, checked);
  } catch (err) {
    item.completed = previous;
    handleAuthFailure(err);
  }
}

function onAttachmentUploaded(item: AttachmentSummary) {
  attachments.value = [item, ...attachments.value];
}

function onRecordingState(active: boolean) {
  liveRecording.value = active;
  if (active) {
    liveCaptions.value = [];
    streamingSummary.value = { active: false, title: '', text: '', actions: [] };
  }
}

function onSummaryEvent(evt: SummaryStreamEvent) {
  if (evt.type === 'memory_processing_started') {
    streamingSummary.value = { active: true, title: '', text: '', actions: [] };
  } else if (evt.type === 'summary_title' && evt.title) {
    streamingSummary.value.active = true;
    streamingSummary.value.title = evt.title;
  } else if (evt.type === 'summary_delta' && evt.delta) {
    streamingSummary.value.active = true;
    streamingSummary.value.text += evt.delta;
  } else if (evt.type === 'action_item' && evt.action_item) {
    streamingSummary.value.active = true;
    streamingSummary.value.actions = [...streamingSummary.value.actions, evt.action_item];
  } else if (evt.type === 'summary_done') {
    streamingSummary.value.active = false;
  }
}

function onLiveSegment(seg: { speaker: string; text: string }) {
  liveCaptions.value = [...liveCaptions.value.slice(-5), seg];
}

async function onRecordedConversationReady(conversationId: number) {
  liveCaptions.value = [];
  streamingSummary.value = { active: false, title: '', text: '', actions: [] };
  await loadTimeline(false);
  await selectConversation(conversationId);
}

function frameImgUrl(frame: VisionFrame): string {
  return buildAuthorizedUrl(frame.imageUrl, token.value);
}

onMounted(() => {
  if (token.value) {
    void loadWorkspace();
  }
});
</script>

<template>
  <a-config-provider :locale="zhCN" :theme="{ token: { colorPrimary: '#1d63ed', borderRadius: 10 } }">
    <LoginView v-if="!token" @authenticated="onAuthenticated" />

    <div v-else class="omi-shell">
      <header class="omi-topbar">
        <div class="omi-brand">
          <div class="omi-brand-badge">O</div>
          <span>Omi AI 记忆工作台</span>
          <a-select
            :value="activeSpaceId ?? ''"
            size="small"
            style="width: 158px; margin-left: 6px"
            @change="onSpaceSwitch"
          >
            <a-select-option value="">个人私有空间</a-select-option>
            <a-select-option v-for="sp in spaces" :key="sp.id" :value="sp.id">
              {{ sp.name }} ({{ sp.conversationCount }})
            </a-select-option>
          </a-select>
        </div>

        <div class="topbar-actions">
          <LiveMicRecorder
            :token="token"
            :space-id="activeSpaceId"
            @recording-state="onRecordingState"
            @live-segment="onLiveSegment"
            @summary-event="onSummaryEvent"
            @conversation-ready="onRecordedConversationReady"
          />
          <a-button size="small" @click="digestModalOpen = true">
            <template #icon><FileTextOutlined /></template>
            记忆周报
          </a-button>
          <a-dropdown placement="bottomRight">
            <a-button size="small" :loading="importingMd">
              协作与同步 <DownOutlined />
            </a-button>
            <template #overlay>
              <a-menu>
                <a-menu-item key="spaces" @click="spaceModalOpen = true">
                  <TeamOutlined /> 团队共享空间与权限
                </a-menu-item>
                <a-menu-item key="webhook" @click="webhookModalOpen = true">
                  <BellOutlined /> Webhook 群机器人推送
                </a-menu-item>
                <a-menu-divider />
                <a-menu-item key="vault" @click="downloadObsidianVault">
                  <DownloadOutlined /> 导出 Obsidian Vault (.zip)
                </a-menu-item>
                <a-menu-item key="import-md" @click="triggerMdImport">
                  <UploadOutlined /> 导入 Markdown 双向回写
                </a-menu-item>
              </a-menu>
            </template>
          </a-dropdown>
          <input ref="mdImportRef" type="file" accept=".md,text/markdown,text/plain" style="display: none" @change="onMdPicked" />
          <a-button size="small" @click="settingsInitialTab = 'llm'; settingsModalOpen = true">
            <template #icon><SettingOutlined /></template>
            设置 / MCP
          </a-button>
          <span class="user-pill">
            <UserOutlined />
            {{ currentUser?.displayName || currentUser?.username || '用户' }}
          </span>
          <a-button size="small" type="text" danger @click="logout">
            <template #icon><LogoutOutlined /></template>
            退出
          </a-button>
        </div>
      </header>

      <div v-if="!asrReady" class="asr-alert-banner">
        <span>{{ asrStatusMessage || '语音转写未就绪：未挂载本地 ASR 权重且未配置服务 Key，不会生成模拟文本。' }}</span>
        <div class="asr-alert-actions">
          <a-button size="small" @click="copyModelPullCommand">复制拉取命令</a-button>
          <a-button size="small" type="primary" @click="openAsrSettings">配置 Key / 本地侧车</a-button>
        </div>
      </div>

      <main class="omi-workspace">
        <!-- Left Column: Timeline & Global Semantic Search -->
        <section class="omi-col">
          <div class="col-head">
            <div class="omi-pill-tabs">
              <button class="omi-pill-tab" :class="{ active: leftTab === 'timeline' }" @click="leftTab = 'timeline'">
                对话时间轴
              </button>
              <button class="omi-pill-tab" :class="{ active: leftTab === 'search' }" @click="leftTab = 'search'">
                语义搜索
              </button>
            </div>

            <template v-if="leftTab === 'timeline'">
              <a-input
                v-model:value="filterKeyword"
                size="middle"
                allow-clear
                placeholder="筛选标题、摘要或设备…"
                style="margin-top: 10px"
                @pressEnter="loadTimeline(false)"
                @change="!filterKeyword && loadTimeline(false)"
              >
                <template #prefix><SearchOutlined style="color: #94a3b8" /></template>
              </a-input>

              <div class="filter-row">
                <input
                  v-model="filterDate"
                  type="date"
                  class="native-date-input"
                  title="按日期筛选"
                  @change="loadTimeline(false)"
                />
                <a-select
                  v-model:value="filterDevice"
                  size="small"
                  style="flex: 1; min-width: 0"
                  placeholder="全部设备"
                  @change="loadTimeline(false)"
                >
                  <a-select-option value="">全部设备</a-select-option>
                  <a-select-option v-for="dev in devices" :key="dev" :value="dev">{{ deviceDisplayName(dev) }}</a-select-option>
                </a-select>
                <button v-if="hasActiveFilter" class="filter-reset" @click="resetFilters">重置</button>
              </div>
            </template>

            <template v-else>
              <div class="semantic-bar">
                <a-input
                  v-model:value="semanticQuery"
                  placeholder="输入关键词或问题检索 Qdrant…"
                  @pressEnter="runSemanticSearch"
                />
                <a-button type="primary" :loading="searchingMemory" @click="runSemanticSearch">搜索</a-button>
              </div>
            </template>
          </div>

          <div class="omi-col-scroll">
            <template v-if="leftTab === 'timeline'">
              <div v-if="loadingList" class="empty-hint">正在加载对话时间轴…</div>
              <div v-else-if="conversations.length === 0" class="empty-hint">
                暂无匹配的录音记忆
              </div>
              <div
                v-for="conv in conversations"
                :key="conv.id"
                class="omi-conv-card"
                :class="{ selected: conv.id === selectedId }"
                @click="selectConversation(conv.id)"
              >
                <div class="conv-title">{{ conv.title || `录音记录 #${conv.id}` }}</div>
                <div class="conv-meta">
                  <span>{{ formatDateTime(conv.startedAt) }}</span>
                  <span>{{ formatDuration(conv.durationMs) }}</span>
                </div>
                <div v-if="conv.summary" class="conv-summary">{{ conv.summary }}</div>
                <div class="conv-tags">
                  <span class="mini-tag">{{ deviceDisplayName(conv.deviceId, conv.source) }}</span>
                  <span class="mini-tag">{{ conv.language }}</span>
                </div>
              </div>
            </template>

            <template v-else>
              <div v-if="searchingMemory" class="empty-hint">正在执行 Qdrant 向量检索…</div>
              <div v-else-if="semanticResults.length === 0" class="empty-hint">
                输入关键词检索历史转写、会议附件与视觉记录
              </div>
              <div
                v-for="item in semanticResults"
                :key="item.pointId"
                class="omi-conv-card"
                :class="{ selected: item.conversationId === selectedId }"
                @click="selectConversation(item.conversationId)"
              >
                <div class="conv-meta" style="margin-bottom: 6px">
                  <span
                    class="omi-speaker-chip"
                    :style="{
                      background: speakerColor(item.speakerLabel).bg,
                      color: speakerColor(item.speakerLabel).fg
                    }"
                  >
                    {{ item.speakerLabel }}
                  </span>
                  <span class="score-pill">匹配 {{ Math.round(item.score * 100) }}%</span>
                </div>
                <div class="semantic-text">{{ item.text }}</div>
                <div class="conv-tags" style="margin-top: 6px">
                  <span class="mini-tag">记录 #{{ item.conversationId }}</span>
                </div>
              </div>
            </template>
          </div>
        </section>

        <!-- Center Column: Live Mic Banner, Waveform Player, Speaker Chips, Vision Frames, Transcript, Ask Memory -->
        <section class="omi-col">
          <div v-if="liveRecording" class="live-mic-banner">
            <div class="live-mic-head">
              <span class="live-dot" />
              <strong>浏览器实时麦克风直录中（WS /v4/listen · 16 kHz PCM）</strong>
            </div>
            <div v-if="liveCaptions.length === 0" class="live-mic-sub">
              请直接说话，静默后将实时输出转写片段；点击顶部红色停止按钮即可归档并生成纪要。
            </div>
            <div v-else class="live-captions">
              <div v-for="(c, i) in liveCaptions" :key="i" class="live-caption-line">
                <strong>{{ c.speaker }}：</strong>{{ c.text }}
              </div>
            </div>
          </div>

          <div v-if="streamingSummary.active || streamingSummary.text" class="live-mic-banner" style="border-color: #bfdbfe">
            <div class="live-mic-head" style="color: #1d4ed8">
              <strong>{{ streamingSummary.title || '正在生成流式摘要…' }}</strong>
            </div>
            <div v-if="streamingSummary.text" class="live-mic-sub" style="white-space: pre-wrap">{{ streamingSummary.text }}</div>
            <div v-if="streamingSummary.actions.length > 0" class="conv-tags" style="margin-top: 6px; flex-wrap: wrap">
              <span v-for="(item, i) in streamingSummary.actions" :key="i" class="mini-tag">☐ {{ item }}</span>
            </div>
          </div>

          <template v-if="detail">
            <div class="center-header">
              <div class="center-title-wrap">
                <h2 class="center-title">{{ detail.conversation.title || `录音记录 #${detail.conversation.id}` }}</h2>
                <div class="center-sub">
                  <span><ClockCircleOutlined /> {{ formatDateTime(detail.conversation.startedAt) }}</span>
                  <span><SoundOutlined /> {{ formatDuration(detail.conversation.durationMs) }}</span>
                  <span>设备：{{ deviceDisplayName(detail.conversation.deviceId, detail.conversation.source) }}</span>
                </div>
              </div>
              <div class="center-header-actions">
                <a-select
                  v-if="spaces.length > 0"
                  :value="detail.conversation.spaceId ?? ''"
                  size="small"
                  style="width: 126px"
                  title="归属知识空间"
                  @change="onAssignConvSpace"
                >
                  <a-select-option value="">仅个人可见</a-select-option>
                  <a-select-option v-for="sp in spaces" :key="sp.id" :value="sp.id">
                    {{ sp.name }}
                  </a-select-option>
                </a-select>
                <a-button size="small" title="导出 Obsidian Markdown" @click="downloadSingleMarkdown">
                  <template #icon><DownloadOutlined /></template>
                  MD
                </a-button>
                <a-button size="small" :loading="loadingDetail" @click="selectConversation(detail.conversation.id)">
                  <template #icon><ReloadOutlined /></template>
                </a-button>
              </div>
            </div>

            <div class="center-top-stack">
              <WaveformPlayer
                ref="waveformRef"
                :audio-url="audioUrl"
                @timeupdate="(ms) => (currentAudioMs = ms)"
              />

              <div v-if="distinctSpeakers.length > 0" class="speaker-bar">
                <span class="speaker-bar-label">说话人（点击改名）：</span>
                <button
                  v-for="sp in distinctSpeakers"
                  :key="sp"
                  class="omi-speaker-chip"
                  :style="{ background: speakerColor(sp).bg, color: speakerColor(sp).fg }"
                  @click="openRenameModal(sp)"
                >
                  {{ sp }}
                  <EditOutlined style="font-size: 11px" />
                </button>
              </div>

              <div v-if="frames.length > 0" class="vision-strip">
                <div class="vision-strip-label">
                  <CameraOutlined style="color: #0ea5e9" />
                  <span>Omi Glass 视觉帧（{{ frames.length }}）</span>
                </div>
                <div class="vision-thumbs">
                  <button
                    v-for="frame in frames"
                    :key="frame.id"
                    class="vision-thumb-btn"
                    @click="previewFrame = frame"
                  >
                    <img :src="frameImgUrl(frame)" :alt="frame.sceneCaption || 'Omi Glass frame'" />
                    <span class="vision-thumb-caption">{{ frame.sceneCaption || formatDateTime(frame.capturedAt) }}</span>
                  </button>
                </div>
              </div>
            </div>

            <div class="omi-col-scroll transcript-list">
              <div v-if="detail.segments.length === 0" class="empty-hint">本记录暂无转写片段</div>
              <div
                v-for="seg in detail.segments"
                :key="seg.id"
                class="omi-segment-row"
                :class="{ playing: isSegmentPlaying(seg) }"
                @click="seekSegment(seg)"
              >
                <div class="seg-head">
                  <div class="seg-head-left">
                    <button
                      class="omi-speaker-chip"
                      :style="{
                        background: speakerColor(seg.speakerLabel).bg,
                        color: speakerColor(seg.speakerLabel).fg
                      }"
                      title="点击修改说话人名称并回写历史片段"
                      @click.stop="openRenameModal(seg.speakerLabel)"
                    >
                      {{ seg.speakerLabel }}
                      <EditOutlined style="font-size: 10px" />
                    </button>
                    <span v-if="seg.doaAngleDeg != null" class="doa-pill" title="ReSpeaker XVF3800 360° 空间声源方位角">
                      <CompassOutlined /> {{ seg.doaAngleDeg }}°
                    </span>
                  </div>
                  <span class="seg-time">{{ formatMsClock(seg.startMs) }} - {{ formatMsClock(seg.endMs) }}</span>
                </div>
                <div class="seg-text">{{ seg.text }}</div>
              </div>
            </div>
          </template>

          <div v-else class="center-empty">
            <div class="center-empty-title">请从左侧选择一条对话记录</div>
            <div class="center-empty-sub">支持点击任意字幕跳转原声波形、修改说话人声纹名称与预览会议 PDF</div>
          </div>

          <AskMemoryPanel :token="token" :space-id="activeSpaceId" @open-conversation="selectConversation" />
        </section>

        <!-- Right Column: AI Summary, Action Items, Apache PDFBox + PDF.js Preview -->
        <section class="omi-col">
          <div class="omi-col-scroll right-stack">
            <template v-if="detail">
              <div class="right-card summary-card">
                <div class="right-card-title">核心摘要</div>
                <div class="summary-body">
                  {{ detail.conversation.summary || '该录音暂未生成摘要' }}
                </div>
              </div>

              <div class="right-card">
                <div class="right-card-head">
                  <span class="right-card-title">
                    <CheckSquareOutlined style="color: #1d63ed" />
                    待办清单
                  </span>
                  <span class="count-pill">
                    {{ completedActionCount }} / {{ detail.actionItems.length }}
                  </span>
                </div>

                <div v-if="detail.actionItems.length === 0" class="empty-inline">本次对话未抽取到待办事项</div>
                <div v-else class="action-list">
                  <div v-for="item in detail.actionItems" :key="item.id" class="action-row">
                    <a-checkbox
                      :checked="item.completed"
                      @change="handleActionCheck(item, $event)"
                    >
                      <span :class="{ 'action-done': item.completed }">{{ item.description }}</span>
                    </a-checkbox>
                  </div>
                </div>
              </div>

              <div class="right-card">
                <PdfPreviewPanel
                  :token="token"
                  :conversation-id="detail.conversation.id"
                  :attachments="attachments"
                  @uploaded="onAttachmentUploaded"
                />
              </div>
            </template>

            <div v-else class="empty-hint" style="margin-top: 60px">
              选择左侧记录后，在此查看 AI 摘要、待办清单与会议 PDF 预览
            </div>
          </div>
        </section>
      </main>

      <!-- Speaker Rename Modal -->
      <a-modal
        v-model:open="renameModalOpen"
        title="认领 / 修改说话人名称"
        ok-text="确认修改"
        cancel-text="取消"
        :confirm-loading="renaming"
        @ok="confirmRenameSpeaker"
      >
        <div class="modal-stack">
          <div class="modal-hint">
            当前标签：<strong>{{ renameOldLabel }}</strong>
          </div>
          <a-input
            v-model:value="renameNewName"
            placeholder="输入真实姓名（如 张三、产品经理）"
            @pressEnter="confirmRenameSpeaker"
          />
          <div v-if="knownSpeakers.length > 0" class="known-speaker-wrap">
            <span class="known-label">已有声纹：</span>
            <button
              v-for="sp in knownSpeakers"
              :key="sp.id"
              class="known-chip"
              @click="renameNewName = sp.name"
            >
              {{ sp.name }}
            </button>
          </div>
          <a-checkbox v-model:checked="renameRetroactive">
            同时根据本地声纹相似度，批量回写历史对话中的匿名片段
          </a-checkbox>
        </div>
      </a-modal>

      <!-- Team Spaces & Enterprise Webhook Modals -->
      <WorkspaceExtrasModal
        :token="token"
        :spaces="spaces"
        :active-space-id="activeSpaceId"
        :space-modal-open="spaceModalOpen"
        :webhook-modal-open="webhookModalOpen"
        @update:space-modal-open="(v) => (spaceModalOpen = v)"
        @update:webhook-modal-open="(v) => (webhookModalOpen = v)"
        @spaces-changed="onSpacesChanged"
      />

      <!-- Runtime Settings, Clean-Room Models, MCP & Digest Modals -->
      <SettingsAndDigestModal
        :token="token"
        :active-space-id="activeSpaceId"
        :settings-modal-open="settingsModalOpen"
        :initial-settings-tab="settingsInitialTab"
        :digest-modal-open="digestModalOpen"
        @update:settings-modal-open="(v) => (settingsModalOpen = v)"
        @update:digest-modal-open="(v) => (digestModalOpen = v)"
        @settings-updated="(view) => { asrReady = view.asrReady; asrStatusMessage = view.asrStatusMessage; }"
        @devices-updated="(list) => (deviceProfiles = list)"
      />

      <!-- Omi Glass Frame Lightbox Modal -->
      <a-modal
        :open="Boolean(previewFrame)"
        :title="previewFrame?.sceneCaption || 'Omi Glass 抓拍视觉帧'"
        :footer="null"
        width="640px"
        @cancel="previewFrame = null"
      >
        <div v-if="previewFrame" class="frame-modal-body">
          <img :src="frameImgUrl(previewFrame)" class="frame-modal-img" alt="Omi Glass preview" />
          <div class="frame-modal-meta">
            <span>设备：{{ previewFrame.deviceId }}</span>
            <span>时间：{{ formatDateTime(previewFrame.capturedAt) }}</span>
            <span>大小：{{ Math.max(1, Math.round(previewFrame.byteSize / 1024)) }} KB</span>
          </div>
        </div>
      </a-modal>
    </div>
  </a-config-provider>
</template>

<style scoped>
.topbar-badge {
  font-size: 11.5px;
  font-weight: 600;
  color: #1d63ed;
  background: #eff6ff;
  padding: 2px 8px;
  border-radius: 999px;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.user-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
  color: #334155;
  background: #f1f5f9;
  padding: 4px 12px;
  border-radius: 999px;
}

.col-head {
  padding: 14px 14px 12px;
  border-bottom: 1px solid #eef2f6;
}

.filter-row {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
}

.native-date-input {
  width: 126px;
  height: 26px;
  border: 1px solid #d9d9d9;
  border-radius: 8px;
  padding: 0 8px;
  font-size: 12px;
  color: #334155;
  background: #ffffff;
  outline: none;
}

.native-date-input:focus {
  border-color: #1d63ed;
}

.filter-reset {
  border: none;
  background: transparent;
  color: #1d63ed;
  font-size: 12px;
  cursor: pointer;
  padding: 0 4px;
  flex-shrink: 0;
}

.semantic-bar {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

.conv-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.conv-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11.5px;
  color: #64748b;
  margin-top: 4px;
}

.conv-summary {
  margin-top: 6px;
  font-size: 12.5px;
  line-height: 1.45;
  color: #475569;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.conv-tags {
  display: flex;
  gap: 6px;
  margin-top: 8px;
}

.mini-tag {
  font-size: 11px;
  color: #475569;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 1px 6px;
}

.score-pill {
  font-size: 11.5px;
  font-weight: 600;
  color: #0284c7;
  background: #e0f2fe;
  padding: 2px 8px;
  border-radius: 999px;
}

.semantic-text {
  font-size: 13px;
  line-height: 1.5;
  color: #1e293b;
}

.center-header {
  padding: 14px 18px 10px;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  border-bottom: 1px solid #eef2f6;
}

.center-title-wrap {
  min-width: 0;
}

.center-title {
  margin: 0;
  font-size: 17px;
  font-weight: 700;
  color: #0f172a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.center-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  margin-top: 4px;
  font-size: 12px;
  color: #64748b;
}

.center-top-stack {
  padding: 12px 16px 8px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  border-bottom: 1px solid #eef2f6;
}

.speaker-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.speaker-bar-label {
  font-size: 12px;
  color: #64748b;
}

.vision-strip {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.vision-strip-label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  color: #334155;
}

.vision-thumbs {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding-bottom: 2px;
}

.vision-thumb-btn {
  flex-shrink: 0;
  width: 124px;
  padding: 4px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
  text-align: left;
}

.vision-thumb-btn img {
  width: 100%;
  height: 62px;
  object-fit: cover;
  border-radius: 7px;
}

.vision-thumb-caption {
  font-size: 11px;
  color: #475569;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.transcript-list {
  padding: 12px 16px;
}

.seg-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.seg-head-left {
  display: flex;
  align-items: center;
  gap: 6px;
}

.doa-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 11px;
  font-weight: 600;
  color: #0369a1;
  background: #e0f2fe;
  padding: 2px 7px;
  border-radius: 999px;
}

.center-header-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.live-mic-banner {
  background: linear-gradient(135deg, #fff1f2, #eff6ff);
  border-bottom: 1px solid #fecdd3;
  padding: 10px 16px;
}

.live-mic-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #be123c;
}

.live-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: #e11d48;
  display: inline-block;
}

.live-mic-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #475569;
}

.live-captions {
  margin-top: 6px;
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 12.5px;
  color: #1e293b;
}

.seg-time {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11.5px;
  color: #64748b;
}

.seg-text {
  font-size: 14px;
  line-height: 1.65;
  color: #1e293b;
}

.center-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 24px;
  text-align: center;
}

.center-empty-title {
  font-size: 16px;
  font-weight: 600;
  color: #334155;
}

.center-empty-sub {
  margin-top: 6px;
  font-size: 13px;
  color: #94a3b8;
}

.right-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.right-card {
  background: #ffffff;
  border: 1px solid #eef2f6;
  border-radius: 14px;
  padding: 14px;
}

.summary-card {
  background: linear-gradient(135deg, #f7fbff, #eef5ff);
  border-color: #dbe8fe;
}

.right-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.right-card-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 700;
  color: #0f172a;
}

.summary-body {
  margin-top: 8px;
  font-size: 13.5px;
  line-height: 1.65;
  color: #1e293b;
  white-space: pre-wrap;
}

.count-pill {
  font-size: 11.5px;
  font-weight: 600;
  color: #1d63ed;
  background: #eff6ff;
  padding: 2px 8px;
  border-radius: 999px;
}

.action-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.action-row {
  padding: 6px 8px;
  border-radius: 8px;
  background: #f8fafc;
}

.action-done {
  text-decoration: line-through;
  color: #94a3b8;
}

.empty-hint {
  text-align: center;
  padding: 36px 14px;
  color: #94a3b8;
  font-size: 13px;
}

.empty-inline {
  padding: 14px 10px;
  text-align: center;
  border-radius: 10px;
  background: #f8fafc;
  color: #94a3b8;
  font-size: 12.5px;
}

.modal-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-top: 6px;
}

.modal-hint {
  font-size: 13px;
  color: #475569;
}

.known-speaker-wrap {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.known-label {
  font-size: 12px;
  color: #64748b;
}

.known-chip {
  border: 1px solid #dbe8fe;
  background: #f4f8ff;
  color: #1d63ed;
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 12px;
  cursor: pointer;
}

.frame-modal-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.frame-modal-img {
  width: 100%;
  max-height: 440px;
  object-fit: contain;
  border-radius: 10px;
  background: #0f172a;
}

.frame-modal-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #64748b;
}

.asr-alert-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 7px 18px;
  background: #fffbeb;
  border-bottom: 1px solid #fcd34d;
  color: #92400e;
  font-size: 12.5px;
  flex-wrap: wrap;
}

.asr-alert-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
</style>
