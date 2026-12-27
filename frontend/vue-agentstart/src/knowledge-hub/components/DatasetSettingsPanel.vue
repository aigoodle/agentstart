<script setup lang="ts">
import { Popover, PopoverTrigger, PopoverContent } from '../../ui/shadcn/popover';
import { Card as AsShadcnCard } from '../../ui/shadcn/card';

import { ShadcnBoolean as AsShadcnBoolean } from '../../ui/components/ShadcnBoolean';
import { Button as AsShadcnButton } from '../../ui/shadcn/button';
import { Input as AsShadcnInput } from '../../ui/shadcn/input';
import { Textarea as AsShadcnTextarea } from '../../ui/shadcn/textarea';
import { ShadcnSelect as AsShadcnSelect } from '../../ui/components/ShadcnSelect';

import { computed, nextTick, ref, watch } from 'vue';

import GroupedModelSelect, {
  type GroupedModelSelectOption,
} from '../../model-provider-hub/components/GroupedModelSelect.vue';
import type { EmbeddingModelOption } from '../types/api';
import type { ChunkingTemplate, ProcessRule, RetrievalConfig, RagCapabilities } from '../types';
import { buildProcessRule, ruleError } from '../processRule';
import { policyErrorMessage, restorePolicy, retrievalConfigFromPolicy } from '../retrievalPolicy';
import ProcessRuleEditor from './ProcessRuleEditor.vue';
import RagPolicyEditor from './RagPolicyEditor.vue';

interface DatasetForm {
  id: string;
  name: string;
  description?: string;
  icon?: string;
  iconBg?: string;
  permission?: 'ONLY_ME' | 'ORG_MEMBERS';
  processRule?: ProcessRule;
  chunkMode?: 'general' | 'parent-child' | 'qa' | 'structure-aware' | 'markdown' | 'one';
  // Per-chunk-mode parameters — pre-seeded from the dataset's persisted
  // processRule so the panel opens showing the actual current setup. Empty
  // values fall back to the same wizard defaults (1024 / 50 / PARAGRAPH / …).
  chunkTokens?: number;
  overlapTokens?: number;
  parentMode?: 'FULL_DOC' | 'PARAGRAPH';
  parentChunkTokens?: number;
  removeExtraWhitespace?: boolean;
  removeUrlsEmails?: boolean;
  indexingTechnique?: 'ECONOMY' | 'HIGH_QUALITY';
  keywordCount?: number;
  embeddingModelId?: string;
  autoSummary?: boolean;
  /** Optional legacy fields are retained for standalone hosts. */
  retrievalConfig?: RetrievalConfig;
  // Legacy — kept so existing DatasetDetailDrawer field-by-field save code
  // still compiles. Panel wraps them into {@code retrievalConfig} on mount.
  retrievalMethod?: 'FULL_TEXT' | 'HYBRID' | 'VECTOR';
  rerankEnabled?: boolean;
  rerankModelId?: string;
}

interface Props {
  dataset: DatasetForm;
  capabilities?: RagCapabilities;
  /** Route retrieval settings to the unified RAG workbench when embedded in the drawer. */
  retrievalManagedExternally?: boolean;
  embeddingModels?: EmbeddingModelOption[];
  rerankModels?: Array<{ id: string; label: string }>;
  documentCount?: number;
  /**
   * Tenant-scoped default embedding model id from
   * {@code /models/defaults} — auto-selected when the dataset itself has no
   * {@code embeddingModelId} yet, so a fresh dataset opens with the shared
   * default rather than "选择一个 Embedding 模型" placeholder.
   */
  defaultEmbeddingModelId?: null | string;
}

const props = withDefaults(defineProps<Props>(), {
  retrievalManagedExternally: false,
  embeddingModels: () => [],
  rerankModels: () => [],
  documentCount: 0,
  defaultEmbeddingModelId: null,
});

const emit = defineEmits<{
  (e: 'save', payload: Partial<DatasetForm>): void;
  (e: 'open-rag'): void;
}>();

