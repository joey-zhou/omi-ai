<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import WaveSurfer from 'wavesurfer.js';
import { PauseCircleFilled, PlayCircleFilled } from '@ant-design/icons-vue';

const props = defineProps<{
  audioUrl: string;
}>();

const emit = defineEmits<{
  (e: 'timeupdate', currentMs: number): void;
}>();

const containerRef = ref<HTMLElement | null>(null);
const isPlaying = ref(false);
const isReady = ref(false);
const loadError = ref('');
const currentTimeSec = ref(0);
const durationSec = ref(0);
const playbackRate = ref(1);

let ws: WaveSurfer | null = null;
const rates = [1, 1.25, 1.5, 2];

function formatClock(sec: number): string {
  const safe = Math.max(0, Math.floor(sec));
  const m = Math.floor(safe / 60);
  const s = safe % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

function initWaveSurfer() {
  if (ws) {
    ws.destroy();
    ws = null;
  }
  isPlaying.value = false;
  isReady.value = false;
  loadError.value = '';
  currentTimeSec.value = 0;
  durationSec.value = 0;

  if (!containerRef.value || !props.audioUrl) {
    return;
  }

  ws = WaveSurfer.create({
    container: containerRef.value,
    waveColor: '#cbd5e1',
    progressColor: '#1d63ed',
    cursorColor: '#0ea5e9',
    cursorWidth: 2,
    barWidth: 3,
    barGap: 2,
    barRadius: 3,
    height: 58,
    normalize: true,
    url: props.audioUrl
  });

  ws.on('ready', (dur: number) => {
    isReady.value = true;
    durationSec.value = dur;
    ws?.setPlaybackRate(playbackRate.value);
  });
  ws.on('play', () => {
    isPlaying.value = true;
  });
  ws.on('pause', () => {
    isPlaying.value = false;
  });
  ws.on('finish', () => {
    isPlaying.value = false;
  });
  ws.on('timeupdate', (sec: number) => {
    currentTimeSec.value = sec;
    emit('timeupdate', Math.round(sec * 1000));
  });
  ws.on('error', () => {
    loadError.value = '暂无可播放的原声音频文件';
  });
}

function togglePlay() {
  if (!ws || !isReady.value) return;
  ws.playPause();
}

function cycleRate() {
  const idx = rates.indexOf(playbackRate.value);
  playbackRate.value = rates[(idx + 1) % rates.length];
  ws?.setPlaybackRate(playbackRate.value);
}

function seekToMs(ms: number) {
  if (!ws || !isReady.value) return;
  const targetSec = Math.max(0, ms / 1000);
  ws.setTime(targetSec);
  void ws.play();
}

defineExpose({ seekToMs });

onMounted(initWaveSurfer);
watch(() => props.audioUrl, initWaveSurfer);
onBeforeUnmount(() => {
  ws?.destroy();
  ws = null;
});
</script>

<template>
  <div class="wave-card">
    <div class="wave-controls">
      <button class="wave-play-btn" :disabled="!isReady" @click="togglePlay" title="播放 / 暂停">
        <PauseCircleFilled v-if="isPlaying" />
        <PlayCircleFilled v-else />
      </button>
      <div class="wave-body">
        <div ref="containerRef" class="wave-canvas" />
        <div v-if="loadError" class="wave-error">{{ loadError }}</div>
      </div>
      <div class="wave-meta">
        <span class="wave-time">{{ formatClock(currentTimeSec) }} / {{ formatClock(durationSec) }}</span>
        <button class="wave-rate-btn" @click="cycleRate">{{ playbackRate }}x</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.wave-card {
  background: linear-gradient(135deg, #f8fbff, #f1f6ff);
  border: 1px solid #dbe8fe;
  border-radius: 14px;
  padding: 12px 16px;
}

.wave-controls {
  display: flex;
  align-items: center;
  gap: 14px;
}

.wave-play-btn {
  border: none;
  background: transparent;
  color: #1d63ed;
  font-size: 38px;
  line-height: 1;
  cursor: pointer;
  padding: 0;
  display: flex;
  align-items: center;
}

.wave-play-btn:disabled {
  color: #94a3b8;
  cursor: not-allowed;
}

.wave-body {
  flex: 1;
  min-width: 0;
}

.wave-canvas {
  width: 100%;
}

.wave-error {
  font-size: 12px;
  color: #64748b;
  margin-top: 4px;
}

.wave-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
  flex-shrink: 0;
}

.wave-time {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  color: #334155;
}

.wave-rate-btn {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #1e293b;
  border-radius: 8px;
  padding: 2px 8px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
</style>
