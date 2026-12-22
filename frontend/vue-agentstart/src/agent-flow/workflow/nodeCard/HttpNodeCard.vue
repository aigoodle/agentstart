<script setup lang="ts">
import { Button as AButton, Tag as ATag } from '../../../ui';

import { Button as AsShadcnButton } from '../../../ui/shadcn/button';

import { computed, ref } from 'vue';

import PromptEditor from '@/components/PromptEditor.vue';
import PromptEditorTagPanel from '@/components/PromptEditorTagPanel.vue';
import RestfulSelectCard from '@/components/stubs/RestfulSelectCard.vue';
import WfField from '@/workflow/WfField.vue';
import workflow_utils from '@/workflow/utils/workflow_utils';

import RequestFields from './RequestFields.vue';
import AuthorizationItem from '../AuthorizationItem.vue';
import ParamTableItem from '../ParamTableItem.vue';

defineProps<{
  /**
   * 当前节点在 vue-flow 里的真实 id —— 变量插入面板需要它来定位上游节点。
   * 由 NodeConfigCard 从 selectNode.id 传下来，不要读 formState.id（formState
   * 是 node.data 的深拷贝，通常没有 id 字段）。
   */
  nodeId?: string;
}>();

const formState: any = defineModel();

const targetElement = ref<HTMLElement | null>(null);
const restfulSelectCard = ref();
const showAttr = ref<boolean>(false);

const checkAttr = (event: any) => {
  targetElement.value = event.currentTarget;
  showAttr.value = true;
};
const closeAttrPanel = () => {
  showAttr.value = false;
};

const openRestful = () => {
  restfulSelectCard.value?.showModal?.();
};

const selectAttr = (variableSelector: any) => {
  formState.value.body.BINARY = variableSelector;
  showAttr.value = false;
};

const getVarSelectLabel = (variableSelector: any) =>
  workflow_utils.getVariableLabel(variableSelector);

/** Body type 与显示标签映射 */
const BODY_TYPES = [
  { value: 'NONE', label: 'none' },
  { value: 'FORM_DATA', label: 'form-data' },
  { value: 'X_WWW_FORM_URLENCODED', label: 'x-www-form-urlencoded' },
  { value: 'JSON', label: 'JSON' },
  { value: 'RAW', label: 'raw' },
  { value: 'BINARY', label: 'binary' },
] as const;

/** 非空条目计数（headers / parameters / form rows） */
const nonEmptyCount = (rows: any) =>
  Array.isArray(rows) ? rows.filter((r) => r && r.name).length : 0;

const headerCount = computed(() => nonEmptyCount(formState.value.headers));
const paramCount = computed(() => nonEmptyCount(formState.value.parameters));
const bodyHasContent = computed(() => {
  const t = formState.value.bodyType;
  const body = formState.value.body || {};
  if (t === 'NONE') return false;
  if (t === 'JSON') return !!(body.JSON && String(body.JSON).trim());
  if (t === 'RAW') return !!(body.RAW && String(body.RAW).trim());
  if (t === 'BINARY') return !!body.BINARY;
  if (t === 'FORM_DATA') return nonEmptyCount(body.FORM_DATA) > 0;
  if (t === 'X_WWW_FORM_URLENCODED') return nonEmptyCount(body.X_WWW_FORM_URLENCODED) > 0;
  return false;
});
const authEnabled = computed(() => {
  const auth = formState.value.authorization;
  return !!(auth && auth.auth_type && auth.auth_type !== 'none');
});
</script>

