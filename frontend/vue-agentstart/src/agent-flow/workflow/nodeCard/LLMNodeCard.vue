<script setup lang="ts">
import { Button as AButton, Tag as ATag, Select as ASelect, Switch as ASwitch } from '../../../ui';

import { ref } from 'vue';
import { DownOutlined, KeyOutlined } from '@ant-design/icons-vue';
import { Button as AsShadcnButton } from '../../../ui/shadcn/button';

import MemoryWindow from '@/components/MemoryWindow.vue';
import PromptEditor from '@/components/PromptEditor.vue';
import PromptEditorTagPanel from '@/components/PromptEditorTagPanel.vue';
import WorkflowModelPicker from '@/workflow/WorkflowModelPicker.vue';
import ModelSource from '../ModelSource.vue';
import OutputItemCard from '@/workflow/OutputItemCard.vue';
import OutputStructureToggle from '@/workflow/OutputStructureToggle.vue';
import WfField from '@/workflow/WfField.vue';
import workflow_utils from '@/workflow/utils/workflow_utils';

defineProps({
  attrListGroup: {
    type: Array,
    default: () => [],
  },
  /** 当前节点 id —— 变量插入面板需要，由 NodeConfigCard 从 selectNode.id 传下来。 */
  nodeId: {
    type: String,
    default: '',
  },
});

const formState: any = defineModel();

const targetElement = ref<HTMLElement | null>(null);
const showAttr = ref<boolean>(false);
const attrTargetKey = ref<'apiKey' | null>(null);

const checkApiKey = (event: any) => {
  targetElement.value = event.currentTarget;
  attrTargetKey.value = 'apiKey';
  showAttr.value = true;
};

const closeAttrPanel = () => {
  showAttr.value = false;
  attrTargetKey.value = null;
};

const clearApiKey = () => {
  // 显式写入空值，确保节点数据合并及保存时覆盖已有配置。
  formState.value.apiKeySelector = null;
  closeAttrPanel();
};

const selectAttr = (variableSelector: any[]) => {
  if (attrTargetKey.value === 'apiKey') {
    if (!formState.value.apiKeySelector) {
      formState.value.apiKeySelector = { variableSelector: [] };
    }
    formState.value.apiKeySelector.variableSelector = variableSelector;
  }
  closeAttrPanel();
};

const stopSequenceTags = ref<string[]>(
  Array.isArray(formState.value?.stop) ? formState.value.stop : [],
);
const onStopChange = (val: string[]) => {
  formState.value.stop = val;
};

const RESPONSE_FORMATS = [
  { value: 'text', label: '文本 (text)' },
  { value: 'json_object', label: 'JSON 对象' },
  { value: 'json_schema', label: 'JSON Schema' },
];
</script>

<template>
  <PromptEditorTagPanel
    :show="showAttr"
    :target-element="targetElement"
    :node-id="nodeId"
    @close="closeAttrPanel"
    @select="selectAttr"
  />

  <div class="wf-config-section">
    <WfField title="模型" required>
      <ModelSource v-model="formState" type="LLM">
        <WorkflowModelPicker
          v-model="formState.model"
          model-type="LLM"
          placeholder="点击选择 LLM 模型"
        />
      </ModelSource>
    </WfField>

    <WfField v-if="!formState.modelSelector" title="API Key 变量" is-subtitle>
      <template #tooltip>
        按用户/租户维度切换密钥时使用；未设置时走后端默认凭据。
      </template>
      <template #operations>
        <a-button
          v-if="formState.apiKeySelector?.variableSelector?.length"
          type="text"
          size="small"
          aria-label="清空 API Key 变量"
          @click.stop="clearApiKey"
        >
          清空
        </a-button>
      </template>
      <AsShadcnButton variant="ghost" class="llm-varselect" :aria-expanded="showAttr" @click="checkApiKey">
        <KeyOutlined class="llm-varselect-icon" />
        <a-tag v-if="formState.apiKeySelector?.variableSelector?.length" class="llm-varselect-tag">
          {{ workflow_utils.getVariableLabel(formState.apiKeySelector.variableSelector) || '点击选择变量' }}
        </a-tag>
        <span v-else>点击选择变量</span>
        <DownOutlined class="llm-varselect-arrow" />
      </AsShadcnButton>
    </WfField>
  </div>

  <div class="llm-prompt-stack">
    <!-- SYSTEM 提示词 -->
    <PromptEditor
      class="wf-config-prompt"
      title="SYSTEM"
      :node-id="nodeId"
      v-model="formState.systemPrompt.text"
    />

    <!-- USER 提示词 -->
    <PromptEditor
      class="wf-config-prompt"
      title="USER"
      :node-id="nodeId"
      v-model="formState.userPrompt.text"
    />
  </div>

  <div class="wf-config-section">
    <WfField title="对话记忆">
      <template #tooltip>
        控制注入到 prompt 的历史消息条数。开启后按最近 N 轮追加。
      </template>
      <MemoryWindow v-model="formState.memory" />
    </WfField>
  </div>

  <div class="wf-config-section">
    <WfField title="高级参数" foldable default-fold>
      <WfField title="停止序列" is-subtitle>
        <template #tooltip>
          LLM 生成过程中遇到任意一个字符串会立刻停止输出。
        </template>
        <a-select
          v-model:value="stopSequenceTags"
          mode="tags"
          :token-separators="[',']"
          placeholder="回车或逗号分隔，最多 4 个"
          style="width: 100%"
          @change="onStopChange"
        />
      </WfField>

      <WfField title="响应格式" is-subtitle>
        <template #tooltip>
          选择 JSON 会指示模型返回可解析的 JSON。需要模型本身支持该模式。
        </template>
        <a-select
          v-model:value="formState.responseFormat"
          :options="RESPONSE_FORMATS"
          style="width: 100%"
          placeholder="默认文本"
          allow-clear
        />
      </WfField>

      <WfField title="视觉输入" is-subtitle inline>
        <template #operations>
          <a-switch v-model:checked="formState.vision" size="small" />
        </template>
      </WfField>
    </WfField>
  </div>

  <div class="wf-config-section">
    <WfField class="wf-output-field" title="输出变量">
      <template #operations>
        <OutputStructureToggle v-model="formState" />
      </template>
      <OutputItemCard v-model="formState" :show-title="false" allow-root-type />
    </WfField>
  </div>
</template>

<style scoped>
.llm-prompt-stack {
  display: grid;
  gap: 12px;
}

.llm-varselect {
  justify-content: flex-start;
  width: 100%;
  height: auto;
  min-height: 36px;
  padding: 6px 10px;
  color: var(--muted-foreground);
  font-size: 13px;
  font-weight: 400;
  border: 1px solid var(--border);
  border-radius: 8px;
}

.llm-varselect:is(:hover, [aria-expanded="true"]) {
  border-color: var(--ring);
  background: var(--background);
}

.llm-varselect-icon {
  width: 22px;
  justify-content: center;
  color: var(--as-highlight);
}

.llm-varselect-arrow {
  margin-left: auto;
}

.llm-varselect-arrow :deep(svg) {
  width: 10px;
  height: 10px;
}

.llm-varselect-tag {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
