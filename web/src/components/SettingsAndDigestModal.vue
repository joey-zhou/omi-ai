<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { message } from 'ant-design-vue';
import {
  ApiOutlined,
  CheckCircleOutlined,
  CopyOutlined,
  FileTextOutlined,
  SafetyCertificateOutlined,
  ThunderboltOutlined
} from '@ant-design/icons-vue';
import type { MemoryDigest, ModelPackStatus, RuntimeSettingsView } from '../api/omiApi';
import {
  generateDigest,
  getRuntimeSettings,
  listDigests,
  listModelStatus,
  testRuntimeSettings,
  updateRuntimeSettings
} from '../api/omiApi';

const props = defineProps<{
  token: string;
  activeSpaceId: number | null;
  settingsModalOpen: boolean;
  digestModalOpen: boolean;
  initialSettingsTab?: 'llm' | 'models' | 'mcp';
}>();

const emit = defineEmits<{
  (e: 'update:settingsModalOpen', val: boolean): void;
  (e: 'update:digestModalOpen', val: boolean): void;
  (e: 'settingsUpdated', view: RuntimeSettingsView): void;
}>();

const settingsTab = ref<'llm' | 'models' | 'mcp'>('llm');
const settings = ref<RuntimeSettingsView | null>(null);
const llmProvider = ref('openai-compatible');
const llmBaseUrl = ref('https://api.openai.com/v1');
const llmModel = ref('gpt-4o-mini');
const llmApiKey = ref('');
const asrProvider = ref('local-sherpa');
const asrBaseUrl = ref('https://api.openai.com/v1');
const asrModel = ref('whisper-1');
const asrApiKey = ref('');
const savingSettings = ref(false);
const testingLlm = ref(false);

const modelPacks = ref<ModelPackStatus[]>([]);

const digestPeriod = ref<'daily' | 'weekly'>('weekly');
const digestPushWebhook = ref(false);
const generatingDigest = ref(false);
const digests = ref<MemoryDigest[]>([]);
const activeDigestId = ref<number | null>(null);

