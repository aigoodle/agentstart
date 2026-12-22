<script setup lang="ts">
import { Tooltip as ATooltip } from '../../ui';

import CollapsibleSection from '../../ui/components/CollapsibleSection.vue';

import {
  QuestionCircleOutlined,
} from '@ant-design/icons-vue';

/**
 * WfField —— 对标 Dify 的 Field 组件
 * 统一提供：title / tooltip / operations（右上角操作区）/ children 四部分
 * 减少 nodeCard 里重复的 `.wf-config-section-title` 结构
 *
 * @example
 * <WfField title="模型" required :warning="hasWarning">
 *   <ModelPickerPopover v-model="formState.model" />
 *   <template #operations>
 *     <a-button size="small">使用默认</a-button>
 *   </template>
 *   <template #tooltip>选择要调用的 LLM 模型</template>
 * </WfField>
 */

interface Props {
  title?: string;
  /** 副标题时字号收敛 */
  isSubtitle?: boolean;
  /** 是否必填（标题后加 *） */
  required?: boolean;
  /** 是否显示警告点（标题后加红点） */
  warning?: boolean;
  /** 支持折叠 */
  foldable?: boolean;
  /** 折叠默认状态 */
  defaultFold?: boolean;
  /** 内联布局：title 左、children 右（不占单独行） */
  inline?: boolean;
}

const props = withDefaults(defineProps<Props>(), {
  title: '',
  isSubtitle: false,
  required: false,
  warning: false,
  foldable: false,
  defaultFold: false,
  inline: false,
});

</script>

<template>
  <CollapsibleSection v-if="foldable" class="wf-field wf-field-collapsible" :default-open="!defaultFold">
    <template #trigger>
      <span class="wf-field-title" :class="{ 'wf-field-title-sub': isSubtitle }">
        <slot name="title">{{ title }}</slot>
        <span v-if="required" class="wf-field-required">*</span>
        <span v-if="warning" class="wf-field-warning-dot" />
      </span>
    </template>
    <template v-if="$slots.operations || $slots.tooltip" #operations>
      <a-tooltip v-if="$slots.tooltip">
        <template #title><slot name="tooltip" /></template>
        <QuestionCircleOutlined class="wf-field-help-icon" />
      </a-tooltip>
      <slot name="operations" />
    </template>
    <div class="wf-field-body"><slot /></div>
    <div v-if="$slots.hint" class="wf-field-hint"><slot name="hint" /></div>
  </CollapsibleSection>
  <div v-else class="wf-field" :class="{ 'wf-field-inline': inline }">
    <div
      v-if="title || $slots.title || $slots.operations || $slots.tooltip"
      class="wf-field-header"
    >
      <div class="wf-field-title-wrap">
        <div
          class="wf-field-title"
          :class="{ 'wf-field-title-sub': isSubtitle }"
        >
          <slot name="title">{{ title }}</slot>
          <span v-if="required" class="wf-field-required">*</span>
          <span v-if="warning" class="wf-field-warning-dot" />
          <a-tooltip v-if="$slots.tooltip">
            <template #title>
              <slot name="tooltip" />
            </template>
            <QuestionCircleOutlined class="wf-field-help-icon" />
          </a-tooltip>
        </div>
      </div>
      <div v-if="$slots.operations" class="wf-field-operations" @click.stop>
        <slot name="operations" />
      </div>
    </div>
    <div v-if="!inline || $slots.default" class="wf-field-body" :class="{ 'wf-field-body-titled': !inline && (title || $slots.title) }">
      <slot />
    </div>
    <div v-if="$slots.hint" class="wf-field-hint">
      <slot name="hint" />
    </div>
  </div>
</template>

<style scoped>
.wf-field {
  display: flex;
  flex-direction: column;
}

.wf-field-collapsible {
  --disclosure-border: var(--wf-config-border, var(--as-border, var(--border)));
  --disclosure-primary: var(--wf-config-accent, var(--as-primary, var(--primary)));
  --disclosure-muted: var(--wf-config-bg, var(--background));
  --disclosure-tint: color-mix(in srgb, var(--disclosure-primary) 10%, transparent);
}

.wf-field + .wf-field {
  margin-top: 12px;
}

.wf-field-inline {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.wf-field-inline .wf-field-header {
  flex: 1;
}

.wf-field-inline .wf-field-body {
  flex: 0 1 auto;
}

.wf-field-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 20px;
}

.wf-field-title-wrap {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

.wf-field-title {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--wf-config-title-size, 14px);
  font-weight: 600;
  line-height: 1.5;
  color: var(--wf-config-text, var(--as-text, #1f2937));
}

.wf-field-title-sub {
  font-size: var(--wf-config-label-size, 13px);
  font-weight: 500;
  color: var(--wf-config-text-secondary, var(--as-text-secondary, #4b5563));
}

.wf-field-required {
  color: var(--wf-config-danger, var(--destructive));
  font-weight: 700;
}

.wf-field-warning-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  background: var(--wf-config-danger, var(--destructive));
  border-radius: 50%;
}

.wf-field-help-icon {
  font-size: 13px;
  color: var(--wf-config-text-muted, var(--as-text-secondary, #9ca3af));
  cursor: help;
}

.wf-field-help-icon:hover {
  color: var(--wf-config-text-secondary, var(--as-text-secondary, #4b5563));
}

.wf-field-operations {
  display: flex;
  align-items: center;
  gap: 4px;
}

.wf-field-body-titled {
  margin-top: 8px;
}

.wf-field-hint {
  margin-top: 4px;
  font-size: var(--wf-config-hint-size, 12px);
  line-height: 1.5;
  color: var(--wf-config-text-muted, var(--as-text-secondary, #9ca3af));
}
</style>
