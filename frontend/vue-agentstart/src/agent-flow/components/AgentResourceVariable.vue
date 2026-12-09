<script setup lang="ts">
import VarSelectField from '../workflow/VarSelectField.vue';

defineProps<{ nodeId: string; noun: string }>();
const model = defineModel<string>({ default: '' });
</script>
<template>
  <div class="resource-variable" :class="{ selected: model }" :title="`选择${noun}参数（单个 ID 或数组）`">
    <VarSelectField v-model="model" :node-id="nodeId" placeholder="＋" :aria-label="`选择${noun}参数`" />
  </div>
</template>
<style scoped>
.resource-variable { min-width: 28px; max-width: 180px; }
.resource-variable :deep(.wf-vsf) { border-style: dashed; min-height: 26px; }
.resource-variable:not(.selected) :deep(.wf-vsf-placeholder) { text-align: center; font-size: 17px; line-height: 20px; }
.resource-variable:not(.selected) :deep(.wf-vsf-selector-icon) { display: none; }
.resource-variable :deep(.wf-vsf-pill) { min-width: 0; }
.resource-variable :deep(.wf-vsf-pill-label) { overflow: hidden; text-overflow: ellipsis; }
</style>
