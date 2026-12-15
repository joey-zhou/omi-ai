<script setup lang="ts">
import { nextTick, ref, watch } from 'vue';
import { message } from 'ant-design-vue';
import {
  FilePdfOutlined,
  LeftOutlined,
  RightOutlined,
  UploadOutlined,
  ZoomInOutlined,
  ZoomOutOutlined
} from '@ant-design/icons-vue';
import * as pdfjsLib from 'pdfjs-dist';
import pdfWorkerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url';
import type { AttachmentSummary } from '../api/omiApi';
import { fetchAttachmentBytes, uploadAttachment } from '../api/omiApi';

// Use locally bundled Apache-2.0 PDF.js worker for 100% air-gapped self-hosted rendering.
pdfjsLib.GlobalWorkerOptions.workerSrc = pdfWorkerUrl;

const props = defineProps<{
  token: string;
  conversationId: number;
  attachments: AttachmentSummary[];
}>();

const emit = defineEmits<{
  (e: 'uploaded', item: AttachmentSummary): void;
}>();

const fileInputRef = ref<HTMLInputElement | null>(null);
const canvasRef = ref<HTMLCanvasElement | null>(null);

const selectedId = ref<number | null>(null);
const uploading = ref(false);
const rendering = ref(false);
const currentPage = ref(1);
const totalPages = ref(0);
const scale = ref(1.0);
const showExtractedText = ref(false);
const renderError = ref('');

let activePdf: pdfjsLib.PDFDocumentProxy | null = null;

function selectedAttachment(): AttachmentSummary | null {
  return props.attachments.find((a) => a.id === selectedId.value) ?? null;
}

async function renderPage() {
  if (!activePdf || !canvasRef.value) return;
  rendering.value = true;
  renderError.value = '';
  try {
    const page = await activePdf.getPage(currentPage.value);
    const viewport = page.getViewport({ scale: scale.value });
    const canvas = canvasRef.value;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    canvas.width = Math.floor(viewport.width);
    canvas.height = Math.floor(viewport.height);
    await page.render({ canvasContext: ctx, canvas, viewport }).promise;
  } catch {
    renderError.value = 'PDF 页面渲染失败';
  } finally {
    rendering.value = false;
  }
}

async function loadSelectedPdf() {
  if (activePdf) {
    await activePdf.destroy();
    activePdf = null;
  }
  totalPages.value = 0;
  currentPage.value = 1;
  renderError.value = '';
  if (!selectedId.value) return;

  rendering.value = true;
  try {
    const bytes = await fetchAttachmentBytes(props.token, selectedId.value);
    const task = pdfjsLib.getDocument({ data: new Uint8Array(bytes) });
    activePdf = await task.promise;
    totalPages.value = activePdf.numPages;
    await nextTick();
    await renderPage();
  } catch {
    renderError.value = '无法加载此 PDF 附件';
  } finally {
    rendering.value = false;
  }
}

function triggerUpload() {
  fileInputRef.value?.click();
}

async function onFilePicked(evt: Event) {
  const input = evt.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploading.value = true;
  try {
    const saved = await uploadAttachment(props.token, props.conversationId, file);
    message.success(`已上传并索引 ${saved.fileName}（${saved.pageCount} 页）`);
    emit('uploaded', saved);
    selectedId.value = saved.id;
  } catch (err) {
    message.error(err instanceof Error ? err.message : 'PDF 上传失败');
  } finally {
    uploading.value = false;
  }
}

function prevPage() {
  if (currentPage.value > 1) {
    currentPage.value -= 1;
    void renderPage();
  }
}

function nextPage() {
  if (currentPage.value < totalPages.value) {
    currentPage.value += 1;
    void renderPage();
  }
}

function adjustScale(delta: number) {
  scale.value = Math.min(1.8, Math.max(0.6, Number((scale.value + delta).toFixed(2))));
  void renderPage();
}

watch(
  () => props.attachments,
  (list) => {
    if (list.length === 0) {
      selectedId.value = null;
      return;
    }
    if (!selectedId.value || !list.some((a) => a.id === selectedId.value)) {
      selectedId.value = list[0].id;
    }
  },
  { immediate: true }
);

