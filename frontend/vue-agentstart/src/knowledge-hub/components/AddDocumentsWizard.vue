<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { FileText, Upload } from '@lucide/vue';
import { Modal } from '../../ui/components/Modal';
import { ShadcnBoolean as Checkbox } from '../../ui/components/ShadcnBoolean';
import { ShadcnSelect as Select } from '../../ui/components/ShadcnSelect';
import { Button } from '../../ui/shadcn/button';
import { Input } from '../../ui/shadcn/input';
import { buildProcessRule, ruleError } from '../processRule';
import type { ChunkPreview, DocumentRow, ProcessRule } from '../types';
import ProcessRuleEditor from './ProcessRuleEditor.vue';

const props = defineProps<{
  open: boolean;
  creating?: boolean;
  datasetName?: string;
  processRule?: ProcessRule;
  previewChunks?: (file: File, rule: ProcessRule, limit?: number) => Promise<ChunkPreview>;
  prepare: (rule: ProcessRule, makeDefault: boolean, files: File[], name: string) => Promise<string | undefined>;
  uploadDocument?: (id: string, file: File, rule?: ProcessRule) => Promise<DocumentRow | void>;
  replayIngestionJob?: (id: string, documentId: string) => Promise<boolean>;
  reparseDocument?: (id: string, documentId: string) => Promise<DocumentRow>;
  settingsError?: string;
  busy?: boolean;
}>();
const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'finished', datasetId: string): void;
  (e: 'skip-to-empty'): void;
}>();

type Row = {
  file: File;
  state: '等待上传' | '上传中' | '已提交' | '可检索' | '已停用' | '上传失败' | '处理失败';
  error?: string;
  documentId?: string;
};
const step = ref(1);
const rows = ref<Row[]>([]);
const name = ref('');
const datasetId = ref('');
const dragging = ref(false);
const blocked = ref(false);
const error = ref('');
const rejected = ref<string[]>([]);
const rule = ref<ProcessRule>({});
const makeDefault = ref(false);
const previewIndex = ref(0);
const preview = ref<ChunkPreview>();
const previewError = ref('');
const previewing = ref(false);
const accepted = computed(() => rows.value.filter(row => ['已提交', '可检索', '已停用'].includes(row.state)).length);
const invalid = computed(() => ruleError(rule.value));
const isImage = (file: File) => /\.(?:png|jpe?g)$/i.test(file.name);
const imageHint = computed(() => !rule.value.ocrEnabled && rows.value.some(row => isImage(row.file))
  ? 'PNG 和 JPEG 没有文字层，请勾选 OCR 并配置默认连接，或移除图片。' : '');
const selected = computed(() => rows.value[previewIndex.value]?.file);
let request = 0;
watch([rule, selected], () => {
  request++;
  preview.value = undefined;
  previewError.value = '';
  previewing.value = false;
}, { deep: true, flush: 'sync' });

watch(() => props.open, open => {
  if (!open) return;
  step.value = 1;
  rows.value = [];
  name.value = '';
  datasetId.value = '';
  rejected.value = [];
  error.value = '';
  makeDefault.value = false;
  previewIndex.value = 0;
  rule.value = buildProcessRule(props.processRule ?? { template: 'STRUCTURE_AWARE', chunkTokens: 1024 });
}, { immediate: true });

function close() {
  if (blocked.value) return;
  emit('update:open', false);
  if (datasetId.value) emit('finished', datasetId.value);
}

function add(files?: FileList | null) {
  dragging.value = false;
  rejected.value = [];
  for (const file of Array.from(files ?? [])) {
    const reason = !file.size ? '文件为空' : isImage(file) && file.size > 10 * 1024 * 1024 ? 'OCR 图片超过 10 MiB'
      : file.size > 15 * 1024 * 1024 ? '超过 15 MiB'
      : rows.value.length >= 5 ? '每批最多 5 个文件' : '';
    if (reason) rejected.value.push(file.name + ' · ' + reason);
    else rows.value.push({ file, state: '等待上传' });
  }
}
function onFiles(event: Event) {
  const input = event.target as HTMLInputElement;
  add(input.files);
  input.value = '';
}
function next() {
  if (!name.value) name.value = rows.value[0].file.name.replace(/\.[^.]+$/, '') || '知识库';
  previewIndex.value = 0;
  step.value = 2;
}

async function loadPreview() {
  if (!props.previewChunks || !selected.value || invalid.value) return;
  const id = ++request;
  preview.value = undefined;
  previewing.value = true;
  previewError.value = '';
  try {
    const result = await props.previewChunks(selected.value, { ...buildProcessRule(rule.value), ocrEnabled: false }, 10);
    if (id === request) preview.value = result;
  } catch (e) {
    if (id === request) previewError.value = e instanceof Error ? e.message : String(e);
  } finally {
    if (id === request) previewing.value = false;
  }
}

