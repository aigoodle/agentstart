<script setup lang="ts">
import Icon from '../Icon.vue';
import NodeHandle from '../NodeHandle.vue';
defineProps<{ id: string; data: any }>();
const emit = defineEmits(['connection-plus-click']);
</script>
<template>
  <div class="wf-node legacy-iteration-node">
    <div class="wf-node-header"><div class="wf-node-icon"><Icon name="loop" /></div>
      <div class="wf-node-info"><div class="wf-node-title">{{ data.label || '迭代' }}</div><div class="wf-node-subtitle">旧版迭代 · 兼容已有流程</div></div></div>
    <div class="wf-node-description">新流程请使用 If/Else 的「遍历数组」。</div>
    <NodeHandle :id="id" type="target" position="Left" />
    <NodeHandle :id="id" type="source" position="Right" @connection-plus-click="(...args) => emit('connection-plus-click', ...args)" />
  </div>
</template>
<style scoped>.legacy-iteration-node { --wf-accent: #f472b6; }</style>