const templates: Record<NonNullable<DatasetForm['chunkMode']>, ChunkingTemplate> = {
  general: 'NAIVE', 'parent-child': 'PARENT_CHILD', qa: 'QA', 'structure-aware': 'STRUCTURE_AWARE',
  markdown: 'MARKDOWN', one: 'ONE',
};
function loadRule(dataset: DatasetForm) {
  if (dataset.processRule) return buildProcessRule(dataset.processRule);
  const rule = buildProcessRule({ template: templates[dataset.chunkMode ?? 'general'] });
  for (const field of ['chunkTokens', 'overlapTokens', 'parentMode', 'parentChunkTokens',
    'removeExtraWhitespace', 'removeUrlsEmails'] as const) {
    if (dataset[field] != null) Object.assign(rule, { [field]: dataset[field] });
  }
  return rule;
}
function loadPolicy(dataset: DatasetForm) {
  return restorePolicy(dataset.retrievalConfig ?? {
    method: dataset.retrievalMethod ?? 'VECTOR', rerankEnabled: dataset.rerankEnabled,
    rerankModelId: dataset.rerankModelId,
  });
}
const form = ref<DatasetForm>({ ...props.dataset });
const rule = ref(loadRule(props.dataset));
const policy = ref(loadPolicy(props.dataset));
const invalid = computed(() => ruleError(rule.value) ||
  (!props.retrievalManagedExternally && policyErrorMessage(policy.value, props.capabilities)));
const dirty = ref(false);
let seeding = false;
watch(() => props.dataset, cancel);
watch([form, rule, policy], () => {
  if (!seeding) dirty.value = true;
}, { deep: true });
const chunkModeLocked = computed(() => (props.documentCount ?? 0) > 0);

// ---- Embedding model picker options ----
// The grouped dropdown lives in the shared `GroupedModelSelect`. We just adapt
// the wire shape (`EmbeddingModelOption`) to the picker's option shape here —
// everything else (grouping, search, brand icons) lives in the shared
// component so 系统默认模型 uses the same UX.
const embedOptions = computed<GroupedModelSelectOption[]>(() =>
  props.embeddingModels.map((m) => ({
    id: m.id,
    label: m.label,
    providerName: m.providerName,
    providerLabel: m.providerLabel,
    isDefault: m.isDefault,
  })),
);
function onPickEmbedding(id: null | string) {
  form.value.embeddingModelId = id ?? undefined;
}

/**
 * Auto-select the tenant default embedding model when the dataset opens with
 * an empty `embeddingModelId`. Fires whenever the default id or the model list
 * changes so hosts that load these async still get the preselection.
 */
watch(
  () => [
    props.dataset,
    props.defaultEmbeddingModelId,
    props.embeddingModels.map((m) => m.id).join('|'),
  ],
  () => {
    if (form.value.embeddingModelId) return;
    const defaultId =
      props.defaultEmbeddingModelId ??
      props.embeddingModels.find((m) => m.isDefault)?.id ??
      null;
    if (!defaultId) return;
    if (!props.embeddingModels.some((m) => m.id === defaultId)) return;
    seeding = true;
    form.value.embeddingModelId = defaultId;
    // Release the guard on the next tick so any legit user edit right after
    // still flips dirty.
    void Promise.resolve().then(() => {
      seeding = false;
    });
  },
  { immediate: true },
);

async function cancel() {
  form.value = { ...props.dataset };
  rule.value = loadRule(props.dataset);
  policy.value = loadPolicy(props.dataset);
  // Let the form watcher finish before clearing the unsaved-change state.
  await nextTick();
  dirty.value = false;
}

function save() {
  if (invalid.value) return;
  const processRule = buildProcessRule(rule.value);
  const { chunkTokens, overlapTokens, parentMode, parentChunkTokens, removeExtraWhitespace, removeUrlsEmails } = processRule;
  const chunkMode = (Object.keys(templates) as Array<keyof typeof templates>).find(key => templates[key] === processRule.template);
  emit('save', {
    ...form.value, processRule, chunkMode, chunkTokens, overlapTokens,
    parentMode, parentChunkTokens, removeExtraWhitespace, removeUrlsEmails,
    ...(!props.retrievalManagedExternally ? {
      retrievalConfig: retrievalConfigFromPolicy(policy.value, form.value.retrievalConfig),
      retrievalMethod: 'VECTOR' as const, rerankEnabled: policy.value.rerank.enabled,
      rerankModelId: policy.value.rerank.model,
    } : {}),
  });
  dirty.value = false;
}
</script>

<template>
  <div class="kh-settings">
    <div class="kh-settings-scroll">
    <div class="kh-settings-head">
      <div class="kh-settings-title">知识库设置</div>
      <div class="kh-settings-sub">
        在这里，您可以修改此知识库的属性和检索设置
      </div>
    </div>

    <div class="kh-settings-body">
      <!-- 名称和图标 -->
      <div class="kh-settings-row">
        <label class="kh-settings-label">名称和图标</label>
        <div class="kh-settings-name-row">
          <Popover><PopoverTrigger as-child><AsShadcnButton variant="ghost" class="kh-settings-icon-btn" aria-label="选择知识库图标" :style="{ background: form.iconBg ?? '#FFEAD5' }">
            {{ form.icon ?? '📙' }}
          </AsShadcnButton></PopoverTrigger>
