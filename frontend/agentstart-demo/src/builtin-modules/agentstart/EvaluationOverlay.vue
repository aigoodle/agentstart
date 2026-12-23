<script setup lang="ts">
import { defineAsyncComponent, provide, shallowRef } from 'vue'
import { EvaluationLauncher, type EvaluationContext, Modal } from 'vue-agent-start/shell'

const Hub = defineAsyncComponent(() => import('vue-agent-start/evaluation-hub').then(m => m.EvaluationHubApp))
const evaluation = shallowRef<EvaluationContext>()
const hub = shallowRef<{ dirty?: boolean }>()
provide(EvaluationLauncher, context => { evaluation.value = context })
function close() {
  if (!hub.value?.dirty || window.confirm('放弃评测集中未保存的修改并关闭？')) evaluation.value = undefined
}
</script>

<template>
  <slot />
  <Modal v-if="evaluation" open title="评测中心" width="min(1270px, 96vw)" :mask-closable="false"
    :body-style="{ padding: 0, maxHeight: '82dvh', overflow: 'auto' }" :footer="false" @cancel="close">
    <Hub ref="hub" :context="evaluation" />
  </Modal>
</template>
