<script setup lang="ts">
import UiNotice from './InlineNotice.vue';
import AudioReference from './AudioReference.vue';
import { ShadcnSelect as AsShadcnSelect } from './ShadcnSelect';
import { ShadcnBoolean as AsShadcnBoolean } from './ShadcnBoolean';
import { Textarea as AsShadcnTextarea } from '../shadcn/textarea';
import { Input as AsShadcnInput } from '../shadcn/input';
import { Button as AsShadcnButton } from '../shadcn/button';

import { computed, ref, watch } from 'vue';

import type { JsonSchema } from '../../connector-hub/types';
import { parseJsonSchema } from '../../connector-hub/types';
import { parseSchemaUi, visibleSchemaFields } from '../../connector-hub/schema-ui';
import VarInsertField from '../../agent-flow/workflow/VarInsertField.vue';
import VarSelectField from '../../agent-flow/workflow/VarSelectField.vue';
import PromptEditor from '../../agent-flow/components/PromptEditor.vue';
import ModelPickerPopover from '../../model-provider-hub/components/ModelPickerPopover.vue';

const props = withDefaults(
  defineProps<{
    modelValue?: Record<string, unknown>;
    schema?: string | JsonSchema;
    secretFields?: string[];
    allowAdvanced?: boolean;
    /** Optional reference arguments: blank leaves synthesis to the Agent, not a schema default. */
    presetMode?: boolean;
    emptyText?: string;
    nodeId?: string;
    conversationImages?: boolean;
    uiSchema?: unknown;
    configuredSecretFields?: string[];
    layout?: 'vertical' | 'horizontal';
  }>(),
  { modelValue: () => ({}), secretFields: () => [], configuredSecretFields: () => [], allowAdvanced: true, emptyText: '该操作没有需要填写的参数' },
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: Record<string, unknown>): void;
}>();

const value = ref<Record<string, unknown>>({ ...props.modelValue });
const advanced = ref(false);
const jsonText = ref('{}');
const jsonError = ref('');

const parsed = computed(() => parseJsonSchema(props.schema));
const ui = computed(() => parseSchemaUi(props.uiSchema));
const fields = computed(() => visibleSchemaFields(parsed.value, ui.value, value.value));
const isOpen = computed(
  () => fields.value.length === 0 && parsed.value.additionalProperties !== false,
);

watch(
  () => props.modelValue,
  (v) => {
    value.value = { ...(v ?? {}) };
    jsonText.value = JSON.stringify(value.value, null, 2);
  },
  { deep: true, immediate: true },
);

function setField(name: string, schema: JsonSchema, raw: unknown) {
  let next = raw;
  if (schema.type === 'number' || schema.type === 'integer') {
    next = typeof raw === 'string' && raw.includes('{{#') ? raw : raw === '' ? undefined : Number(raw);
  }
  if (schema.type === 'boolean') next = props.presetMode ? raw === '' ? undefined : raw === true || raw === 'true' : Boolean(raw);
  if ((schema.type === 'object' || schema.type === 'array') && typeof raw === 'string') {
    try { next = JSON.parse(raw); } catch { next = raw; }
  }
  value.value = { ...value.value, [name]: next };
  if (props.presetMode && (next === undefined || next === '')) delete value.value[name];
  emit('update:modelValue', value.value);
  jsonText.value = JSON.stringify(value.value, null, 2);
}

function applyJson() {
  try {
    const next = JSON.parse(jsonText.value);
    if (!next || Array.isArray(next) || typeof next !== 'object') {
      throw new Error('必须是 JSON 对象');
    }
    value.value = next;
    emit('update:modelValue', next);
    jsonError.value = '';
    return true;
  } catch (e: any) {
    jsonError.value = e?.message ?? 'JSON 格式错误';
    return false;
  }
}

defineExpose({ validate: () => advanced.value || (isOpen.value && props.allowAdvanced) ? applyJson() : true });

function inputType(name: string, schema: JsonSchema) {
  if (props.secretFields.includes(name) || schema.format === 'password' || schema.writeOnly || ui.value.fields?.[name]?.widget === 'password') {
    return 'password';
  }
  if (schema.type === 'number' || schema.type === 'integer') return 'number';
  return 'text';
}

function placeholder(name: string, schema: JsonSchema) {
  if (props.configuredSecretFields.includes(name) && inputType(name, schema) === 'password') {
    return '已配置，留空表示不修改';
  }
  return props.presetMode ? '留空由 Agent 生成' : ui.value.fields?.[name]?.placeholder;
}
</script>