const llmPresets = [
  { label: 'DeepSeek', provider: 'deepseek', baseUrl: 'https://api.deepseek.com/v1', model: 'deepseek-chat' },
  { label: '通义百炼', provider: 'aliyun', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', model: 'qwen-plus' },
  { label: '火山方舟', provider: 'volcengine', baseUrl: 'https://ark.cn-beijing.volces.com/api/v3', model: 'doubao-1-5-pro-32k' },
  { label: '本地 Ollama', provider: 'ollama', baseUrl: 'http://host.docker.internal:11434/v1', model: 'qwen2.5:7b' }
];

const activeDigest = computed(() => digests.value.find((d) => d.id === activeDigestId.value) ?? digests.value[0] ?? null);

const customSttWsUrl = computed(() => {
  const wsOrigin = window.location.origin.replace(/^http/i, 'ws');
  return `${wsOrigin}/v1/custom-stt?language=zh`;
});

const customSttHeader = computed(() => `Authorization: Bearer ${props.token}`);

const transcriptWebhookUrl = computed(() => {
  return `${window.location.origin}/v1/webhooks/omi/transcript?token=${encodeURIComponent(props.token)}`;
});

const memoryWebhookUrl = computed(() => {
  return `${window.location.origin}/v1/webhooks/omi/memory?token=${encodeURIComponent(props.token)}`;
});

const modelPullCommand = 'python scripts/download_clean_models.py --hf-endpoint https://hf-mirror.com';
const sidecarUpCommand = 'OMI_ASR_PROVIDER=local-sidecar docker compose --profile local-asr up -d';

function onAsrProviderChange(val: string) {
  asrProvider.value = val;
  if (val === 'local-sidecar') {
    if (!asrBaseUrl.value || asrBaseUrl.value.includes('api.openai.com')) {
      asrBaseUrl.value = 'http://local-asr:8000/v1';
    }
    if (!asrModel.value || asrModel.value === 'whisper-1') {
      asrModel.value = 'Systran/faster-whisper-small';
    }
  }
}

const mcpSnippet = computed(() => {
  const endpoint = `${window.location.origin}/mcp`;
  return JSON.stringify(
    {
      mcpServers: {
        'omi-ai-memory': {
          type: 'http',
          url: endpoint,
          headers: {
            Authorization: `Bearer ${props.token}`
          }
        }
      }
    },
    null,
    2
  );
});

function applyPreset(p: (typeof llmPresets)[number]) {
  llmProvider.value = p.provider;
  llmBaseUrl.value = p.baseUrl;
  llmModel.value = p.model;
}

async function loadSettingsAndModels() {
  try {
    const [cfg, packs] = await Promise.all([getRuntimeSettings(props.token), listModelStatus(props.token)]);
    settings.value = cfg;
    llmProvider.value = cfg.llmProvider;
    llmBaseUrl.value = cfg.llmBaseUrl;
    llmModel.value = cfg.llmModel;
    llmApiKey.value = cfg.llmApiKeyMasked;
    asrProvider.value = cfg.asrProvider;
    asrBaseUrl.value = cfg.asrBaseUrl;
    asrModel.value = cfg.asrModel;
    asrApiKey.value = cfg.asrApiKeyMasked;
    modelPacks.value = packs;
  } catch (err) {
    message.error(err instanceof Error ? err.message : '加载系统设置失败');
  }
}

async function saveRuntimeConfig() {
  savingSettings.value = true;
  try {
    const updated = await updateRuntimeSettings(props.token, {
      llmProvider: llmProvider.value,
      llmBaseUrl: llmBaseUrl.value,
      llmModel: llmModel.value,
      llmApiKey: llmApiKey.value,
      asrProvider: asrProvider.value,
      asrBaseUrl: asrBaseUrl.value,
      asrModel: asrModel.value,
      asrApiKey: asrApiKey.value
    });
    settings.value = updated;
    llmApiKey.value = updated.llmApiKeyMasked;
    asrApiKey.value = updated.asrApiKeyMasked;
    emit('settingsUpdated', updated);
    message.success('配置已保存并热生效，无需重启服务');
  } catch (err) {
    message.error(err instanceof Error ? err.message : '保存配置失败');
  } finally {
    savingSettings.value = false;
  }
}

async function probeLlm() {
  testingLlm.value = true;
  try {
    const res = await testRuntimeSettings(props.token);
    if (res.ok) {
      message.success(`${res.message}${res.elapsedMs > 0 ? ` (${res.elapsedMs}ms)` : ''}`);
    } else {
      message.error(`连接失败：${res.message}`);
    }
  } catch (err) {
    message.error(err instanceof Error ? err.message : '检测失败');
  } finally {
    testingLlm.value = false;
  }
}

async function copyMcpConfig() {
  try {
    await navigator.clipboard.writeText(mcpSnippet.value);
    message.success('已复制 MCP 客户端配置（支持 Claude / Cursor / Antigravity / Cherry Studio）');
  } catch {
    message.warning('当前环境不支持自动复制，请手动复制下方 JSON');
  }
}

async function copyText(text: string, label: string) {
  try {
    await navigator.clipboard.writeText(text);
    message.success(`已复制 ${label}`);
  } catch {
    message.warning(`请手动复制 ${label}`);
  }
}

async function loadDigests() {
  try {
    digests.value = await listDigests(props.token, props.activeSpaceId);
    if (digests.value.length > 0 && !activeDigestId.value) {
      activeDigestId.value = digests.value[0].id;
    }
  } catch (err) {
    message.error(err instanceof Error ? err.message : '加载记忆周报失败');
  }
}

async function handleGenerateDigest() {
  generatingDigest.value = true;
  try {
    const created = await generateDigest(
      props.token,
      digestPeriod.value,
      props.activeSpaceId,
      digestPushWebhook.value
    );
    digests.value = [created, ...digests.value];
    activeDigestId.value = created.id;
    message.success(
      `已生成「${created.title}」（涵盖 ${created.conversationCount} 条记录，${created.openActionCount} 项未完成待办）`
    );
  } catch (err) {
    message.error(err instanceof Error ? err.message : '生成复盘失败');
  } finally {
    generatingDigest.value = false;
  }
}

watch(
  () => props.settingsModalOpen,
  (open) => {
    if (open) {
      if (props.initialSettingsTab) {
        settingsTab.value = props.initialSettingsTab;
      }
      void loadSettingsAndModels();
    }
  }
);

watch(
  () => props.digestModalOpen,
  (open) => {
    if (open) {
      activeDigestId.value = null;
      void loadDigests();
    }
  }
);
</script>

<template>
  <!-- Settings, Clean-Room Models & MCP Modal -->
  <a-modal
    :open="settingsModalOpen"
    title="系统热配置 · 洁净 ONNX 模型 · 生态接入"
    :footer="null"
    width="650px"
    centered
    @cancel="emit('update:settingsModalOpen', false)"
  >
    <div class="omi-pill-tabs" style="margin-bottom: 14px">
      <button class="omi-pill-tab" :class="{ active: settingsTab === 'llm' }" @click="settingsTab = 'llm'">
        LLM / ASR 热配置
      </button>
      <button class="omi-pill-tab" :class="{ active: settingsTab === 'models' }" @click="settingsTab = 'models'">
        洁净 ONNX 模型
      </button>
      <button class="omi-pill-tab" :class="{ active: settingsTab === 'mcp' }" @click="settingsTab = 'mcp'">
        MCP 与官方 App 接入
      </button>
    </div>

    <div v-if="settingsTab === 'llm'" class="cfg-stack">
      <div class="cfg-card">
        <div class="cfg-head">
          <span class="cfg-title"><ThunderboltOutlined style="color: #1d63ed" /> 大模型网关（热生效）</span>
          <div class="preset-row">
            <button v-for="p in llmPresets" :key="p.label" class="preset-chip" @click="applyPreset(p)">
              {{ p.label }}
            </button>
          </div>
        </div>
        <div class="cfg-grid">
          <a-input v-model:value="llmProvider" addon-before="服务商" />
          <a-input v-model:value="llmModel" addon-before="模型名" />
        </div>
        <a-input v-model:value="llmBaseUrl" addon-before="Base URL" style="margin-top: 8px" />
        <a-input-password
          v-model:value="llmApiKey"
          addon-before="API Key"
          placeholder="留空则使用纯本地规则摘要与检索"
          style="margin-top: 8px"
        />
      </div>

      <div class="cfg-card">
        <div class="cfg-head">
          <span class="cfg-title">语音转写引擎（ASR）</span>
          <span v-if="settings" class="status-pill" :class="{ active: settings.asrReady }">
            {{ settings.asrReady ? '已就绪' : '未就绪' }}
          </span>
        </div>
        <div v-if="settings && !settings.asrReady" class="asr-warn-inline">
          <span>{{ settings.asrStatusMessage }}</span>
          <div style="display: flex; gap: 6px; margin-top: 6px; flex-wrap: wrap">
            <a-button size="small" @click="copyText(modelPullCommand, '洁净模型拉取命令')">
              <template #icon><CopyOutlined /></template>
              复制一键拉取模型命令
            </a-button>
            <a-button size="small" @click="copyText(sidecarUpCommand, 'local-asr 启动命令')">
              <template #icon><CopyOutlined /></template>
              复制 CPU 侧车启动命令
            </a-button>
          </div>
        </div>
        <div class="cfg-grid">
          <a-select :value="asrProvider" @change="onAsrProviderChange">
            <a-select-option value="local-sherpa">纯本地 Sherpa-ONNX (CPU)</a-select-option>
            <a-select-option value="local-sidecar">本地 OpenAI 兼容侧车 (local-asr / 零 Key)</a-select-option>
            <a-select-option value="openai">OpenAI / 兼容云端 Whisper</a-select-option>
            <a-select-option value="aliyun">通义百炼兼容接口</a-select-option>
            <a-select-option value="volcengine">火山兼容接口</a-select-option>
          </a-select>
          <a-input v-model:value="asrModel" addon-before="ASR 模型" />
        </div>
        <a-input v-model:value="asrBaseUrl" addon-before="ASR URL" style="margin-top: 8px" />
        <a-input-password
          v-model:value="asrApiKey"
          addon-before="ASR Key"
          placeholder="纯本地或 local-sidecar 模式可留空"
          style="margin-top: 8px"
        />
      </div>

      <div class="cfg-actions">
        <a-button :loading="testingLlm" @click="probeLlm">测试 LLM 连通性</a-button>
        <a-button type="primary" :loading="savingSettings" @click="saveRuntimeConfig">保存并立即生效</a-button>
      </div>
    </div>

    <div v-else-if="settingsTab === 'models'" class="cfg-stack">
      <div class="cfg-muted">
        <SafetyCertificateOutlined style="color: #16a34a" />
        仅允许 Apache-2.0 / MIT / CC0 洁净许可模型，自动拦截 NC-ND 与 AGPL 权重包。
      </div>
      <div v-for="m in modelPacks" :key="m.role" class="model-row">
        <div>
          <div style="display: flex; align-items: center; gap: 8px">
            <strong>{{ m.name }}</strong>
            <span class="lic-pill">{{ m.license }}</span>
          </div>
          <div class="cfg-path">{{ m.path }}</div>
        </div>
        <span class="status-pill" :class="{ active: m.installed }">
          <CheckCircleOutlined v-if="m.installed" />
          {{ m.installed ? 'ONNX 已加载' : '本地回退运行' }}
        </span>
      </div>
    </div>

    <div v-else class="cfg-stack">
      <div class="cfg-card">
        <div class="cfg-head">
          <span class="cfg-title"><ApiOutlined style="color: #1d63ed" /> 官方 Omi App 直连（iOS / Android Custom STT）</span>
          <a-button size="small" type="primary" ghost @click="copyText(customSttWsUrl, 'Custom STT 地址')">
            <template #icon><CopyOutlined /></template>
            复制 WS 地址
          </a-button>
        </div>
        <div class="cfg-muted" style="margin-bottom: 8px">
          在官方 Omi App 进入 <code>Settings → Developer Settings → Transcription → Custom</code> 填入下方地址与鉴权头，即可直连实时转写与离线录音同步（原生支持 <code>source=offline</code> 与 <code>Done</code> 确认）。
        </div>
        <div class="kv-copy-row">
          <code class="kv-code">{{ customSttWsUrl }}</code>
        </div>
        <div class="kv-copy-row" style="margin-top: 6px">
          <code class="kv-code">{{ customSttHeader }}</code>
          <a-button size="small" @click="copyText(customSttHeader, '鉴权 Header')">复制 Header</a-button>
        </div>
      </div>

      <div class="cfg-card">
        <div class="cfg-head">
          <span class="cfg-title"><ApiOutlined style="color: #1d63ed" /> 官方 Omi App Developer Webhook 接收端</span>
        </div>
        <div class="cfg-muted" style="margin-bottom: 8px">
          粘贴至官方 Omi App Developer Webhook 即可实时入库与归档（自动同步 MySQL、Qdrant 与 Obsidian）；配置 <code>OMI_WEBHOOK_SECRET</code> 后可改用 <code>?uid=用户名&amp;secret=密钥</code>。
        </div>
        <div class="kv-copy-row">
          <code class="kv-code">{{ transcriptWebhookUrl }}</code>
          <a-button size="small" type="primary" ghost @click="copyText(transcriptWebhookUrl, 'Transcript Webhook URL')">
            <template #icon><CopyOutlined /></template>
            复制转写 URL
          </a-button>
        </div>
        <div class="kv-copy-row" style="margin-top: 6px">
          <code class="kv-code">{{ memoryWebhookUrl }}</code>
          <a-button size="small" type="primary" ghost @click="copyText(memoryWebhookUrl, 'Memory Webhook URL')">
            <template #icon><CopyOutlined /></template>
            复制记忆 URL
          </a-button>
        </div>
      </div>

      <div class="cfg-card">
        <div class="cfg-head">
          <span class="cfg-title"><ApiOutlined style="color: #1d63ed" /> 标准 MCP Server（JSON-RPC 2.0 Streamable HTTP）</span>
          <a-button size="small" type="primary" ghost @click="copyMcpConfig">
            <template #icon><CopyOutlined /></template>
            一键复制配置
          </a-button>
        </div>
        <div class="cfg-muted" style="margin-bottom: 8px">
          可直接挂载至 Claude Desktop、Cursor、Antigravity 或 Cherry Studio，暴露 5 个工具：
          <code>search_memories</code>、<code>list_conversations</code>、<code>get_conversation</code>、<code>list_action_items</code>、<code>ask_memories</code>。
        </div>
        <pre class="mcp-code">{{ mcpSnippet }}</pre>
      </div>
    </div>
  </a-modal>

  <!-- Daily / Weekly Memory Digest Modal -->
  <a-modal
    :open="digestModalOpen"
    title="AI 记忆日报 / 周报复盘（Digest）"
    :footer="null"
    width="660px"
    @cancel="emit('update:digestModalOpen', false)"
  >
    <div class="cfg-stack">
      <div class="digest-toolbar">
        <div class="omi-pill-tabs" style="width: 268px">
          <button class="omi-pill-tab" :class="{ active: digestPeriod === 'daily' }" @click="digestPeriod = 'daily'">
            今日复盘 (24h)
          </button>
          <button class="omi-pill-tab" :class="{ active: digestPeriod === 'weekly' }" @click="digestPeriod = 'weekly'">
            本周周报 (7天)
          </button>
        </div>
        <a-checkbox v-model:checked="digestPushWebhook">同步推送 Webhook</a-checkbox>
        <a-button type="primary" :loading="generatingDigest" @click="handleGenerateDigest">
          <template #icon><FileTextOutlined /></template>
          生成复盘
        </a-button>
      </div>

      <div v-if="digests.length > 0" class="digest-picker">
        <span class="cfg-muted">历史复盘：</span>
        <a-select
          v-model:value="activeDigestId"
          size="small"
          style="flex: 1"
          :options="digests.map((d) => ({ label: `${d.title}（${d.conversationCount}条记录 · ${d.openActionCount}待办）`, value: d.id }))"
        />
      </div>

      <div v-if="activeDigest" class="digest-body">{{ activeDigest.contentMd }}</div>
      <div v-else class="digest-empty">点击上方「生成复盘」，一键聚合当前空间跨会话核心结论与未完成待办。</div>
    </div>
  </a-modal>
</template>

<style scoped>
.cfg-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.cfg-card {
  background: #f8fafc;
  border: 1px solid #e6ebf2;
  border-radius: 12px;
  padding: 12px 14px;
}

.cfg-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.cfg-title {
  font-size: 13.5px;
  font-weight: 700;
  color: #0f172a;
}

.cfg-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.preset-row {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.preset-chip {
  border: 1px solid #dbe8fe;
  background: #ffffff;
  color: #1d63ed;
  border-radius: 999px;
  padding: 2px 9px;
  font-size: 11.5px;
  cursor: pointer;
}

.cfg-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.cfg-muted {
  font-size: 12.5px;
  color: #475569;
  line-height: 1.5;
}

.asr-warn-inline {
  margin-bottom: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #fffbeb;
  border: 1px solid #fcd34d;
  color: #92400e;
  font-size: 12px;
  line-height: 1.5;
}

.model-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e6ebf2;
}

.cfg-path {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11.5px;
  color: #64748b;
  margin-top: 2px;
}

.lic-pill {
  font-size: 11px;
  font-weight: 600;
  color: #15803d;
  background: #dcfce7;
  padding: 1px 7px;
  border-radius: 999px;
}

.status-pill {
  font-size: 11.5px;
  font-weight: 600;
  color: #475569;
  background: #e2e8f0;
  padding: 3px 10px;
  border-radius: 999px;
  flex-shrink: 0;
}

.status-pill.active {
  color: #1d4ed8;
  background: #dbeafe;
}

.mcp-code {
  margin: 0;
  padding: 12px;
  border-radius: 10px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
  line-height: 1.5;
  overflow-x: auto;
}

.kv-copy-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.kv-code {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: 6px 10px;
  border-radius: 8px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
}

.digest-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.digest-picker {
  display: flex;
  align-items: center;
  gap: 8px;
}

.digest-body {
  background: #f8fafc;
  border: 1px solid #e6ebf2;
  border-radius: 12px;
  padding: 14px;
  max-height: 380px;
  overflow-y: auto;
  font-size: 13px;
  line-height: 1.7;
  color: #1e293b;
  white-space: pre-wrap;
}

.digest-empty {
  text-align: center;
  padding: 40px 16px;
  border-radius: 12px;
  background: #f8fafc;
  color: #64748b;
  font-size: 13px;
}
</style>
