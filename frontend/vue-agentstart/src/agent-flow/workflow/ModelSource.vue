<script setup lang="ts">
import { computed, getCurrentInstance } from 'vue';
import { useWorkflowStore } from '../stores/workflow';
import { ShadcnSelect } from '../../ui/components/ShadcnSelect';
import { modelFields, startOf, type ModelType } from './utils/invocation';

const props = defineProps<{ type: ModelType; connector?: boolean }>();
const form = defineModel<any>({ required: true });
const workflow = getCurrentInstance()?.appContext.config.globalProperties.$pinia ? useWorkflowStore() : null;
const start = computed(() => startOf(workflow?.graph));
const fields = computed(() => modelFields(start.value?.data, props.type));
const current = computed(() => form.value.modelSelector?.[1] ?? '');
const missing = computed(() => form.value.modelSelector &&
  (start.value?.id !== form.value.modelSelector[0] || !fields.value.some(v => v.name === current.value)));
function select(name: string) {
  if (!name) {
    delete form.value.modelSelector;
    return;
  }
  if (!fields.value.some(v => v.name === name)) return;
  const target = form.value;
  target.modelSelector = [start.value.id, name];
  // Keep a single source of model identity. A selected model must never inherit
  // a provider override or an API key from the previously fixed model.
  const completionParams = target.model?.completionParams;
  for (const key of ['model', 'modelId', 'modelName', 'modelProvider', 'providerName', 'apiKeySelector']) delete target[key];
  if (!props.connector) delete target.provider;
  if (props.type === 'LLM' && completionParams && Object.keys(completionParams).length) target.model = { completionParams };
  if (props.connector && target.inputs) delete target.inputs.model;
  if (props.connector && ['model', 'parameters'].includes(target.inputField)) {
    delete target.inputField;
    delete target.inputText;
  }
  const parameters = props.connector ? target.inputs?.parameters : target.parameters;
  if (props.type === 'VIDEO' && parameters) delete parameters.videoModelId;
}
</script>

<template>
  <div class="model-source">
    <ShadcnSelect aria-label="模型来源" :model-value="current" @update:model-value="select">
      <option value="">固定模型</option>
      <option v-if="missing" disabled :value="current">引用已失效 · {{ current }}</option>
      <option v-for="v in fields" :key="v.name" :value="v.name">引用开始节点 · {{ v.label || v.name }} ({{ v.name }})</option>
    </ShadcnSelect>
    <small v-if="missing" role="alert">请重新选择同类别的模型变量。</small>
    <small v-else-if="!fields.length">在「调用参数」中开放 {{ type }} 模型后，即可引用用户的选择。</small>
    <slot v-if="!form.modelSelector" />
  </div>
</template>

<style scoped>
.model-source { display: grid; gap: 7px; min-width: 0; grid-template-columns: minmax(0, 1fr); }
.model-source small { font-size: 12px; color: var(--muted-foreground); }
.model-source [role=alert] { color: var(--destructive); }
</style>
