<script setup>
import { agentModes } from '../utils/agent';
import { ref } from 'vue';

import Icon from '../Icon.vue';
import NodeHandle from '../NodeHandle.vue';

defineProps({
  id: String,
  data: {
    type: Object,
    default: () => ({
      label: 'Agent',
      description: '智能体节点',
      config: {
        model: '',
        temperature: 0.7,
        max_tokens: 1000,
        prompt: '',
      },
    }),
  },
});

const emit = defineEmits(['duplicate', 'delete', 'connection-plus-click']);

const isRunning = ref(false);

const isHovered = ref(false);

const onMouseEnter = () => (isHovered.value = true);
const onMouseLeave = () => (isHovered.value = false);
const onConnectionPlusClick = (event, nodeId, handleId) => {
  emit('connection-plus-click', event, nodeId, handleId);
};

const truncateText = (text, maxLength) => {
  if (!text) return '';
  return text.length > maxLength
    ? `${text.slice(0, Math.max(0, maxLength))}...`
    : text;
};
</script>

<template>
  <div
    class="wf-node agent-node"
    @mouseenter="onMouseEnter"
    @mouseleave="onMouseLeave"
  >
    <div class="wf-node-header">
      <div class="wf-node-icon">
        <Icon name="agent" />
      </div>
      <div class="wf-node-info">
        <div class="wf-node-title">{{ data.label }}</div>
        <div class="wf-node-subtitle">
          <div>{{ agentModes.find(mode => mode.key === (data.agentSource || 'INLINE'))?.label }}</div>
          <div v-if="data.agentSource === 'AUTO'">{{ data.candidates?.length ?? 0 }} 个候选</div>
          <div v-else-if="data.agentSource === 'PUBLISHED'">{{ data.targetName || data.appId || '待选择' }}</div>
          <div v-else-if="data.agentSource === 'A2A'">{{ data.targetName || data.peerId || '待选择' }}</div>
          <div v-else-if="data.modelSelector">开始节点 · {{ data.modelSelector[1] }}</div>
          <div v-else>{{ data.model?.modelName || data.modelName || (data.runtimeType === 'AGENTSCOPE' ? 'AgentScope' : data.runtimeType) || 'AgentScope' }}</div>
        </div>
      </div>
      <div v-if="isRunning" class="wf-node-status">
        <div class="wf-node-status-indicator wf-is-running"></div>
      </div>
    </div>

    <div class="wf-node-content">
      <div class="wf-node-description">{{ data.description }}</div>
      <div v-if="data.config?.prompt" class="wf-node-config-preview">
        <div class="wf-node-config-label">提示词预览</div>
        <div class="wf-node-config-value">
          {{ truncateText(data.config.prompt, 50) }}
        </div>
      </div>
    </div>

    <NodeHandle
      :id="id"
      type="target"
      position="Left"
      class-name="flow-node-handle-left"
      :style="{ background: '#8b5cf6', border: '2px solid #ffffff' }"
    />

    <NodeHandle
      :id="id"
      type="source"
      position="Right"
      :is-hovered="isHovered"
      class-name="flow-node-handle-right"
      :style="{ background: '#8b5cf6', border: '2px solid #ffffff' }"
      @connection-plus-click="onConnectionPlusClick"
    />
  </div>
</template>

<style scoped>
.agent-node {
  --wf-accent: #8b5cf6;
  --wf-accent-hover: #7c3aed;
}
</style>