// A confirmed dataset ID and immutable rule snapshot survive every per-file retry.
let snapshot: ProcessRule;
async function upload(row: Row) {
  row.state = '上传中';
  row.error = '';
  try {
    let document: DocumentRow | void;
    if (row.documentId) {
      // A synchronous FAILED response already owns a document. Retry in-place.
      if (props.reparseDocument) {
        document = await props.reparseDocument(datasetId.value, row.documentId);
      } else if (await props.replayIngestionJob?.(datasetId.value, row.documentId)) {
        row.state = '已提交';
        return;
      } else {
        throw new Error('此文档未处于可重放状态，请在文档列表查看最新状态。');
      }
    } else {
      if (!props.uploadDocument) throw new Error('未连接文件上传接口。');
      document = await props.uploadDocument(datasetId.value, row.file, snapshot);
    }
    if (document?.status === 'FAILED') {
      row.documentId = document.id;
      throw new Error(document.errorMessage || '文档处理失败');
    }
    row.state = document?.status === 'AVAILABLE' ? (document.enabled ? '可检索' : '已停用') : '已提交';
  } catch (e) {
    row.state = row.documentId ? '处理失败' : '上传失败';
    row.error = e instanceof Error ? e.message : String(e);
  }
}
async function submit() {
  if (blocked.value || props.busy || props.settingsError || invalid.value || imageHint.value || datasetId.value || !rows.value.length) return;
  blocked.value = true;
  error.value = '';
  try {
    snapshot = buildProcessRule(rule.value);
    const id = await props.prepare(snapshot, makeDefault.value, rows.value.map(row => row.file), name.value.trim());
    if (!id) return;
    datasetId.value = id;
    step.value = 3;
    for (const row of rows.value) await upload(row);
  } catch (e) {
    error.value = e instanceof Error ? e.message : String(e);
  } finally {
    blocked.value = false;
  }
}
async function retry(row: Row) {
  if (blocked.value || !row.error) return;
  blocked.value = true;
  try { await upload(row); } finally { blocked.value = false; }
}
</script>

<template>
  <Modal :open="open" :title="creating ? '创建知识库' : '添加文件 · ' + datasetName" :width="step === 2 ? 1080 : 680"
    :closable="!blocked" :mask-closable="false" :keyboard="!blocked" @update:open="close">
    <div class="kh-import">
      <ol class="kh-steps">
        <li v-for="(label, index) in ['选择文件', '分段与预览', '上传进度']" :key="label" :aria-current="index + 1 === step ? 'step' : undefined">
          {{ index + 1 }}　{{ label }}
        </li>
      </ol>
      <div v-if="step === 1" class="kh-files">
        <label class="kh-dropzone" :class="{ dragging }" @dragover.prevent="dragging = true" @dragleave="dragging = false" @drop.prevent="add($event.dataTransfer?.files)">
          <Upload :size="25" />
          <span>拖入文档或点击选择文件</span>
          <small>支持 PDF、Word、Excel、CSV、TSV、Markdown、PNG、JPEG 等。每批最多 5 个文件，每个不超过 15 MiB，OCR 图片不超过 10 MiB。</small>
          <input type="file" class="sr-only" multiple aria-label="选择文件" @change="onFiles" />
        </label>
        <div v-if="rejected.length" role="alert"><strong>以下文件未加入本批</strong>
          <p v-for="(reason, index) in rejected" :key="index">{{ reason }}</p>
        </div>
        <div v-for="(row, i) in rows" :key="i" class="kh-file">
          <FileText :size="16" /><span>{{ row.file.name }}</span><small>{{ Math.ceil(row.file.size / 1024) }} KB</small>
          <Button variant="ghost" size="sm" @click="rows.splice(i, 1)">移除</Button>
        </div>
        <Button v-if="creating" variant="link" @click="emit('skip-to-empty')">创建空知识库</Button>
      </div>
      <div v-else-if="step === 2" class="kh-columns">
        <fieldset :disabled="blocked" class="kh-options">
          <label v-if="creating">知识库名称<Input v-model="name" aria-label="知识库名称" /></label>
          <ProcessRuleEditor v-model="rule" />
          <p v-if="invalid || imageHint" role="alert">{{ invalid || imageHint }}</p>
          <template v-if="!creating">
            <label class="kh-default"><Checkbox v-model="makeDefault" />将本批规则设为全库默认</label>
            <small>{{ makeDefault ? '新规则将用于后续导入，已入库的文档保持不变。' : '规则仅用于本批文件，保留原有库设置。' }}</small>
          </template>
          <slot name="settings" />
          <p v-if="settingsError" role="alert">{{ settingsError }}</p>
        </fieldset>
        <section class="kh-preview" aria-label="分段预览">
          <div class="kh-preview-controls">
            <Select v-model="previewIndex" aria-label="选择预览文件">
              <option v-for="(row, i) in rows" :key="i" :value="i">{{ row.file.name }}</option>
            </Select>
            <Button variant="outline" :disabled="!previewChunks || !!invalid || previewing || blocked" @click="loadPreview">
              {{ previewing ? '分段中…' : '预览分段' }}
            </Button>
          </div>
          <small v-if="rule.ocrEnabled">预览不含 OCR 识别结果。</small>
          <p v-if="previewError" role="alert">{{ previewError }}</p>
          <template v-else-if="preview">
            <p>{{ preview.parser }} · 共 {{ preview.totalChunks }} 段，展示前 {{ preview.chunks.length }} 段</p>
            <p v-for="warning in preview.warnings" :key="warning" role="status">{{ warning }}</p>
            <article v-for="item in preview.chunks" :key="item.index">
              <small>第 {{ item.index }} 段 · {{ item.tokens }} Tokens</small>
              <p>{{ item.text }}</p>
            </article>
          </template>
          <p v-else-if="!previewing">{{ previewChunks ? '选择文件并预览分段，检查边界和上下文。' : '当前环境未提供分段预览。' }}</p>
        </section>
      </div>
      <div v-else class="kh-files" aria-live="polite">
        <strong>{{ creating ? '知识库已创建 · ' : '' }}已提交 {{ accepted }} / {{ rows.length }} 个文件</strong>
        <progress :value="accepted" :max="rows.length" />
        <small>提交后仍需解析并构建索引。请在文档列表查看处理状态。</small>
        <div v-for="(row, i) in rows" :key="i" class="kh-file">
          <span>{{ row.file.name }}<small v-if="row.error" role="alert">{{ row.error }}</small></span>
          {{ row.state }}
          <small v-if="row.error && rule.ocrEnabled">重试可能产生 OCR 费用</small>
          <Button v-if="row.error && (!row.documentId || reparseDocument || replayIngestionJob)" variant="outline" size="sm" :disabled="blocked" @click="retry(row)">重试</Button>
        </div>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
    </div>
    <template #footer>
      <Button v-if="step === 1" :disabled="!rows.length" @click="next">下一步</Button>
      <template v-if="step === 2">
        <Button variant="outline" :disabled="blocked" @click="step = 1">上一步</Button>
        <Button :disabled="blocked || busy || !!invalid || !!imageHint || !!settingsError || (creating && !name.trim())" @click="submit">
          {{ blocked ? '提交中…' : '保存并处理' }}
        </Button>
      </template>
      <Button v-if="step === 3" :disabled="blocked" @click="close">前往文档</Button>
    </template>
  </Modal>