<PopoverContent class="w-64 p-3" align="start">
  <div class="mb-2 text-xs text-muted-foreground">选择图标</div>
  <div class="grid grid-cols-5 gap-1">
    <AsShadcnButton v-for="emoji in ['📙','📚','🧭','📗','📄','💡','🧠','🔬','💼','🗂️']" :key="emoji" variant="ghost" size="icon" :aria-label="`图标 ${emoji}`" :aria-pressed="form.icon === emoji" @click="form.icon = emoji">{{ emoji }}</AsShadcnButton>
  </div>
  <div class="my-2 text-xs text-muted-foreground">背景颜色</div>
  <div class="flex gap-2">
    <AsShadcnButton v-for="color in ['#FFEAD5','#DBEAFE','#DCFCE7','#F3E8FF','#FCE7F3']" :key="color" variant="outline" size="icon-sm" :style="{background:color}" :aria-label="`图标背景 ${color}`" :aria-pressed="form.iconBg === color" @click="form.iconBg = color" />
  </div>
</PopoverContent></Popover>
          <AsShadcnInput v-model="form.name" class="kh-input" />
        </div>
      </div>

      <!-- 描述 -->
      <div class="kh-settings-row">
        <label class="kh-settings-label">描述</label>
        <AsShadcnTextarea
          v-model="form.description"
          class="kh-input kh-textarea"
          rows="3"
          placeholder="useful for when you want to answer queries about the …"
        />
      </div>

      <!-- 可见权限 -->
      <div class="kh-settings-row">
        <label class="kh-settings-label">可见权限</label>
        <AsShadcnSelect v-model="form.permission" class="kh-input">
          <option value="ONLY_ME">🔒 只有我</option>
          <option value="ORG_MEMBERS">👥 团队成员</option>
        </AsShadcnSelect>
      </div>

      <div class="kh-settings-row">
        <div class="kh-settings-label">
          默认分段与解析
          <div class="kh-settings-sub-label">保存后用于后续导入，已入库的文档保持不变。</div>
        </div>
        <ProcessRuleEditor v-model="rule" />
      </div>

      <!-- 当前后端使用向量索引。 -->
      <div class="kh-settings-row">
        <label class="kh-settings-label">
          索引模式
          <div v-if="chunkModeLocked" class="kh-settings-sub-label">
            已存在文档，无法切换索引模式。
          </div>
        </label>
        <div
          class="kh-settings-cards"
          :class="{ 'kh-settings-cards-locked': chunkModeLocked }"
        >
          <AsShadcnCard
            class="kh-mode-card"
            :class="{
              'kh-mode-card-active': form.indexingTechnique === 'HIGH_QUALITY',
              'kh-mode-card-disabled':
                chunkModeLocked && form.indexingTechnique !== 'HIGH_QUALITY',
            }"
            @click="!chunkModeLocked && (form.indexingTechnique = 'HIGH_QUALITY')"
          >
            <div class="kh-mode-card-head">
              <span class="kh-mode-card-icon" style="color: var(--kh-color-warning)">⭐</span>
              <span class="kh-mode-card-title">高质量</span>
              <span v-if="!chunkModeLocked" class="kh-mode-badge">推荐</span>
              <span
                v-if="chunkModeLocked && form.indexingTechnique === 'HIGH_QUALITY'"
                class="kh-mode-card-lock"
              >
                🔒 已锁定
              </span>
            </div>
            <div class="kh-mode-card-desc">
              调用嵌入模型处理文档以实现更精确的检索，可以帮助 LLM 生成高质量的答案。
            </div>
          </AsShadcnCard>

        </div>
      </div>

      <!-- Embedding 模型 — grouped-by-provider dropdown (shared with 系统默认
           模型). Auto-fills from the tenant default when the dataset has no
           embedding model set yet (see `defaultEmbeddingModelId` prop). -->
      <div class="kh-settings-row">
        <label class="kh-settings-label">Embedding 模型</label>
        <GroupedModelSelect
          :model-value="form.embeddingModelId ?? null"
          :options="embedOptions"
          placeholder="选择一个 Embedding 模型"
          empty-text="暂无可用的嵌入模型"
          empty-hint="请先在「模型供应商」里配置并启用"
          @update:model-value="onPickEmbedding"
        />
      </div>

      <!-- 摘要自动生成 -->
      <div class="kh-settings-row">
        <label class="kh-settings-label">
          摘要自动生成
          <div class="kh-settings-sub-label">
            启用后，将会自动为新添加的文档生成摘要。已有的文档也可以手动使用。
          </div>
        </label>
        <label class="kh-settings-summary-toggle">
          <AsShadcnBoolean appearance="switch" type="checkbox" v-model="form.autoSummary" aria-label="摘要自动生成" />
          <span class="kh-switch-lbl">{{ form.autoSummary ? '已启用' : '已禁用' }}</span>
        </label>
      </div>

      <div v-if="!retrievalManagedExternally" class="kh-settings-row">
        <div class="kh-settings-label">检索策略</div>
        <RagPolicyEditor v-model="policy" :capabilities="capabilities" :rerank-models="rerankModels" />
      </div>
      <div v-else class="kh-settings-row">
        <label class="kh-settings-label">检索策略<div class="kh-settings-sub-label">在此设置检索策略，检索测试与结果查看请前往 RAG 运行。</div></label>
        <div class="kh-settings-policy-actions">
          <slot name="retrieval-policy" />
          <AsShadcnButton variant="ghost" class="kh-btn kh-btn-secondary" @click="emit('open-rag')">打开 RAG 运行</AsShadcnButton>
        </div>
      </div>
    </div>

    </div>

    <div class="kh-settings-actions">
      <span v-if="invalid" role="alert">{{ invalid }}</span>
      <AsShadcnButton variant="ghost" class="kh-btn kh-btn-secondary" :disabled="!dirty" @click="cancel">
        取消
      </AsShadcnButton>
      <AsShadcnButton variant="ghost"
        class="kh-btn kh-btn-primary"
        :disabled="!!invalid"
        @click="save"
      >
        保存
      </AsShadcnButton>
    </div>
  </div>
