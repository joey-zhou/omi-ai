<script setup lang="ts">
import { ref } from 'vue';
import { SendOutlined, ThunderboltOutlined } from '@ant-design/icons-vue';
import type { ChatAskResult } from '../api/omiApi';
import { askMemories } from '../api/omiApi';

const props = defineProps<{
  token: string;
  spaceId?: number | null;
}>();

const emit = defineEmits<{
  (e: 'openConversation', conversationId: number): void;
}>();

const question = ref('');
const loading = ref(false);
const latestResult = ref<ChatAskResult | null>(null);
const errorMsg = ref('');

const quickQuestions = ['总结最近录音核心内容', '最近有哪些待办或会议附件？'];

async function submit(preset?: string) {
  const q = (preset ?? question.value).trim();
  if (!q || loading.value) return;
  question.value = '';
  loading.value = true;
  errorMsg.value = '';
  try {
    latestResult.value = await askMemories(props.token, q, 5, props.spaceId ?? null);
  } catch (err) {
    errorMsg.value = err instanceof Error ? err.message : '检索记忆失败';
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <div class="ask-bar">
    <div v-if="latestResult || errorMsg" class="ask-result">
      <div class="ask-result-header">
        <span><ThunderboltOutlined style="color: #1d63ed" /> 跨会话记忆回答（Qdrant）</span>
        <button class="ask-close" @click="latestResult = null; errorMsg = ''">收起</button>
      </div>
      <div v-if="errorMsg" class="ask-error">{{ errorMsg }}</div>
      <template v-else-if="latestResult">
        <div class="ask-answer">{{ latestResult.answer }}</div>
        <div v-if="latestResult.matches.length" class="ask-sources">
          <button
            v-for="m in latestResult.matches.slice(0, 4)"
            :key="m.pointId"
            class="ask-source-chip"
            @click="emit('openConversation', m.conversationId)"
          >
            记录 #{{ m.conversationId }} · {{ m.speakerLabel }} · {{ Math.round(m.score * 100) }}%
          </button>
        </div>
      </template>
    </div>

    <div class="ask-input-row">
      <a-input
        v-model:value="question"
        placeholder="向我的历史记忆提问（跨会话 Qdrant 语义检索）…"
        :disabled="loading"
        @pressEnter="submit()"
      />
      <a-button type="primary" :loading="loading" @click="submit()">
        <template #icon><SendOutlined /></template>
        提问
      </a-button>
    </div>

    <div v-if="!latestResult" class="ask-quick">
      <button v-for="q in quickQuestions" :key="q" class="ask-quick-chip" @click="submit(q)">
        {{ q }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.ask-bar {
  border-top: 1px solid #e6ebf2;
  background: #fcfdff;
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ask-result {
  background: #f4f8ff;
  border: 1px solid #dbe8fe;
  border-radius: 12px;
  padding: 10px 12px;
  max-height: 190px;
  overflow-y: auto;
}

.ask-result-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  font-weight: 600;
  color: #1e3a8a;
  margin-bottom: 6px;
}

.ask-close {
  border: none;
  background: transparent;
  color: #64748b;
  font-size: 12px;
  cursor: pointer;
}

.ask-answer {
  font-size: 13px;
  line-height: 1.55;
  color: #1e293b;
  white-space: pre-wrap;
}

.ask-error {
  font-size: 13px;
  color: #dc2626;
}

.ask-sources {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.ask-source-chip {
  border: none;
  background: #ffffff;
  color: #1d63ed;
  border-radius: 8px;
  padding: 3px 9px;
  font-size: 11.5px;
  font-weight: 600;
  cursor: pointer;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.06);
}

.ask-input-row {
  display: flex;
  gap: 8px;
}

.ask-quick {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ask-quick-chip {
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: #475569;
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  cursor: pointer;
}

.ask-quick-chip:hover {
  border-color: #93c5fd;
  color: #1d63ed;
}
</style>
