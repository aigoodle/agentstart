<script setup lang="ts">
import { computed } from 'vue';
import { useWorkflowStore } from '../stores/workflow';
import { ShadcnSelect } from '../../ui/components/ShadcnSelect';
import { Input } from '../../ui/shadcn/input';
import { configured, startOf, type InvocationField } from './utils/invocation';

const form = defineModel<any>({ required: true });
const workflow = useWorkflowStore();
const start = computed(() => startOf(workflow.graph));
const options = computed(() => {
  const data = start.value?.data;
  const parameters = form.value?.parameters;
  if (!configured(data) || (parameters != null && (typeof parameters !== 'object' || Array.isArray(parameters)))) return [];
  return (data.variables ?? []).filter((v: InvocationField) => v.type === 'number' && v.ui?.exposed)
    .map((v: InvocationField) => ({ label: '开始节点 · ' + (v.label || v.name), value: '{{#' + start.value.id + '.' + v.name + '#}}' }));
});
const duration = computed(() => form.value?.parameters?.duration);
const reference = computed(() => typeof duration.value === 'string' && duration.value.startsWith('{{#') ? duration.value : '');
function update(value: string | number) {
  const parameters = { ...form.value?.parameters };
  if (value === '') delete parameters.duration;
  else parameters.duration = value;
  form.value = { ...form.value, parameters };
}
</script>
<template>
  <div v-if="options.length || reference" class="duration">
    <span>视频时长（秒）</span>
    <ShadcnSelect aria-label="时长来源" :model-value="reference" @update:model-value="update">
      <option value="">固定值或模型默认值</option>
      <option v-if="reference && !options.some((o: any) => o.value === reference)" :value="reference">{{ reference }}</option>
      <option v-for="o in options" :key="o.value" :value="o.value">{{ o.label }}</option>
    </ShadcnSelect>
    <Input v-if="!reference" :model-value="duration" type="number" min="1" aria-label="固定时长" placeholder="留空使用默认值"
      @update:model-value="update($event === '' ? '' : Number($event))" />
  </div>
</template>
<style scoped>
.duration { display: grid; gap: 7px; font-size: 13px; }
</style>
