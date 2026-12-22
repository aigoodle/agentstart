<script setup lang="ts">
import { computed } from 'vue';
import { Checkbox, Switch } from '../../../ui';
import { ShadcnSelect } from '../../../ui/components/ShadcnSelect';
import { Input } from '../../../ui/shadcn/input';
import WfField from '../WfField.vue';

type MediaType = 'image' | 'video' | 'digital-human';
interface TaskCard {
  enabled?: boolean;
  type?: MediaType;
  title?: string;
  runningText?: string;
  resultSelector?: string[];
  showOnStart?: boolean;
  showOnSuccess?: boolean;
}

const props = defineProps<{ kind?: 'image' | 'video' | 'compose'; narration?: unknown; nodeLabel?: string }>();
const card = defineModel<TaskCard>();
const enabled = computed(() => card.value?.enabled ?? !!props.kind);
const kind = computed(() => {
  const { narration } = props;
  if (props.kind === 'video' && narration && typeof narration === 'object'
    && !Array.isArray(narration) && Object.keys(narration).length) return 'digital-human';
  return props.kind ?? 'video';
});
const display = computed(() => props.kind === 'compose' && card.value?.type === 'video'
  ? 'compose' : card.value?.type ?? kind.value);
const titles = { image: '图片生成', video: '视频生成', 'digital-human': '数字人视频', compose: '视频合成' };
const stages = { image: '正在生成图片', video: '正在生成视频', 'digital-human': '正在生成数字人视频', compose: '正在合成视频' };
const path = computed(() => Array.isArray(card.value?.resultSelector) ? card.value.resultSelector.join('.') : '');

// Defaults come from the workflow runtime. Merely opening the panel must not
// write overrides into an imported graph or strip unknown MCP options.
function update(patch: TaskCard) {
  card.value = { ...card.value, ...patch };
}
function changePath(value: string | number) {
  const parts = String(value).split('.').map(part => part.trim()).filter(Boolean);
  update({ resultSelector: parts.length ? parts : undefined });
}
</script>

<template>
  <WfField class="task-card-settings" title="创作任务卡" foldable default-fold>
    <template #operations>
      <Switch aria-label="启用创作任务卡" :checked="enabled" @update:checked="update({ enabled: $event })" />
    </template>
    <div v-if="enabled" class="task-card-fields">
      <div class="timing">
        <Checkbox :checked="card?.showOnStart !== false" @update:checked="update({ showOnStart: $event })">开始时显示进度</Checkbox>
        <Checkbox :checked="card?.showOnSuccess !== false" @update:checked="update({ showOnSuccess: $event })">成功后保留卡片</Checkbox>
      </div>
      <small v-if="card?.showOnStart === false && card?.showOnSuccess === false">仅在任务失败时显示卡片。</small>
      <small v-else-if="card?.showOnStart === false">等任务结束后再显示结果或错误。</small>
      <small v-else-if="card?.showOnSuccess === false">成功后隐藏这一步的中间结果，失败时保留错误信息。</small>
      <small v-else>生成进度会在对话中的同一张卡片上更新。</small>
      <div class="wf-config-field">卡片类型
        <ShadcnSelect aria-label="卡片类型" :model-value="card?.type ?? ''" @update:model-value="update({ type: $event || undefined })">
          <option value="">自动识别（{{ titles[kind] }}）</option>
          <option value="image">图片</option>
          <option value="video">视频</option>
          <option value="digital-human">数字人视频</option>
        </ShadcnSelect>
      </div>
      <label class="wf-config-field">卡片标题
        <Input :model-value="card?.title" :placeholder="nodeLabel || titles[display]" aria-label="卡片标题" maxlength="120"
          @update:model-value="update({ title: String($event) || undefined })" />
      </label>
      <label v-if="card?.showOnStart !== false" class="wf-config-field">进行中提示
        <Input :model-value="card?.runningText" :placeholder="stages[display]" aria-label="进行中提示" maxlength="120"
          @update:model-value="update({ runningText: String($event) || undefined })" />
      </label>
      <label v-if="card?.showOnSuccess !== false" class="wf-config-field">结果路径
        <Input :model-value="path" placeholder="result.data" aria-label="结果路径" @update:model-value="changePath" />
        <small>从当前节点的输出中取文件，用点分隔层级，例如 result.data.files。留空使用默认路径。</small>
      </label>
    </div>
    <small v-else>对话中不显示此节点的任务卡，后续节点仍可使用生成结果。</small>
  </WfField>
</template>

<style scoped>
.task-card-fields { display: grid; grid-template-columns: minmax(0, 1fr); gap: 6px; font-size: 12px; }
.task-card-fields .wf-config-field { margin-top: 4px; }
.timing { display: flex; flex-wrap: wrap; gap: 8px 16px; }
small { color: var(--wf-config-text-muted, var(--muted-foreground)); font-size: 11px; line-height: 1.5; }
</style>
