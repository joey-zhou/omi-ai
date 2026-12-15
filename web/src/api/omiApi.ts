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
  filters: { date?: string; deviceId?: string; q?: string } = {}
): Promise<{ conversations: ConversationSummary[]; devices: string[] }> {
  const params = new URLSearchParams({ limit: '50', offset: '0' });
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

export async function searchMemories(token: string, query: string): Promise<MemoryMatch[]> {
  const params = new URLSearchParams({ q: query, limit: '15' });
  return requestJson(`/v1/memories?${params.toString()}`, {}, token);
}

export async function askMemories(
  token: string,
  question: string,
  limit = 5
): Promise<ChatAskResult> {
  return requestJson(
    '/v1/chat/ask',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ question, limit })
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

export function buildAuthorizedUrl(path: string, token: string): string {
  const sep = path.includes('?') ? '&' : '?';
  return `${path}${sep}token=${encodeURIComponent(token)}`;
}
