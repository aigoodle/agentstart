<script setup lang="ts">
import { ref } from 'vue';
import Icon from '../Icon.vue';
import NodeHandle from '../NodeHandle.vue';

defineProps<{ id: string; data: Record<string, any> }>();
const emit = defineEmits(['duplicate', 'delete', 'connection-plus-click']);
const hover = ref(false);
</script>

<template>
  <div class="wf-node tool-node" @mouseenter="hover = true" @mouseleave="hover = false">
    <div class="wf-node-header">
      <div class="wf-node-icon"><Icon name="tools" /></div>
      <div class="wf-node-info">
        <div class="wf-node-title" :title="data.label">{{ data.label || '工具调用' }}</div>
        <div class="wf-node-subtitle">工具调用</div>
      </div>
    </div>
    <div class="wf-node-content">
      <b>{{ data.tool || '请选择工具' }}</b>
      <small>{{ Object.keys(data.args ?? {}).length }} 个参数 · 输出 {{ data.outputKey ?? 'result' }}</small>
    </div>
    <NodeHandle :id="id" type="target" position="Left" class-name="flow-node-handle-left"
      :style="{ background: 'var(--wf-accent)', border: '2px solid var(--wf-node-bg)' }" />
    <NodeHandle :id="id" type="source" position="Right" :is-hovered="hover" class-name="flow-node-handle-right"
      :style="{ background: 'var(--wf-accent)', border: '2px solid var(--wf-node-bg)' }"
      @connection-plus-click="(event, node, handle) => emit('connection-plus-click', event, node, handle)" />
  </div>
</template>

<style scoped>
.tool-node { --wf-accent: #0f766e; --wf-accent-hover: #115e59; }
.wf-node-content { display: grid; gap: 6px; min-width: 0; overflow-wrap: anywhere; }
.wf-node-content b { font-size: 13px; }
.wf-node-content small { color: var(--wf-node-text-secondary); font-size: 12px; }
</style>
