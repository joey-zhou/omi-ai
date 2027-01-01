export interface AuthUser {
  userId: number;
  username: string;
  displayName: string;
}

export interface LoginResult {
  token: string;
  tokenType: string;
  expiresIn: number;
  user: AuthUser;
}

export interface ConversationSummary {
  id: number;
  userId: number;
  spaceId: number | null;
  deviceId: string | null;
  source: string;
  language: string;
  title: string;
  summary: string | null;
  status: string;
  audioPath: string | null;
  durationMs: number;
  startedAt: string;
  endedAt: string | null;
}

export interface TranscriptSegment {
  id: number;
  conversationId: number;
  seqNo: number;
  speakerId: number | null;
  speakerLabel: string;
  isUser: boolean;
  text: string;
  startMs: number;
  endMs: number;
  doaAngleDeg: number | null;
}

export interface TeamSpace {
  id: number;
  name: string;
  description: string;
  ownerUserId: number;
  myRole: 'OWNER' | 'EDITOR' | 'VIEWER';
  memberCount: number;
  conversationCount: number;
  createdAt: string;
}

export interface SpaceMember {
  spaceId: number;
  userId: number;
  username: string;
  displayName: string;
  role: 'OWNER' | 'EDITOR' | 'VIEWER';
  joinedAt: string;
}

export interface WebhookItem {
  id: number;
  spaceId: number | null;
  name: string;
  platform: 'wecom' | 'feishu' | 'dingtalk' | 'slack' | 'generic';
  endpointUrl: string;
  hasSecret: boolean;
  enabled: boolean;
}

export interface WebhookTestResult {
  delivered: boolean;
  httpStatus: number;
  elapsedMs: number;
  message: string;
}

export interface MarkdownImportResult {
  conversationId: number;
  action: 'CREATED' | 'UPDATED';
  title: string;
  syncedActionItems: number;
}

export interface RuntimeSettingsView {
  llmProvider: string;
  llmBaseUrl: string;
  llmModel: string;
  llmApiKeyMasked: string;
  llmConfigured: boolean;
  asrProvider: string;
  asrBaseUrl: string;
  asrModel: string;
  asrApiKeyMasked: string;
  asrConfigured: boolean;
  asrReady: boolean;
  asrMode: string;
  asrStatusMessage: string;
}

export interface RuntimeSettingsUpdate {
  llmProvider?: string;
  llmBaseUrl?: string;
  llmModel?: string;
  llmApiKey?: string;
  asrProvider?: string;
  asrBaseUrl?: string;
  asrModel?: string;
  asrApiKey?: string;
}

export interface ProbeResult {
  ok: boolean;
  httpStatus: number;
  elapsedMs: number;
  message: string;
}

export interface ModelPackStatus {
  role: string;
  name: string;
  license: string;
  huggingfaceRepo: string;
  path: string;
  licenseCompliant: boolean;
  installed: boolean;
  status: string;
}

export interface MemoryDigest {
  id: number;
  userId: number;
  spaceId: number | null;
  periodType: 'daily' | 'weekly';
  periodStart: string;
  periodEnd: string;
  title: string;
  contentMd: string;
  conversationCount: number;
  openActionCount: number;
  createdAt: string;
}

export interface ActionItem {
  id: number;
  conversationId: number;
  description: string;
  completed: boolean;
  dueAt: string | null;
}

export interface ConversationDetail {
  conversation: ConversationSummary;
  segments: TranscriptSegment[];
  actionItems: ActionItem[];
}

export interface MemoryMatch {
  pointId: string;
  conversationId: number;
  speakerLabel: string;
  text: string;
  score: number;
  timestampEpochSec: number;
}

export interface ChatAskResult {
  answer: string;
  provider: string;
  matches: MemoryMatch[];
}

export interface SpeakerSummary {
  id: number;
  name: string;
  sampleCount: number;
}

export interface SpeakerRenameResult {
  speakerId: number;
  name: string;
  updatedCurrentSegments: number;
  updatedHistoricalSegments: number;
}

export interface AttachmentSummary {
  id: number;
  conversationId: number;
  fileName: string;
  fileSize: number;
  pageCount: number;
  previewText: string;
  fileUrl: string;
}

export interface VisionFrame {
  id: number;
  conversationId: number | null;
  deviceId: string;
  byteSize: number;
  sceneCaption: string;
  capturedAt: string;
  imageUrl: string;
}

export interface DeviceProfile {
  deviceUid: string;
  name: string;
  customName: string | null;
  displayName: string;
  hardwareType: string;
  codecId: number;
  defaultLanguage: string;
  tags: string[];
  batteryLevel: number | null;
  lastSeenAt: string | null;
  configured: boolean;
}

export interface DeviceUpdateRequest {
  customName: string | null;
  defaultLanguage: string;
  tags: string[];
  hardwareType?: string;
  codecId?: number;
}

