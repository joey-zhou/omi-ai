<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue';
import { message } from 'ant-design-vue';
import { AudioOutlined, BorderOutlined, CloudUploadOutlined } from '@ant-design/icons-vue';
import { buildWsListenUrl, uploadAudioRecording } from '../api/omiApi';
import type { SummaryStreamEvent } from '../api/omiApi';

const props = defineProps<{
  token: string;
  spaceId: number | null;
}>();

const emit = defineEmits<{
  (e: 'liveSegment', seg: { speaker: string; text: string }): void;
  (e: 'recordingState', active: boolean): void;
  (e: 'summaryEvent', evt: SummaryStreamEvent): void;
  (e: 'conversationReady', conversationId: number): void;
}>();

const recording = ref(false);
const uploading = ref(false);
const elapsedSec = ref(0);
const audioInputRef = ref<HTMLInputElement | null>(null);

let ws: WebSocket | null = null;
let audioCtx: AudioContext | null = null;
let mediaStream: MediaStream | null = null;
let processor: ScriptProcessorNode | null = null;
let timerHandle: number | null = null;
let closeSafetyTimer: number | null = null;

function formatElapsed(sec: number): string {
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

function downsampleTo16kInt16(input: Float32Array, sourceRate: number): ArrayBuffer {
  const targetRate = 16000;
  const ratio = sourceRate / targetRate;
  const outLen = Math.max(1, Math.floor(input.length / ratio));
  const out = new Int16Array(outLen);
  for (let i = 0; i < outLen; i += 1) {
    const idx = Math.min(input.length - 1, Math.floor(i * ratio));
    const s = Math.max(-1, Math.min(1, input[idx]));
    out[i] = s < 0 ? s * 32768 : s * 32767;
  }
  return out.buffer;
}

async function startRecording() {
  if (!navigator.mediaDevices?.getUserMedia) {
    message.error('当前浏览器环境不支持麦克风采集，请使用 HTTPS 或 localhost 访问');
    return;
  }
  try {
    mediaStream = await navigator.mediaDevices.getUserMedia({ audio: true });
    audioCtx = new AudioContext();
    const source = audioCtx.createMediaStreamSource(mediaStream);
    processor = audioCtx.createScriptProcessor(4096, 1, 1);

    const wsUrl = buildWsListenUrl(props.token, 'zh', props.spaceId);
    ws = new WebSocket(wsUrl);
    ws.binaryType = 'arraybuffer';

    ws.onmessage = (evt) => {
      try {
        const data = JSON.parse(String(evt.data));
        if (Array.isArray(data)) {
          for (const seg of data) {
            if (seg?.text) {
              emit('liveSegment', { speaker: seg.speaker || 'Speaker A', text: seg.text });
            }
          }
        } else if (
          data?.type === 'memory_processing_started' ||
          data?.type === 'summary_title' ||
          data?.type === 'summary_delta' ||
          data?.type === 'action_item' ||
          data?.type === 'summary_done'
        ) {
          emit('summaryEvent', data as SummaryStreamEvent);
        } else if (data?.type === 'memory_created' && data.conversation_id) {
          if (closeSafetyTimer != null) {
            clearTimeout(closeSafetyTimer);
            closeSafetyTimer = null;
          }
          message.success(`录音已归档至记录 #${data.conversation_id}`);
          emit('conversationReady', Number(data.conversation_id));
          if (ws && ws.readyState === WebSocket.OPEN && !recording.value) {
            ws.close();
            ws = null;
          }
        }
      } catch {
        // Ignore non-JSON frames
      }
    };

    ws.onerror = () => {
      message.error('实时转写通道连接中断');
      stopRecording(false);
    };

    processor.onaudioprocess = (evt) => {
      if (!ws || ws.readyState !== WebSocket.OPEN) return;
      const pcm = downsampleTo16kInt16(evt.inputBuffer.getChannelData(0), audioCtx?.sampleRate ?? 48000);
      ws.send(pcm);
    };

    source.connect(processor);
    processor.connect(audioCtx.destination);
    recording.value = true;
    elapsedSec.value = 0;
    emit('recordingState', true);
    timerHandle = window.setInterval(() => {
      elapsedSec.value += 1;
    }, 1000);
    message.info('已开启浏览器实时麦克风直录（/v4/listen）');
  } catch (err) {
    cleanupAudio();
    message.error(err instanceof Error ? `无法访问麦克风：${err.message}` : '无法开启麦克风录音');
  }
}

function stopRecording(sendFinalize = true) {
  if (timerHandle != null) {
    clearInterval(timerHandle);
    timerHandle = null;
  }
  if (ws && ws.readyState === WebSocket.OPEN && sendFinalize) {
    const activeSocket = ws;
    activeSocket.send(JSON.stringify({ type: 'finalize' }));
    if (closeSafetyTimer != null) {
      clearTimeout(closeSafetyTimer);
    }
    // Keep socket open until memory_created arrives so finish-first summary deltas complete cleanly.
    closeSafetyTimer = window.setTimeout(() => {
      if (activeSocket.readyState === WebSocket.OPEN) {
        activeSocket.close();
      }
      if (ws === activeSocket) {
        ws = null;
      }
      closeSafetyTimer = null;
    }, 30000);
  } else if (ws) {
    ws.close();
    ws = null;
  }
  cleanupAudio();
  recording.value = false;
  emit('recordingState', false);
}

function cleanupAudio() {
  if (processor) {
    processor.disconnect();
    processor = null;
  }
  if (audioCtx) {
    void audioCtx.close();
    audioCtx = null;
  }
  if (mediaStream) {
    for (const track of mediaStream.getTracks()) {
      track.stop();
    }
    mediaStream = null;
  }
}

function toggleMic() {
  if (recording.value) {
    stopRecording(true);
  } else {
    void startRecording();
  }
}

function triggerAudioUpload() {
  audioInputRef.value?.click();
}

async function onAudioPicked(evt: Event) {
  const input = evt.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploading.value = true;
  try {
    const detail = await uploadAudioRecording(props.token, file, 'zh', props.spaceId);
    message.success(`已导入并解析音频「${file.name}」（记录 #${detail.conversation.id}）`);
    emit('conversationReady', detail.conversation.id);
  } catch (err) {
    message.error(err instanceof Error ? err.message : '音频导入失败');
  } finally {
    uploading.value = false;
  }
}

onBeforeUnmount(() => {
  if (closeSafetyTimer != null) {
    clearTimeout(closeSafetyTimer);
    closeSafetyTimer = null;
  }
  if (recording.value) {
    stopRecording(false);
  }
});
</script>

<template>
  <div class="rec-group">
    <a-button
      size="small"
      :type="recording ? 'primary' : 'primary'"
      :danger="recording"
      @click="toggleMic"
    >
      <template #icon>
        <BorderOutlined v-if="recording" />
        <AudioOutlined v-else />
      </template>
      {{ recording ? `停止 ${formatElapsed(elapsedSec)}` : '开始录音' }}
    </a-button>

    <a-button size="small" :loading="uploading" @click="triggerAudioUpload" title="上传 WAV/PCM/MP3 录音文件自动转写与声纹标人">
      <template #icon><CloudUploadOutlined /></template>
      导入音频
    </a-button>
    <input
      ref="audioInputRef"
      type="file"
      accept=".wav,.pcm,.mp3,.m4a,.webm,audio/*"
      style="display: none"
      @change="onAudioPicked"
    />
  </div>
</template>

<style scoped>
.rec-group {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
</style>