</template>

<style scoped>
.kh-settings {
  container: dataset-settings / inline-size;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  overflow: hidden;
}
.kh-settings-scroll {
  flex: 1;
  min-height: 0;
  padding: 24px 32px;
  overflow-y: auto;
}
.kh-settings-head {
  margin-bottom: 22px;
}
.kh-settings-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--kh-color-text-primary);
}
.kh-settings-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kh-color-text-muted);
}

.kh-settings-body {
  max-width: 720px;
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.kh-settings-policy-actions { display: flex; align-items: flex-start; flex-wrap: wrap; gap: 10px; }

.kh-settings-row {
  display: grid;
  grid-template-columns: 140px minmax(0, 1fr);
  gap: 20px;
  align-items: flex-start;
}
.kh-settings-label {
  padding-top: 6px;
  font-size: 13px;
  font-weight: 500;
  color: var(--kh-color-text-secondary);
}
.kh-settings-sub-label {
  margin-top: 2px;
  font-size: 10px;
  color: var(--kh-color-text-muted);
  font-weight: 400;
  line-height: 1.4;
}

.kh-input {
  width: 100%;
  padding: 8px 12px;
  font-size: 13px;
  border: 1px solid var(--kh-color-border-hover);
  border-radius: 8px;
  background: var(--kh-color-surface);
  color: var(--kh-color-text-primary);
  outline: none;
  font-family: inherit;
}
.kh-input:focus {
  border-color: var(--kh-color-primary);
  box-shadow: 0 0 0 3px var(--kh-color-primary-outline);
}
.kh-textarea {
  resize: vertical;
  min-height: 60px;
}

.kh-settings-name-row {
  display: flex;
  gap: 10px;
  align-items: center;
}
.kh-settings-icon-btn {
  width: 44px;
  height: 44px;
  padding: 0;
  border: 1px solid var(--kh-color-border);
  border-radius: 10px;
  font-size: 22px;
  cursor: pointer;
  flex-shrink: 0;
}

/* Mode cards and their controls share the right-hand content column. */
.kh-settings-chunk-content {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.kh-settings-summary-toggle {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 36px;
}
/* Per-chunk-mode parameter panels shown below the mode card row. */
.kh-settings-inline-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 180px), 1fr));
  gap: 12px;
}
.kh-settings-inline-checks {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.kh-input-suffix {
  display: flex;
  align-items: center;
  min-width: 0;
  border: 1px solid var(--input);
  border-radius: 8px;
  background: var(--background);
}
.kh-input-suffix:focus-within {
  border-color: var(--ring);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--ring) 25%, transparent);
}
.kh-input-suffix .kh-input {
  min-width: 0;
  padding-right: 12px;
  width: 100%;
  border: 0;
  background: transparent;
  box-shadow: none;
}
.kh-input-suffix .kh-suffix {
  flex-shrink: 0;
  padding-right: 12px;
  font-size: 11px;
  color: var(--kh-color-text-muted);
  pointer-events: none;
}
.kh-field {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.kh-field label {
  font-size: 12px;
  color: var(--kh-color-text-tertiary);
}
.kh-check {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--kh-color-text-secondary);
  cursor: pointer;
}
.kh-check :deep(.as-boolean-field) {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  min-height: 20px;
}
.kh-check > span {
  min-width: 0;
  line-height: 20px;
}

