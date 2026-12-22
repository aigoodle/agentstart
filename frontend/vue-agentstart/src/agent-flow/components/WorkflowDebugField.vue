<script setup lang="ts">
import type { ChatDebugVariable } from './chat-iframe-types';
import { Input } from '../../ui/shadcn/input';
import { Textarea } from '../../ui/shadcn/textarea';
import { ShadcnSelect } from '../../ui/components/ShadcnSelect';
import { ShadcnBoolean } from '../../ui/components/ShadcnBoolean';
const props = defineProps<{ item: ChatDebugVariable; modelValue?: unknown; path: string; disabled?: boolean }>();
const emit = defineEmits<{ 'update:modelValue': [value: unknown] }>();
function objectValue(): Record<string, unknown> {
  if (props.modelValue && typeof props.modelValue === 'object' && !Array.isArray(props.modelValue)) return props.modelValue as Record<string, unknown>;
  if (typeof props.modelValue === 'string') {
    try {
      const parsed = JSON.parse(props.modelValue);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) return parsed;
    } catch { /* Keep invalid JSON available for validation on execution. */ }
  }
  return {};
}
function updateChild(name: string, value: unknown) { emit('update:modelValue', { ...objectValue(), [name]: value }); }
function update(raw: string) {
  emit('update:modelValue', ['number', 'integer'].includes(props.item.type || '') && raw !== '' ? Number(raw) : raw);
}
function pretty(value: unknown) { return typeof value === 'string' ? value : value === undefined ? '' : JSON.stringify(value, null, 2); }
</script>

<template>
  <fieldset v-if="item.type === 'object' && item.children?.length" class="wdf-group">
    <legend>{{ item.label || item.name }}</legend>
    <p v-if="item.description">{{ item.description }}</p>
    <WorkflowDebugField v-for="child in item.children" :key="child.name" :item="child"
      :model-value="objectValue()[child.name]" :path="`${path}.${child.name}`" :disabled="disabled"
      @update:model-value="updateChild(child.name, $event)" />
  </fieldset>
  <label v-else class="wdf-field">
    <span>{{ item.label || item.name }} <b v-if="item.required">*</b><code>{{ path }}</code></span>
    <ShadcnSelect v-if="item.options?.length" :value="modelValue ?? ''" :disabled="disabled" :aria-label="path"
      @update:model-value="emit('update:modelValue', $event)">
      <option value="">请选择</option>
      <option v-for="option in item.options" :key="option.value" :value="option.value">{{ option.label }}</option>
    </ShadcnSelect>
    <ShadcnBoolean v-else-if="item.type === 'boolean'" :checked="modelValue === true" :disabled="disabled" :aria-label="path"
      :appearance="item.ui?.control === 'switch' ? 'switch' : 'checkbox'"
      @change="emit('update:modelValue', ($event.target as HTMLInputElement).checked)" />
    <Textarea v-else-if="['object', 'array'].includes(item.type || '') || path === 'message.content' || path === 'query'"
      :value="pretty(modelValue)" :rows="3" :disabled="disabled" :aria-label="path"
      :placeholder="item.type === 'object' ? '{}' : item.type === 'array' ? '[]' : '请输入本次调试的内容'"
      @input="update(($event.target as HTMLTextAreaElement).value)" />
    <Input v-else :value="(modelValue ?? '') as any" :type="['number', 'integer'].includes(item.type || '') ? 'number' : 'text'"
      :min="item.min" :max="item.max" :maxlength="item.maxLength"
      :disabled="disabled" :aria-label="path" :placeholder="`请输入${item.label || item.name}`"
      @input="update(($event.target as HTMLInputElement).value)" />
    <small v-if="item.description">{{ item.description }}</small>
  </label>
</template>

<style scoped>
.wdf-group{min-width:0;margin:0;padding:10px;border:1px solid var(--border);border-radius:8px;display:grid;gap:12px}.wdf-group legend{font-size:13px;font-weight:600;padding:0 4px}.wdf-group p,.wdf-field small{margin:0;color:var(--muted-foreground);font-size:11px}.wdf-field{display:grid;gap:5px;font-size:12px}.wdf-field>span{display:flex;flex-wrap:wrap;gap:6px;align-items:center}.wdf-field code{font-size:10px;color:var(--muted-foreground);margin-left:auto}.wdf-field b{color:var(--destructive)}
</style>
