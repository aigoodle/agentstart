<script setup>
import { ref } from 'vue';
import Icon from '../Icon.vue';
import NodeHandle from '../NodeHandle.vue';

defineProps({
  id: String,
  data: { type: Object, default: () => ({ label: '连接器' }) },
});
const emit = defineEmits(['duplicate', 'delete', 'connection-plus-click']);
const hover = ref(false);
</script>

<template>
  <div class="wf-node connector-node" @mouseenter="hover = true" @mouseleave="hover = false">
    <div class="wf-node-header">
      <div class="wf-node-icon"><Icon :name="data.workflowIcon || 'connector'" /></div>
      <div class="wf-node-info">
        <div class="wf-node-title" :title="data.label || '连接器'">{{ data.label || '连接器' }}</div>
        <div class="wf-node-subtitle">{{ data.workflowPlugin ? '插件节点' : data.provider || '未选择来源' }}</div>
      </div>
    </div>
    <div class="wf-node-content">
      <div class="wf-node-description">{{ data.connectorName || data.connectorId || '请选择连接器' }}</div>
      <div v-if="data.modelSelector" class="wf-node-description">开始节点 · {{ data.modelSelector[1] }}</div>
      <div class="connector-preview">
        <b class="connector-action">{{ data.actionName || data.actionId || '未选择 Action' }}</b>
        <small v-if="data.connectionName" class="connector-connection">{{ data.connectionName }}</small>
      </div>
    </div>
    <NodeHandle
      :id="id"
      type="target"
      position="Left"
      class-name="flow-node-handle-left"
      :style="{ background: 'var(--wf-accent)', border: '2px solid var(--wf-node-bg)' }"
    />
    <NodeHandle
      :id="id"
      type="source"
      position="Right"
      :is-hovered="hover"
      class-name="flow-node-handle-right"
      :style="{ background: 'var(--wf-accent)', border: '2px solid var(--wf-node-bg)' }"
      @connection-plus-click="(event, node, handle) => emit('connection-plus-click', event, node, handle)"
    />
  </div>
</template>

<style scoped>
.connector-node {
  --wf-accent: #ec4899;
  --wf-accent-hover: #db2777;
}

.wf-node-header {
  align-items: center;
}

.wf-node-subtitle,
.wf-node-description {
  overflow-wrap: anywhere;
  line-height: 1.5;
}

.wf-node-content {
  display: grid;
  gap: 8px;
  min-width: 0;
  margin-bottom: 0;
}

.connector-preview {
  display: grid;
  gap: 4px;
  min-width: 0;
  padding: 10px 12px;
  background: color-mix(in srgb, var(--wf-accent) 6%, var(--wf-node-surface));
  border: 1px solid color-mix(in srgb, var(--wf-accent) 20%, var(--wf-node-border));
  border-radius: 8px;
  overflow-wrap: anywhere;
}

.connector-action {
  color: var(--wf-node-text);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.5;
}

.connector-connection {
  color: var(--wf-node-text-secondary);
  font-size: 11px;
  line-height: 1.5;
}
</style>