export interface SelfHostedProfile {
  schemaVersion: string;
  serverVersion: string;
  generatedAt: string;
  user: AuthUser;
  endpoints: {
    apiBaseUrl: string;
    listenWsUrl: string;
    customSttWsUrl: string;
    transcriptWebhookUrl: string;
    memoryWebhookUrl: string;
    offlineSyncUrl: string;
    mcpUrl: string;
    obsidianExportUrl: string;
    summaryStreamUrlTemplate: string;
  };
  auth: {
    type: string;
    headerExample: string;
    customSttHeaderExample: string;
    webhookSecretConfigured: boolean;
    webhookAuthHint: string;
  };
  runtime: {
    llmProvider: string;
    llmModel: string;
    asrProvider: string;
    asrReady: boolean;
    asrMode: string;
  };
  devices: DeviceProfile[];
  wizardSteps: string[];
  copySnippets: Record<string, string>;
}

export interface MemorySinkItem {
  id: number;
  spaceId: number | null;
  name: string;
  sinkType: 'webhook' | 'obsidian_vault';
  endpointUrl: string | null;
  hasSecret: boolean;
  matchDeviceUid: string | null;
  matchTag: string | null;
  minSegments: number;
  includeTranscript: boolean;
  maxRetries: number;
  enabled: boolean;
  lastStatus: string | null;
  lastAttemptAt: string | null;
  lastError: string | null;
}

export interface MemorySinkCreateRequest {
  spaceId: number | null;
  name: string;
  sinkType: 'webhook' | 'obsidian_vault';
  endpointUrl?: string;
  secret?: string;
  matchDeviceUid?: string;
  matchTag?: string;
  minSegments?: number;
  includeTranscript?: boolean;
  maxRetries?: number;
}

export interface MemorySinkTestResult {
  delivered: boolean;
  attempts: number;
  httpStatus: number;
  status: string;
  message: string;
}

export interface SummaryStreamEvent {
  type: string;
  conversation_id?: number;
  title?: string;
  delta?: string;
  action_item?: string;
  timestamp_ms?: number;
}

const TOKEN_KEY = 'omi_web_jwt';
const USER_KEY = 'omi_web_user';

export function loadStoredSession(): { token: string; user: AuthUser | null } {
  const token = localStorage.getItem(TOKEN_KEY) ?? '';
  const rawUser = localStorage.getItem(USER_KEY);
  try {
    return { token, user: rawUser ? (JSON.parse(rawUser) as AuthUser) : null };
  } catch {
    return { token: '', user: null };
  }
}

export function saveStoredSession(token: string, user: AuthUser): void {
  localStorage.setItem(TOKEN_KEY, token);
  localStorage.setItem(USER_KEY, JSON.stringify(user));
}

export function clearStoredSession(): void {
  localStorage.removeItem(TOKEN_KEY);
  localStorage.removeItem(USER_KEY);
}

async function requestJson<T>(url: string, options: RequestInit = {}, token?: string): Promise<T> {
  const headers = new Headers(options.headers ?? {});
  if (!headers.has('Accept')) {
    headers.set('Accept', 'application/json');
  }
  if (token) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  const resp = await fetch(url, { ...options, headers });
  if (resp.status === 401) {
    throw new Error('登录状态已失效，请重新登录');
  }
  if (!resp.ok) {
    const bodyText = await resp.text();
    throw new Error(bodyText || `请求失败 (HTTP ${resp.status})`);
  }
  return (await resp.json()) as T;
}

export async function login(username: string, password: string): Promise<LoginResult> {
  return requestJson<LoginResult>('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password })
  });
}

export async function register(
  username: string,
  password: string,
  displayName: string
): Promise<LoginResult> {
  return requestJson<LoginResult>('/api/auth/register', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password, displayName })
  });
}

export async function fetchWorkspaceConversations(
  token: string,
  filters: { spaceId?: number | null; date?: string; deviceId?: string; q?: string } = {}
): Promise<{ conversations: ConversationSummary[]; devices: string[]; deviceProfiles?: DeviceProfile[] }> {
  const params = new URLSearchParams({ limit: '50', offset: '0' });
  if (filters.spaceId != null) params.set('space_id', String(filters.spaceId));
  if (filters.date) params.set('date', filters.date);
  if (filters.deviceId) params.set('device_id', filters.deviceId);
  if (filters.q) params.set('q', filters.q);
  return requestJson(`/v1/workspace/conversations?${params.toString()}`, {}, token);
}

export async function fetchConversationDetail(
  token: string,
  conversationId: number
): Promise<ConversationDetail> {
  return requestJson(`/v1/conversations/${conversationId}`, {}, token);
}

