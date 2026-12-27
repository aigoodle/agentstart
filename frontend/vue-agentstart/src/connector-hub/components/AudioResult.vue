<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { AgentStartClient } from '../../client';

const props = defineProps<{ client: AgentStartClient; data: unknown }>();
const file = computed(() => {
  const result = props.data as { files?: { artifactId: string; kind: string }[] } | null;
  return result?.files?.[0];
});
const preview = ref('');
const download = ref('');
const error = ref('');

// 仅展示时获取短期访问地址，不把访问票据写入节点配置或调试日志。
watch(
  file,
  async (entry, _, cleanup) => {
    let stale = false;
    cleanup(() => {
      stale = true;
    });
    preview.value = download.value = error.value = '';
    if (!entry?.artifactId) return;
    try {
      const href = await props.client.connectors.artifactUrl(entry.artifactId, true);
      if (stale) return;
      download.value = href;
      if (entry.kind === 'audio') {
        const url = await props.client.connectors.artifactUrl(entry.artifactId, false);
        if (!stale) preview.value = url;
      }
    } catch (cause) {
      if (!stale) error.value = cause instanceof Error ? cause.message : '读取文件地址失败';
    }
  },
  { immediate: true },
);
</script>

<template>
  <div v-if="file" class="audio-output">
    <audio v-if="preview" controls preload="none" :src="preview" aria-label="试听合成语音" />
    <a v-if="download" :href="download" download target="_blank" rel="noopener noreferrer">
      {{ file.kind === 'audio' ? '下载音频' : '下载转写文件' }}
    </a>
    <small v-if="error" role="alert">{{ error }}</small>
  </div>
</template>

<style scoped>
.audio-output {
  display: grid;
  gap: 8px;
}
.audio-output audio {
  width: 100%;
}
.audio-output a {
  justify-self: start;
  text-decoration: underline;
  text-underline-offset: 3px;
}
</style>