<template>
  <div :class="['jsf', { 'jsf-horizontal': layout === 'horizontal' }]">
    <div v-if="fields.length > 0 && !advanced" class="jsf-fields">
      <div v-for="[name, field] in fields" :key="name" class="jsf-field" role="group" :aria-label="field.title || name">
        <span class="jsf-label">
          {{ field.title || name }}
          <b v-if="parsed.required?.includes(name)">*</b>
        </span>

        <PromptEditor
          v-if="ui.fields?.[name]?.widget === 'prompt' && nodeId"
          :model-value="String(value[name] ?? '')"
          :node-id="nodeId"
          :title="field.title || name"
          :trigger-on-typing="false"
          :placeholder="presetMode ? '填写提示词草稿或风格要求，Agent 将结合当前任务生成最终提示词' : '输入提示词，点击上方 +变量引用上游参数'"
          @update:model-value="setField(name, field, $event)"
        />
        <AudioReference
          v-else-if="ui.fields?.[name]?.widget === 'audio-reference'"
          :model-value="value[name]" :node-id="nodeId"
          @update:model-value="setField(name, field, $event)"
        />
        <VarInsertField
          v-else-if="ui.fields?.[name]?.widget === 'file-reference' && nodeId && value[name] && !String(value[name]).startsWith('{{#')"
          :model-value="String(value[name] ?? '')"
          :node-id="nodeId"
          :placeholder="ui.fields?.[name]?.placeholder || '填写图片 URL，或选择上游图片/文件变量'"
          @update:model-value="setField(name, field, $event)"
        />
        <VarSelectField
          v-else-if="ui.fields?.[name]?.widget === 'file-reference' && nodeId"
          :model-value="String(value[name] ?? '')" :node-id="nodeId" :image-references="conversationImages && name === 'referenceImages'"
          placeholder="选择图片文件参数" @update:model-value="setField(name, field, $event)"
        />
        <div v-else-if="ui.fields?.[name]?.widget === 'model-selector'" class="jsf-model-field">
          <ModelPickerPopover
            :model-value="(value[name] ?? {}) as any"
            :model-type="ui.fields?.[name]?.modelType ?? 'LLM'"
            :model-types="ui.fields?.[name]?.modelTypes"
            :show-params="false"
            :match-trigger-width="true"
            :auto-load-default="false"
            :placeholder="presetMode ? '选择参考模型（可选）' : ui.fields?.[name]?.placeholder || '选择模型'"
            @update:model-value="setField(name, field, $event)"
          />
          <AsShadcnButton v-if="ui.fields?.[name]?.clearLabel" type="button" size="sm" variant="ghost"
            @click="setField(name, field, {})">{{ presetMode ? '清除模型预设' : ui.fields?.[name]?.clearLabel }}</AsShadcnButton>
        </div>
        <AsShadcnSelect
          v-else-if="field.enum"
          :value="presetMode ? value[name] ?? '' : value[name]"
          @change="
            setField(name, field, ($event.target as HTMLSelectElement).value)
          "
        >
          <option value="">请选择</option>
          <option v-for="item in field.enum" :key="String(item)" :value="item">
            {{ ui.fields?.[name]?.enumLabels?.[String(item)] ?? item }}
          </option>
        </AsShadcnSelect>
        <AsShadcnSelect v-else-if="field.type === 'boolean' && presetMode"
          :value="value[name] === true ? 'true' : value[name] === false ? 'false' : ''"
          @change="setField(name, field, ($event.target as HTMLSelectElement).value)">
          <option value="">由 Agent 填写</option><option value="true">是</option><option value="false">否</option>
        </AsShadcnSelect>
        <AsShadcnBoolean
          v-else-if="field.type === 'boolean'"
          type="checkbox"
          :checked="Boolean(value[name] ?? field.default)"
          @change="
            setField(name, field, ($event.target as HTMLInputElement).checked)
          "
        />
        <AsShadcnTextarea
          v-else-if="
            ui.fields?.[name]?.widget === 'textarea' || field.format === 'textarea' ||
            field.type === 'object' ||
            field.type === 'array'
          "
          :value="
            typeof value[name] === 'string'
              ? value[name]
              : presetMode && value[name] == null ? '' : JSON.stringify(value[name] ?? (field.type === 'array' ? [] : {}), null, 2)
          "
          :placeholder="presetMode ? '由 Agent 填写；也可填写 JSON 或变量引用' : undefined"
          @change="
            setField(name, field, ($event.target as HTMLTextAreaElement).value)
          "
        />
        <VarInsertField
          v-else-if="['string', 'number', 'integer'].includes(field.type || 'string') && nodeId && ui.fields?.[name]?.allowVariable !== false && inputType(name, field) !== 'password'"
          :model-value="String(value[name] ?? '')"
          :node-id="nodeId"
          :placeholder="presetMode ? '填写参考值，或选择上游变量' : ui.fields?.[name]?.placeholder || field.description || `输入${field.title || name}，或选择上游参数`"
          @update:model-value="setField(name, field, $event)"
        />
        <AsShadcnInput
          v-else
          :type="inputType(name, field)"
          :placeholder="placeholder(name, field)"
          :min="field.minimum"
          :max="field.maximum"
          :value="(value[name] ?? (presetMode ? undefined : field.default)) as any"
          @input="
            setField(name, field, ($event.target as HTMLInputElement).value)
          "
        />
        <small v-if="presetMode && ui.fields?.[name]?.widget === 'model-selector'">作为 Agent 选择模型时的参考，可结合当前任务调整。未生成该字段时使用预设；未预设时使用插件默认模型。</small>
        <small v-else-if="field.description">{{ field.description }}</small>
      </div>
    </div>
    <div v-else-if="advanced || (isOpen && allowAdvanced)" class="jsf-json-wrap">
      <AsShadcnTextarea
        v-model="jsonText"
        class="jsf-json"
        spellcheck="false"
        @blur="applyJson"
      />
      <UiNotice type="error" v-if="jsonError" class="jsf-error">{{ jsonError }}</UiNotice>
    </div>
    <div v-else class="jsf-empty">{{ emptyText }}</div>
    <AsShadcnButton variant="ghost"
      v-if="allowAdvanced && !isOpen"
      type="button"
      class="jsf-mode"
      @click="advanced = !advanced"
    >
      {{ advanced ? '返回表单模式' : 'JSON 高级模式' }}
    </AsShadcnButton>
  </div>