export async function searchMemories(
  token: string,
  query: string,
  spaceId?: number | null
): Promise<MemoryMatch[]> {
  const params = new URLSearchParams({ q: query, limit: '15' });
  if (spaceId != null) params.set('space_id', String(spaceId));
  return requestJson(`/v1/memories?${params.toString()}`, {}, token);
}

export async function askMemories(
  token: string,
  question: string,
  limit = 5,
  spaceId?: number | null
): Promise<ChatAskResult> {
  return requestJson(
    '/v1/chat/ask',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ question, limit, space_id: spaceId ?? null })
    },
    token
  );
}

export async function listSpeakers(token: string): Promise<SpeakerSummary[]> {
  return requestJson('/v1/speakers', {}, token);
}

export async function renameSpeaker(
  token: string,
  conversationId: number,
  oldLabel: string,
  newName: string,
  applyRetroactively = true
): Promise<SpeakerRenameResult> {
  return requestJson(
    `/v1/conversations/${conversationId}/speakers/rename`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ oldLabel, newName, applyRetroactively })
    },
    token
  );
}

export async function toggleActionItem(
  token: string,
  actionItemId: number,
  completed: boolean
): Promise<ActionItem> {
  return requestJson(
    `/v1/action-items/${actionItemId}`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ completed })
    },
    token
  );
}

export async function listAttachments(
  token: string,
  conversationId: number
): Promise<AttachmentSummary[]> {
  return requestJson(`/v1/conversations/${conversationId}/attachments`, {}, token);
}

export async function uploadAttachment(
  token: string,
  conversationId: number,
  file: File
): Promise<AttachmentSummary> {
  const form = new FormData();
  form.append('file', file);
  return requestJson(`/v1/conversations/${conversationId}/attachments`, { method: 'POST', body: form }, token);
}

export async function fetchAttachmentBytes(token: string, attachmentId: number): Promise<ArrayBuffer> {
  const resp = await fetch(`/v1/attachments/${attachmentId}/file`, {
    headers: { Authorization: `Bearer ${token}` }
  });
  if (!resp.ok) {
    throw new Error(`加载 PDF 失败 (HTTP ${resp.status})`);
  }
  return resp.arrayBuffer();
}

export async function listConversationFrames(
  token: string,
  conversationId: number
): Promise<VisionFrame[]> {
  return requestJson(`/v1/conversations/${conversationId}/frames`, {}, token);
}

export async function listSpaces(token: string): Promise<TeamSpace[]> {
  return requestJson('/v1/spaces', {}, token);
}

export async function createSpace(
  token: string,
  name: string,
  description: string
): Promise<TeamSpace> {
  return requestJson(
    '/v1/spaces',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name, description })
    },
    token
  );
}

export async function listSpaceMembers(token: string, spaceId: number): Promise<SpaceMember[]> {
  return requestJson(`/v1/spaces/${spaceId}/members`, {}, token);
}

export async function upsertSpaceMember(
  token: string,
  spaceId: number,
  username: string,
  role: 'OWNER' | 'EDITOR' | 'VIEWER'
): Promise<SpaceMember[]> {
  return requestJson(
    `/v1/spaces/${spaceId}/members`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username, role })
    },
    token
  );
}

export async function removeSpaceMember(token: string, spaceId: number, memberUserId: number): Promise<void> {
  const resp = await fetch(`/v1/spaces/${spaceId}/members/${memberUserId}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` }
  });
  if (!resp.ok) {
    throw new Error(`移除成员失败 (HTTP ${resp.status})`);
  }
}

export async function assignConversationSpace(
  token: string,
  conversationId: number,
  spaceId: number | null
): Promise<ConversationSummary> {
  return requestJson(
    `/v1/conversations/${conversationId}/space`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ spaceId })
    },
    token
  );
}

export async function listWebhooks(token: string, spaceId?: number | null): Promise<WebhookItem[]> {
  const qs = spaceId != null ? `?space_id=${spaceId}` : '';
  return requestJson(`/v1/webhooks${qs}`, {}, token);
}

export async function createWebhook(
  token: string,
  payload: {
    spaceId: number | null;
    name: string;
    platform: 'wecom' | 'feishu' | 'dingtalk' | 'slack' | 'generic';
    endpointUrl: string;
    secret: string;
  }
): Promise<WebhookItem> {
  return requestJson(
    '/v1/webhooks',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    },
    token
  );
}

export async function deleteWebhook(token: string, id: number): Promise<void> {
  const resp = await fetch(`/v1/webhooks/${id}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` }
  });
  if (!resp.ok) {
    throw new Error(`删除 Webhook 失败 (HTTP ${resp.status})`);
  }
}

export async function testWebhook(token: string, id: number): Promise<WebhookTestResult> {
  return requestJson(`/v1/webhooks/${id}/test`, { method: 'POST' }, token);
}

