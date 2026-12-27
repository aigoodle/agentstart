<script setup>
import { computed, ref } from 'vue';

import Icon from '../Icon.vue';
import NodeHandle from '../NodeHandle.vue';

const props = defineProps({
  id: String,
  data: {
    type: Object,
    default: () => ({
      label: 'LLM',
      description: '大语言模型节点',
      config: {
        model: 'gpt-3.5-turbo',
        temperature: 0.7,
        max_tokens: 1000,
        prompt: '',
      },
    }),
  },
});

const emit = defineEmits(['duplicate', 'delete', 'connection-plus-click']);

// Prefer the model picker's values, preserving explicit zero and false. Older
// drafts stored the same options under config or directly on the node.
const metrics = computed(() => {
  const data = props.data;
  const sources = [data.model?.completionParams, data.config, data];
  const option = (...names) => {
    for (const source of sources) {
      for (const name of names) {
        if (source?.[name] != null) return source[name];
      }
    }
  };
  // Same precedence and aliases as ChatSettingValues.thinkingMode().
  const mode = String(option('thinkingMode', 'enable_thinking', 'thinking_mode')).trim().toLowerCase();
  return {
    temperature: option('temperature') ?? '默认',
    tokens: option('maxTokens', 'max_tokens') ?? '默认',
    thinking: ['true', 'on', 'enable', 'enabled'].includes(mode) ? '开'
      : ['false', 'off', 'disable', 'disabled'].includes(mode) ? '关' : undefined,
  };
});

const isRunning = ref(false);
const showMetrics = ref(true);
const isHovered = ref(false);

const onMouseEnter = () => {
  isHovered.value = true;
};

const onMouseLeave = () => {
  isHovered.value = false;
};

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
    class="wf-node llm-node"
    @mouseenter="onMouseEnter"
    @mouseleave="onMouseLeave"
  >
    <div class="wf-node-header">
      <div class="wf-node-icon">
        <Icon name="llm" />
      </div>
      <div class="wf-node-info">
        <div class="wf-node-title">{{ data.label }}</div>
        <div class="wf-node-subtitle">
          <div v-if="data.modelSelector">开始节点 · {{ data.modelSelector[1] }}</div>
          <template v-else>
            <div>{{ data.model?.provider }}</div>
            <div>{{ data.model?.modelName || '默认模型' }}</div>
          </template>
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

    <div v-if="showMetrics" class="wf-node-metrics">
      <div class="wf-node-metric">
        <span class="wf-node-metric-label">温度</span>
        <span class="wf-node-metric-value">{{ metrics.temperature }}</span>
      </div>
      <div class="wf-node-metric">
        <span class="wf-node-metric-label">最大令牌</span>
        <span class="wf-node-metric-value">{{ metrics.tokens }}</span>
      </div>
      <div v-if="metrics.thinking" class="wf-node-metric">
        <span class="wf-node-metric-label">思考模式</span>
        <span class="wf-node-metric-value">{{ metrics.thinking }}</span>
      </div>
    </div>

    <NodeHandle
      :id="id"
      type="target"
      position="Left"
      class-name="flow-node-handle-left"
      :style="{ background: '#6366f1', border: '2px solid #ffffff' }"
    />

    <NodeHandle
      :id="id"
      type="source"
      position="Right"
      :is-hovered="isHovered"
      class-name="flow-node-handle-right"
      :style="{ background: '#6366f1', border: '2px solid #ffffff' }"
      @connection-plus-click="onConnectionPlusClick"
    />
  </div>
</template>

<style scoped>
.llm-node {
  --wf-accent: #6366f1;
  --wf-accent-hover: #4f46e5;
}
</style>