watch(selectedId, () => {
  void loadSelectedPdf();
});

watch(showExtractedText, async (isText) => {
  if (!isText && activePdf) {
    await nextTick();
    void renderPage();
  }
});
</script>

<template>
  <div class="pdf-panel">
    <div class="pdf-header">
      <div class="pdf-title">
        <FilePdfOutlined style="color: #dc2626" />
        <span>会议 PDF 附件</span>
      </div>
      <a-button size="small" type="primary" ghost :loading="uploading" @click="triggerUpload">
        <template #icon><UploadOutlined /></template>
        上传 PDF
      </a-button>
      <input ref="fileInputRef" type="file" accept="application/pdf,.pdf" style="display: none" @change="onFilePicked" />
    </div>

    <div v-if="attachments.length === 0" class="pdf-empty">
      暂无会议 PDF，上传后支持本地 PDF.js 预览与 Qdrant 联合检索
    </div>

    <template v-else>
      <div class="pdf-toolbar">
        <a-select
          v-model:value="selectedId"
          size="small"
          style="flex: 1; min-width: 120px"
          :options="attachments.map((a) => ({ label: `${a.fileName} (${a.pageCount}页)`, value: a.id }))"
        />
        <div class="omi-pill-tabs" style="width: 112px; flex-shrink: 0">
          <button class="omi-pill-tab" :class="{ active: !showExtractedText }" style="padding: 3px 6px; font-size: 12px" @click="showExtractedText = false">
            预览
          </button>
          <button class="omi-pill-tab" :class="{ active: showExtractedText }" style="padding: 3px 6px; font-size: 12px" @click="showExtractedText = true">
            文本
          </button>
        </div>
      </div>

      <div v-if="showExtractedText" class="pdf-text-box">
        {{ selectedAttachment()?.previewText || '该 PDF 未抽取到纯文本内容' }}
      </div>

      <div v-else class="pdf-viewer-wrap">
        <div class="pdf-pager">
          <a-space size="small">
            <a-button size="small" :disabled="currentPage <= 1" @click="prevPage"><LeftOutlined /></a-button>
            <span class="pdf-page-label">{{ currentPage }} / {{ totalPages || '-' }}</span>
            <a-button size="small" :disabled="currentPage >= totalPages" @click="nextPage"><RightOutlined /></a-button>
          </a-space>
          <a-space size="small">
            <a-button size="small" @click="adjustScale(-0.15)"><ZoomOutOutlined /></a-button>
            <span class="pdf-page-label">{{ Math.round(scale * 100) }}%</span>
            <a-button size="small" @click="adjustScale(0.15)"><ZoomInOutlined /></a-button>
          </a-space>
        </div>
        <div class="pdf-canvas-scroll">
          <div v-if="renderError" class="pdf-empty">{{ renderError }}</div>
          <canvas v-show="!renderError" ref="canvasRef" class="pdf-canvas" />
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.pdf-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.pdf-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.pdf-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 700;
  color: #0f172a;
}

.pdf-empty {
  padding: 20px 14px;
  text-align: center;
  border-radius: 12px;
  background: #f8fafc;
  color: #64748b;
  font-size: 12.5px;
  line-height: 1.5;
}

.pdf-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pdf-viewer-wrap {
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  overflow: hidden;
  background: #f8fafc;
}

.pdf-pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px;
  background: #ffffff;
  border-bottom: 1px solid #e2e8f0;
}

.pdf-page-label {
  font-size: 12px;
  color: #475569;
  font-variant-numeric: tabular-nums;
}

.pdf-canvas-scroll {
  max-height: 360px;
  overflow: auto;
  padding: 10px;
  display: flex;
  justify-content: center;
}

.pdf-canvas {
  max-width: 100%;
  height: auto;
  border-radius: 4px;
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.08);
  background: #ffffff;
}

.pdf-text-box {
  max-height: 320px;
  overflow: auto;
  padding: 12px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  font-size: 12.5px;
  line-height: 1.65;
  color: #334155;
  white-space: pre-wrap;
}
</style>