/* Mode cards */
.kh-settings-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.kh-mode-card {
  padding: 12px 14px;
  border: 1px solid var(--kh-color-border);
  border-radius: 10px;
  background: var(--kh-color-surface);
  cursor: pointer;
  transition:
    border-color 0.15s,
    background 0.15s;
}
.kh-mode-card:hover {
  border-color: var(--kh-color-border-hover);
}
.kh-mode-card-active {
  border-color: transparent;
  outline: 1.5px solid var(--kh-color-primary);
  background: var(--kh-color-primary-soft);
}
.kh-mode-card-disabled {
  cursor: not-allowed;
  opacity: 0.55;
}
.kh-mode-card-disabled:hover {
  border-color: var(--kh-color-border);
}
.kh-settings-cards-locked .kh-mode-card-active {
  outline-color: var(--kh-color-text-muted);
  background: var(--kh-color-surface-sunken);
}
.kh-mode-card-lock {
  margin-left: auto;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--kh-color-surface-hover);
  color: var(--kh-color-text-tertiary);
  font-size: 10px;
  font-weight: 500;
}
.kh-mode-card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--kh-color-text-primary);
}
.kh-mode-card-icon {
  font-size: 16px;
}
.kh-mode-card-title {
  color: var(--kh-color-text-primary);
}
.kh-mode-badge {
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--kh-color-warning);
  color: #fff;
  font-size: 10px;
}
.kh-mode-card-desc {
  margin-top: 4px;
  font-size: 11px;
  color: var(--kh-color-text-tertiary);
  line-height: 1.5;
}

/* Keyword slider row */
.kh-keyword-row {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.kh-keyword-lbl {
  font-size: 11px;
  color: var(--kh-color-text-tertiary);
  width: 80px;
}
.kh-keyword-slider {
  flex: 1;
  accent-color: var(--kh-color-primary);
}
.kh-keyword-val {
  min-width: 32px;
  padding: 2px 8px;
  border: 1px solid var(--kh-color-border);
  border-radius: 6px;
  background: var(--kh-color-surface);
  font-size: 12px;
  color: var(--kh-color-text-secondary);
  text-align: center;
}

/* Switch */
.kh-switch {
  position: relative;
  display: inline-block;
  width: 32px;
  height: 18px;
  cursor: pointer;
}
.kh-switch input {
  display: none;
}
.kh-switch-lbl {
  font-size: 12px;
  color: var(--kh-color-text-tertiary);
}
.kh-switch-row {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--kh-color-text-secondary);
  cursor: pointer;
  margin-top: 8px;
}
.kh-switch-row input {
  accent-color: var(--kh-color-primary);
}

/* Retrieve card */
.kh-retrieve-select-card {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--kh-color-primary-soft);
  border: 1.5px solid var(--kh-color-primary);
}
.kh-retrieve-card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--kh-color-text-primary);
}
.kh-retrieve-icon {
  padding: 3px 8px;
  border-radius: 4px;
  background: var(--kh-color-primary-strong);
  color: var(--kh-color-primary-contrast);
  font-size: 11px;
}
.kh-retrieve-desc {
  margin-top: 6px;
  font-size: 11px;
  color: var(--kh-color-text-tertiary);
  line-height: 1.5;
}

/* Keep actions outside the scroll area so they are always visible. */
.kh-settings-actions {
  flex-shrink: 0;
  padding: 12px 32px calc(12px + env(safe-area-inset-bottom, 0px));
  background: var(--kh-color-surface);
  border-top: 1px solid var(--kh-color-border);
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 10px;
}
.kh-btn {
  padding: 6px 20px;
  border: none;
  border-radius: 6px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.kh-btn-primary {
  background: var(--kh-color-primary);
  color: var(--kh-color-primary-contrast);
}
.kh-btn-primary:disabled {
  background: var(--muted);
  color: var(--muted-foreground);
  cursor: not-allowed;
}
.kh-btn-secondary {
  background: var(--kh-color-surface-hover);
  color: var(--kh-color-text-secondary);
}
.kh-btn-secondary:hover {
  background: var(--kh-color-surface-sunken);
}

@container dataset-settings (max-width: 560px) {
  .kh-settings-scroll { padding: 20px 16px; }
  .kh-settings-actions { padding-inline: 16px; }
  .kh-settings-row {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }
  .kh-settings-label { padding-top: 0; }
}
</style>