<template>
  <PromptEditorTagPanel
    :show="showAttr"
    :target-element="targetElement"
    :node-id="nodeId"
    @close="closeAttrPanel"
    @select="selectAttr"
  />
  <RestfulSelectCard ref="restfulSelectCard" />

  <div class="wf-config-section">
    <WfField title="API" required>
      <template #operations>
        <a-button type="link" size="small" @click="openRestful">
          从服务导入
        </a-button>
      </template>

      <RequestFields v-model="formState" show-retries />
    </WfField>
  </div>

  <!-- Authorization -->
  <div class="wf-config-section">
    <WfField title="Authorization" foldable :default-fold="!authEnabled">
      <template v-if="authEnabled" #operations>
        <span class="wf-http-badge wf-http-badge-on">已启用</span>
      </template>
      <AuthorizationItem
        v-model="formState.authorization"
        name="headers"
        :node-id="nodeId"
      />
    </WfField>
  </div>

  <!-- Headers -->
  <div class="wf-config-section">
    <WfField title="Headers" foldable :default-fold="headerCount === 0">
      <template v-if="headerCount > 0" #operations>
        <span class="wf-http-badge">{{ headerCount }}</span>
      </template>
      <ParamTableItem v-model="formState.headers" name="headers" :node-id="nodeId" />
    </WfField>
  </div>

  <!-- Query 参数 -->
  <div class="wf-config-section">
    <WfField title="Query 参数" foldable :default-fold="paramCount === 0">
      <template v-if="paramCount > 0" #operations>
        <span class="wf-http-badge">{{ paramCount }}</span>
      </template>
      <ParamTableItem
        v-model="formState.parameters"
        name="parameters"
        :node-id="nodeId"
      />
    </WfField>
  </div>

  <!-- Body -->
  <div class="wf-config-section">
    <WfField title="Body">
      <template v-if="bodyHasContent" #operations>
        <span class="wf-http-badge">{{ formState.bodyType.toLowerCase().replace(/_/g, '-') }}</span>
      </template>

      <!-- Body 类型切换：紧凑的 chip 风格 -->
      <div class="wf-http-body-tabs">
        <AsShadcnButton size="sm" variant="ghost"
          v-for="t in BODY_TYPES"
          :key="t.value"
          class="wf-http-body-tab"
          :class="{ 'is-active': formState.bodyType === t.value }"
          @click="formState.bodyType = t.value"
        >
          {{ t.label }}
        </AsShadcnButton>
      </div>

      <!-- Body 内容按类型分发 -->
      <div class="wf-http-body-body">
        <div v-if="formState.bodyType === 'NONE'" class="wf-http-body-empty">
          不发送 body
        </div>

        <div v-else-if="formState.bodyType === 'BINARY'" class="wf-http-binary">
          <div class="wf-http-binary-trigger" @click="checkAttr($event)">
            <template v-if="formState.body.BINARY">
              <a-tag color="processing">
                {{ getVarSelectLabel(formState.body.BINARY) }}
              </a-tag>
            </template>
            <span v-else class="wf-http-binary-hint">
              点击选择二进制变量（file 类型）
            </span>
          </div>
        </div>

        <PromptEditor
          v-else-if="formState.bodyType === 'JSON'"
          title="JSON"
          :node-id="nodeId"
          v-model="formState.body.JSON"
          min-height="120px"
        />

        <PromptEditor
          v-else-if="formState.bodyType === 'RAW'"
          title="RAW"
          :node-id="nodeId"
          v-model="formState.body.RAW"
          min-height="120px"
        />

        <ParamTableItem
          v-else-if="formState.bodyType === 'FORM_DATA'"
          v-model="formState.body.FORM_DATA"
          name="FORM_DATA"
          :node-id="nodeId"
        />

        <ParamTableItem
          v-else-if="formState.bodyType === 'X_WWW_FORM_URLENCODED'"
          v-model="formState.body.X_WWW_FORM_URLENCODED"
          name="X_WWW_FORM_URLENCODED"
          :node-id="nodeId"
        />
      </div>
    </WfField>
  </div>
</template>

<style scoped>
/* -------------------------------------------------------------
 * 计数/状态徽章 —— 折叠标题右侧
 * ------------------------------------------------------------- */
.wf-http-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  padding: 0 6px;
  height: 18px;
  font-size: 10px;
  font-weight: 600;
  color: var(--wf-config-accent-text);
  background: color-mix(in srgb, var(--wf-config-accent) 14%, var(--wf-config-surface, #fff));
  border-radius: 9px;
  letter-spacing: 0.2px;
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
  text-transform: none;
}

.wf-http-badge-on {
  color: var(--wf-config-success);
  background: var(--wf-config-success-bg);
}

/* -------------------------------------------------------------
 * Body 类型切换：更紧凑的 chip
 * ------------------------------------------------------------- */
.wf-http-body-tabs {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px;
  padding: 2px;
  background: var(--wf-config-surface-hover, #f9fafb);
  border-radius: 6px;
}

@container (max-width: 490px) {
  .wf-http-body-tabs {
    display: grid;
    grid-template-columns: auto auto auto;
  }
}

.wf-http-body-tab {
  flex: none;
  padding: 3px 8px;
  font-size: 11px;
  color: var(--muted-foreground);
  background: transparent;
  border: none;
  border-radius: 4px;
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.12s, color 0.12s;
}

.wf-http-body-tab:hover {
  color: var(--foreground);
}

.wf-http-body-tab.is-active {
  color: var(--wf-config-accent-text);
  background: var(--wf-config-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.06);
  font-weight: 500;
}

.wf-http-body-body {
  margin-top: 8px;
}

.wf-http-body-empty {
  padding: 8px 12px;
  text-align: center;
  font-size: 11px;
  color: var(--muted-foreground);
  background: var(--wf-config-surface-hover, #f9fafb);
  border: 1px dashed var(--border);
  border-radius: 6px;
}

.wf-http-binary-trigger {
  display: flex;
  align-items: center;
  padding: 2px 7px;
  min-height: 24px;
  background: var(--wf-config-surface-hover, #f9fafb);
  border: 1px dashed var(--border);
  border-radius: 6px;
  cursor: pointer;
  transition: border-color 0.15s;
}

.wf-http-binary-trigger:hover {
  border-color: var(--wf-config-accent);
}

.wf-http-binary-hint {
  font-size: 12px;
  color: var(--muted-foreground);
}
</style>