</template>

<style scoped>
.jsf {
  min-width: 0;
  max-width: 100%;
  grid-template-columns: minmax(0, 1fr);
  display: grid;
  gap: 12px;
}
.jsf-fields {
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
  display: grid;
  gap: 14px;
}
.jsf-field {
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
  overflow-wrap: anywhere;
  display: grid;
  gap: 6px;
  color: var(--foreground);
  font-size: 13px;
  font-weight: 500;
}
.jsf-horizontal .jsf-field {
  grid-template-columns: 120px minmax(0, 1fr);
  align-items: center;
  column-gap: 14px;
}
.jsf-horizontal .jsf-label { grid-column: 1; grid-row: 1; }
.jsf-horizontal .jsf-field > :not(.jsf-label) { grid-column: 2; min-width: 0; }
.jsf-horizontal .jsf-field small { margin-top: -2px; }
@media (max-width: 480px) {
  .jsf-horizontal .jsf-field { grid-template-columns: 94px minmax(0, 1fr); column-gap: 10px; }
}
.jsf-label b {
  color: var(--destructive);
  font-weight: 600;
}
.jsf-field small {
  color: var(--muted-foreground);
  font-size: 12px;
  font-weight: 400;
  line-height: 1.4;
}

.jsf-field textarea,
.jsf-json {
  min-height: 110px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  line-height: 1.6;
  resize: vertical;
}
.jsf-json {
  min-height: 220px;
}
.jsf-json-wrap {
  display: grid;
  gap: 6px;
}

/* 模式切换 / 错误提示 */
.jsf-mode {
  justify-self: start;
  border: 0;
  background: none;
  padding: 4px 0;
  font-size: 12px;
  color: var(--as-highlight);
  cursor: pointer;
  transition: color 0.15s ease;
}
.jsf-mode:hover {
  color: var(--as-highlight);
  text-decoration: underline;
}
.jsf-error {
  margin-top: 4px;
  font-size: 12px;
  color: var(--destructive);
}
.jsf-empty {
  padding: 12px;
  color: var(--muted-foreground);
  background: var(--muted);
  border: 1px dashed var(--border);
  border-radius: 6px;
  font-size: 12px;
  line-height: 1.5;
}
.jsf-field > * { min-width: 0; max-width: 100%; }
.jsf-model-field { display: grid; grid-template-columns: minmax(0, 1fr); gap: 4px; }
.jsf-model-field > button { justify-self: start; height: auto; white-space: normal; text-align: left; }
.jsf-field :deep(.as-popover), .jsf-field :deep(.ph-mp-trigger) { width: 100%; min-width: 0; max-width: 100%; box-sizing: border-box; }
.jsf-field :deep(.ph-mp-trigger-name), .jsf-field :deep(.ph-mp-trigger-sub) { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
