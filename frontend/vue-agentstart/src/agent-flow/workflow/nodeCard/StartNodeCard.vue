<script setup lang="ts">
import { Button as AButton, Tag as ATag } from '../../../ui';

import { h, inject, ref, watchEffect } from 'vue';
import { openInvocationKey } from '../utils/invocation';

import {
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  UserSwitchOutlined,
} from '@ant-design/icons-vue';

import TriggersItemCard from '@/components/stubs/TriggersItemCard.vue';
import VariableModal from '@/components/stubs/VariableModal.vue';
import OutputItemCard from '@/workflow/OutputItemCard.vue';
import WfField from '@/workflow/WfField.vue';
import { synchronizeStartTriggerOutputs } from '@/workflow/utils/start_trigger_outputs';

defineProps<{ nodeId?: string }>();

const formState: any = defineModel();

if (!Array.isArray(formState.value.sysVariables)) formState.value.sysVariables = [];
for (const variable of [
  { name: 'user_id', type: 'String' },
  { name: 'tenant_id', type: 'String' },
]) {
  if (!formState.value.sysVariables.some((item: any) => item?.name === variable.name)) {
    formState.value.sysVariables.push(variable);
  }
}

const variableModalRef = ref();
let editingIndex: number | undefined;
const openInvocation = inject(openInvocationKey, null);

watchEffect(() => {
  synchronizeStartTriggerOutputs(formState.value);
});

// 直接把 item 作为参数交给 showModal，同一次同步调用里就把表单初值写进
// 弹窗内部的 form；再也不通过 :main-data prop 中转，避免 prop 需要下一
// 个 tick 才刷新导致的"第一次点开表单是空的 / 是上次的"那种时序 bug。
function toEditVariable(item?: any, index?: number) {
  if (openInvocation) return openInvocation(index == null ? 'add' : 'edit', index);
  editingIndex = index;
  variableModalRef.value?.showModal?.(item ?? {});
}

function removeVariable(index: number) {
  if (openInvocation) return openInvocation('remove', index);
  formState.value.variables.splice(index, 1);
}

const variableFormSubmit = (data: any) => {
  if (!Array.isArray(formState.value.variables)) formState.value.variables = [];
  const items = formState.value.variables;
  if (editingIndex != null && items[editingIndex]) {
    items[editingIndex] = { ...items[editingIndex], ...data };
  } else if (data.id) {
    const index = items.findIndex((it: any) => it.id === data.id);
    if (index === -1) items.push(data);
    else items[index] = { ...items[index], ...data };
  } else {
    data.id = Date.now();
    items.push(data);
  }
};
</script>

<template>
  <VariableModal
    ref="variableModalRef"
    @form-submit="variableFormSubmit"
  />

  <div v-if="formState.mode === 'WORKFLOW'" class="wf-config-section">
    <WfField title="触发器">
      <template #tooltip>
        定义工作流被外部（HTTP / 定时 / 事件）触发的方式。
      </template>
      <TriggersItemCard v-model="formState" />
    </WfField>
  </div>

  <div class="wf-config-section">
    <WfField title="输入变量">
      <template #tooltip>
        在下游节点输入 <code>/</code>，选择开始节点下的变量。开放的参数会显示在应用输入框中。
      </template>
      <template #operations>
        <a-button v-if="openInvocation" size="small" type="text" @click="openInvocation()">调用参数</a-button>
        <a-button
          :icon="h(PlusOutlined)"
          class="start-add-variable"
          aria-label="添加输入变量"
          size="small"
          type="primary"
          @click="toEditVariable({})"
        />
      </template>

      <div
        v-if="!formState.variables || formState.variables.length === 0"
        class="start-empty"
      >
        尚未配置输入变量，点击右上角 + 添加
      </div>

      <div class="start-var-list">
        <div
          v-for="(item, index) in formState.variables"
          :key="item.id ?? index"
          class="start-var-item"
        >
          <div class="start-var-left">
            <UserSwitchOutlined class="start-var-icon" />
            <div>
              <div class="start-var-label">{{ item.label || item.name }}</div>
              <div class="start-var-sub">{{ item.name }}</div>
            </div>
          </div>
          <div class="start-var-right">
            <a-tag v-if="formState.invocation?.version === 1 && item.ui?.exposed" color="blue">已开放</a-tag>
            <a-tag>{{ item.modelType || item.type }}</a-tag>
            <a-tag v-if="item.required" color="orange">必填</a-tag>
            <a-button
              :icon="h(EditOutlined)"
              size="small"
              type="text"
              @click="toEditVariable(item, index)"
            />
            <a-button
              :icon="h(DeleteOutlined)"
              size="small"
              type="text"
              danger
              @click="removeVariable(index)"
            />
          </div>
        </div>
      </div>
    </WfField>
  </div>

  <div class="wf-config-section">
    <OutputItemCard v-model="formState" readonly force-structured />
  </div>

  <div class="wf-config-section">
    <WfField title="系统变量" foldable default-fold>
      <template #tooltip>
        运行时由引擎注入的只读变量，通过 <code v-pre>{{#sys.xxx#}}</code> 引用。
      </template>
      <div class="start-var-list">
        <div
          v-for="(item, index) in formState.sysVariables"
          :key="index"
          class="start-var-item start-var-item-readonly"
        >
          <div class="start-var-left">
            <div class="start-var-sys">sys</div>
            <div class="start-var-label">{{ item.name }}</div>
          </div>
          <a-tag>{{ item.type }}</a-tag>
        </div>
      </div>
    </WfField>
  </div>
</template>

<style scoped>
.start-empty {
  padding: 8px;
  text-align: center;
  font-size: 12px;
  color: var(--wf-config-text-muted, var(--as-text-secondary, #9ca3af));
  background: var(--wf-config-surface-hover, #f9fafb);
  border: 1px dashed var(--wf-config-border, var(--as-border-secondary, #e5e7eb));
  border-radius: 6px;
}

.start-var-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.start-var-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px;
  background: var(--wf-config-surface-hover, #f9fafb);
  border: 1px solid var(--wf-config-border, var(--as-border-secondary, #f0f0f0));
  border-radius: 6px;
  transition: background 0.15s;
}

.start-var-item:hover {
  background: var(--wf-config-surface-hover, #f9fafb);
}

.start-var-item-readonly {
  background: var(--wf-config-surface, #ffffff);
}

.start-var-left {
  display: flex;
  min-width: 0;
  overflow-wrap: anywhere;
  align-items: center;
  gap: 8px;
}

.start-var-right {
  display: flex;
  flex: none;
  align-items: center;
  gap: 4px;
}

.start-var-icon {
  font-size: 16px;
  color: var(--as-primary, var(--wf-config-accent));
}

.start-var-label {
  font-size: var(--wf-config-label-size, 13px);
  font-weight: 500;
  color: var(--wf-config-text, var(--as-text, #1f2937));
}

.start-var-sub {
  font-size: var(--wf-config-hint-size, 12px);
  color: var(--wf-config-text-muted, var(--as-text-secondary, #9ca3af));
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
}

.start-var-sys {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 20px;
  font-size: 10px;
  font-weight: 600;
  color: var(--as-text-secondary, #6b7280);
  background: var(--as-bg-layout, #f3f4f6);
  border-radius: 4px;
}
</style>