export async function importObsidianMarkdown(
  token: string,
  file: File,
  spaceId?: number | null
): Promise<MarkdownImportResult> {
  const form = new FormData();
  form.append('file', file);
  const qs = spaceId != null ? `?space_id=${spaceId}` : '';
  return requestJson(`/v1/import/markdown${qs}`, { method: 'POST', body: form }, token);
}

export async function uploadAudioRecording(
  token: string,
  file: File,
  language = 'zh',
  spaceId?: number | null
): Promise<ConversationDetail> {
  const form = new FormData();
  form.append('file', file);
  const params = new URLSearchParams({ language, device_id: 'web-upload' });
  if (spaceId != null) params.set('space_id', String(spaceId));
  return requestJson(`/v1/conversations/upload-audio?${params.toString()}`, { method: 'POST', body: form }, token);
}

export async function getRuntimeSettings(token: string): Promise<RuntimeSettingsView> {
  return requestJson('/v1/settings/runtime', {}, token);
}

export async function updateRuntimeSettings(
  token: string,
  payload: RuntimeSettingsUpdate
): Promise<RuntimeSettingsView> {
  return requestJson(
    '/v1/settings/runtime',
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    },
    token
  );
}

export async function testRuntimeSettings(token: string): Promise<ProbeResult> {
  return requestJson('/v1/settings/runtime/test', { method: 'POST' }, token);
}

export async function listModelStatus(token: string): Promise<ModelPackStatus[]> {
  return requestJson('/v1/models/status', {}, token);
}

export async function listDigests(token: string, spaceId?: number | null): Promise<MemoryDigest[]> {
  const qs = spaceId != null ? `?space_id=${spaceId}&limit=12` : '?limit=12';
  return requestJson(`/v1/digests${qs}`, {}, token);
}

export async function generateDigest(
  token: string,
  period: 'daily' | 'weekly',
  spaceId: number | null,
  pushWebhook: boolean
): Promise<MemoryDigest> {
  return requestJson(
    '/v1/digests/generate',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ period, spaceId, pushWebhook })
    },
    token
  );
}

export function buildWsListenUrl(token: string, language: string, spaceId?: number | null): string {
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const params = new URLSearchParams({
    source: 'web_mic',
    channels: '1',
    codec: 'pcm16',
    sample_rate: '16000',
    language,
    device_id: 'web-browser-mic',
    token
  });
  if (spaceId != null) params.set('space_id', String(spaceId));
  return `${proto}//${window.location.host}/v4/listen?${params.toString()}`;
}

export async function listDevices(token: string): Promise<DeviceProfile[]> {
  return requestJson('/v1/devices', {}, token);
}

export async function upsertDevice(
  token: string,
  deviceUid: string,
  payload: DeviceUpdateRequest
): Promise<DeviceProfile> {
  return requestJson(
    `/v1/devices/${encodeURIComponent(deviceUid)}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    },
    token
  );
}

export async function deleteDevice(token: string, deviceUid: string): Promise<void> {
  const resp = await fetch(`/v1/devices/${encodeURIComponent(deviceUid)}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` }
  });
  if (!resp.ok) {
    throw new Error(`移除设备元数据失败 (HTTP ${resp.status})`);
  }
}

export async function fetchSelfHostedProfile(
  token: string,
  language = 'zh'
): Promise<SelfHostedProfile> {
  return requestJson(`/api/self-hosted/profile?language=${encodeURIComponent(language)}`, {}, token);
}

export async function listMemorySinks(token: string, spaceId?: number | null): Promise<MemorySinkItem[]> {
  const qs = spaceId != null ? `?space_id=${spaceId}` : '';
  return requestJson(`/v1/memory-sinks${qs}`, {}, token);
}

export async function createMemorySink(
  token: string,
  payload: MemorySinkCreateRequest
): Promise<MemorySinkItem> {
  return requestJson(
    '/v1/memory-sinks',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    },
    token
  );
}

export async function toggleMemorySink(
  token: string,
  id: number,
  enabled: boolean
): Promise<MemorySinkItem> {
  return requestJson(
    `/v1/memory-sinks/${id}`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled })
    },
    token
  );
}

export async function deleteMemorySink(token: string, id: number): Promise<void> {
  const resp = await fetch(`/v1/memory-sinks/${id}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` }
  });
  if (!resp.ok) {
    throw new Error(`删除导出规则失败 (HTTP ${resp.status})`);
  }
}

export async function testMemorySink(token: string, id: number): Promise<MemorySinkTestResult> {
  return requestJson(`/v1/memory-sinks/${id}/test`, { method: 'POST' }, token);
}

export function buildAuthorizedUrl(path: string, token: string): string {
  const sep = path.includes('?') ? '&' : '?';
  return `${path}${sep}token=${encodeURIComponent(token)}`;
}