</template>

<style scoped>
.kh-import { display: grid; gap: 18px; color: var(--kh-color-text-primary); font-size: 13px; }
.kh-import small { display: block; line-height: 1.6; color: var(--kh-color-text-secondary); }
.kh-steps { display: flex; gap: 20px; list-style: none; margin: 0; padding: 0 0 12px; border-bottom: 1px solid var(--kh-color-divider); color: var(--kh-color-text-secondary); }
.kh-steps [aria-current] { color: var(--kh-color-primary-strong); font-weight: 600; }
.kh-files, .kh-options { display: grid; gap: 14px; }
.kh-dropzone { cursor: pointer; min-height: 145px; display: grid; justify-items: center; align-content: center; gap: 9px; padding: 18px; text-align: center; background: var(--kh-color-surface-sunken); border: 1px dashed var(--kh-color-border-hover); border-radius: 10px; }
.kh-dropzone:hover, .kh-dropzone.dragging, .kh-dropzone:focus-within { border-color: var(--kh-color-primary); background: var(--kh-color-primary-soft); }
.kh-file, .kh-default, .kh-preview-controls { display: flex; align-items: center; gap: 10px; }
.kh-file span { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.kh-file { padding: 10px 0; border-bottom: 1px solid var(--kh-color-divider); }
.kh-files progress { accent-color: var(--kh-color-primary); width: 100%; }
.kh-import [role=alert] { color: var(--kh-color-danger); overflow-wrap: anywhere; }
.kh-columns { display: grid; grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr); gap: 20px; }
.kh-options, .kh-preview { border: 0; padding: 0 12px 12px 0; margin: 0; min-width: 0; max-height: min(60vh, 670px); overflow: auto; }
.kh-options > label:not(.kh-default) { display: grid; gap: 7px; }
.kh-preview { padding: 14px; background: var(--kh-color-surface-sunken); border-radius: 10px; }
.kh-preview-controls > :first-child { min-width: 0; flex: 1; }
.kh-preview p { margin: 12px 0; line-height: 1.6; overflow-wrap: anywhere; white-space: pre-wrap; }
.kh-preview article { background: var(--kh-color-surface); border: 1px solid var(--kh-color-divider); padding: 14px; margin-top: 12px; border-radius: 8px; }
@media (max-width: 840px) {
  .kh-columns { grid-template-columns: minmax(0,1fr); }
  .kh-options, .kh-preview { max-height: none; }
  .kh-steps { gap: 12px; font-size: 12px; }
}
</style>
