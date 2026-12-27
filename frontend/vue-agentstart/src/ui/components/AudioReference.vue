<script setup lang="ts">
import { Upload } from '@lucide/vue';
import { computed, ref } from 'vue';
import { createAgentStartClient } from '../../client';
import { useAgentStartClient } from '../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../config';
import VarInsertField from '../../agent-flow/workflow/VarInsertField.vue';
import { Button } from '../shadcn/button';
import { Input } from '../shadcn/input';

const props = defineProps<{ modelValue?: unknown; nodeId?: string }>();
const emit = defineEmits<{ 'update:modelValue': [value: string] }>();
const config = useAgentStartConfig();
const client =
  useAgentStartClient() ??
  createAgentStartClient({
    baseUrl: config.apiBase ?? '/api',
    headers: () => mergeAgentStartHeaders(config.headers),
  });
const input = ref<HTMLInputElement>();
const busy = ref(false);
const error = ref('');
const saved = ref<{ id: string; name: string }>();
const reference = computed(() => {
  const current = Array.isArray(props.modelValue) ? props.modelValue[0] : props.modelValue;
  return typeof current === 'object' && current
    ? String(current.artifactId ?? '')
    : String(current ?? '');
});

function change(value: string) {
  error.value = '';
  emit('update:modelValue', value);
}

async function upload(event: Event) {
  const picker = event.target as HTMLInputElement;
  const file = picker.files?.[0];
  picker.value = '';
  if (!file || busy.value) return;
  if (!file.size || file.size > 20 * 1024 * 1024) {
    error.value = '请选择非空且不超过 20 MiB 的音频文件';
    return;
  }
  const previous = reference.value;
  busy.value = true;
  error.value = '';
  try {
    const { artifactId } = await client.connectors.uploadAudio(file);
    // 上传过程中切换了输入来源，保留用户最新的变量选择。
    if (previous !== reference.value) return;
    saved.value = { id: artifactId, name: file.name };
    change(artifactId);
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '音频上传失败，请重试';
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="audio-reference">
    <VarInsertField
      v-if="nodeId"
      :node-id="nodeId"
      :model-value="reference"
      placeholder="填写成果 ID 或选择上游 files"
      @update:model-value="change"
    />
    <Input
      v-else
      :value="reference"
      placeholder="填写音频成果 ID"
      @input="change(($event.target as HTMLInputElement).value)"
    />
    <div class="audio-actions">
      <input ref="input" hidden type="file" accept=".wav,.mp3,.flac,.m4a,.webm" @change="upload" />
      <Button type="button" variant="outline" size="sm" :disabled="busy" @click="input?.click()">
        <Upload :size="14" />{{ busy ? '上传中…' : '上传音频' }}
      </Button>
      <span v-if="saved && saved.id === reference" role="status" :title="saved.name">{{
        saved.name
      }}</span>
    </div>
    <small v-if="error" role="alert">{{ error }}</small>
  </div>
</template>

<style scoped>
.audio-reference {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 8px;
}
.audio-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.audio-actions span {
  font-size: 12px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.audio-reference small {
  color: var(--color-destructive, #b42318);
}
</style>
